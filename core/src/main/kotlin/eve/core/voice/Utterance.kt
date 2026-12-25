package eve.core.voice

/** 마이크에서 80ms씩 받는 소리로 말 한마디의 시작과 끝을 정한다. */
class Utterance(
    /** 이만큼(80ms 단위) 안에 말이 시작되지 않으면 그만 듣는다. */
    private val waitChunks: Int,
    private val isLoud: (ShortArray) -> Boolean,
) {
    enum class State { LISTENING, NO_SPEECH, DONE }

    private val chunks = ArrayList<ShortArray>()
    private var loud = 0
    private var quiet = 0

    /** 호출어 끝자락만 들린 경우는 무시: 말소리가 0.3초 이상이어야 말한 걸로 본다. */
    private val speaking get() = loud >= MIN_LOUD

    fun feed(chunk: ShortArray): State {
        chunks += chunk
        if (isLoud(chunk)) { loud++; quiet = 0 } else quiet++
        return when {
            !speaking && chunks.size >= waitChunks -> State.NO_SPEECH
            speaking && quiet >= END_QUIET -> State.DONE
            chunks.size >= MAX -> if (speaking) State.DONE else State.NO_SPEECH
            else -> State.LISTENING
        }
    }

    /** 지금까지의 녹음. 말한 게 없으면 null. */
    fun pcm(): ShortArray? {
        if (!speaking) return null
        val out = ShortArray(chunks.sumOf { it.size })
        var p = 0
        for (c in chunks) { c.copyInto(out, p); p += c.size }
        return out
    }

    private companion object {
        const val MIN_LOUD = 4
        /** 말 사이 쉼에 끊기지 않게 1초 조용해야 끝으로 본다. */
        const val END_QUIET = 12
        /** 약 15초. */
        const val MAX = 190
    }
}

/** 가장 최근 소리만 들고 있는 고리 버퍼. */
class SoundRing(size: Int) {
    private val buf = ShortArray(size)
    private var pos = 0

    fun add(chunk: ShortArray) {
        for (v in chunk) { buf[pos] = v; pos = (pos + 1) % buf.size }
    }

    /** 마지막 n개(오래된 것부터). 아직 덜 찼으면 앞은 0. */
    fun last(n: Int): ShortArray {
        require(n <= buf.size)
        return ShortArray(n) { buf[(pos - n + it + buf.size) % buf.size] }
    }
}
