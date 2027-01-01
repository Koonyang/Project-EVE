package dev.eve.assistant.wake

import android.media.AudioRecord
import dev.eve.assistant.voice.WakeEngine
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/** 이름 호출과 다른 화면(어시스턴트 창, 통역, 말하기 버튼)이 마이크 하나를 나눠 쓰는 약속. */
object MicShare {
    const val INTERPRET = "interpret"
    const val SHEET = "sheet"
    const val WIDGET = "widget"

    /** 마이크를 써야 해서 이름 호출 대기를 쉬게 하는 화면들. */
    internal val holders = MutableStateFlow<Set<String>>(emptySet())
    /** 이름 호출(대기·대화)이 열어 둔 마이크 수. [WakeMic]만 바꾼다. */
    internal val users = MutableStateFlow(0)

    fun hold(who: String, on: Boolean) = holders.update { if (on) it + who else it - who }

    /** 이름 호출이 마이크를 놓을 때까지 기다린다(보통 0.3초 안, 길어도 1초). */
    suspend fun awaitFree() { withTimeoutOrNull(1_000) { users.first { it <= 0 } } }
}

/** 이름 호출이 연 녹음기. [release]는 여러 번 불러도 한 번만 닫는다. */
internal class WakeMic(val rec: AudioRecord) {
    private val released = AtomicBoolean()
    init { MicShare.users.update { it + 1 } }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching { rec.stop() }
        rec.release()
        MicShare.users.update { it - 1 }
    }
}

internal fun readChunk(rec: AudioRecord, chunk: ShortArray): Boolean {
    var n = 0
    while (n < chunk.size) {
        val r = rec.read(chunk, n, chunk.size - n)
        if (r <= 0) return false
        n += r
    }
    return true
}

/**
 * 대화 동안 열어 두는 마이크. 별도 스레드가 80ms씩 계속 읽어 쌓아 두고(최근 약 20초) [read]로 꺼내 쓴다.
 * [close]하면 읽기를 멈추고 녹음기를 닫는다.
 */
internal class LiveMic(private val mic: WakeMic) {
    private val rec = mic.rec
    private val ch = Channel<ShortArray>(256, BufferOverflow.DROP_OLDEST)
    @Volatile var closed = false
        private set

    init {
        Thread({
            try {
                val c = ShortArray(WakeEngine.CHUNK)
                while (!closed && readChunk(rec, c)) ch.trySend(c.copyOf())
            } finally {
                ch.close()
                mic.release()
            }
        }, "eve-live-mic").apply { isDaemon = true }.start()
    }

    /** 다 쓰면 release로 끈다. */
    fun attachEchoCanceler() = dev.eve.assistant.voice.attachEchoCanceler(rec)

    /** 다음 80ms. 마이크가 닫혔으면 null. */
    suspend fun read(): ShortArray? = ch.receiveCatching().getOrNull()

    /** 쌓여 있던 소리를 버린다. */
    fun drain() { while (ch.tryReceive().isSuccess) Unit }

    fun close() {
        if (closed) return
        closed = true
        // 읽기 대기에서 빠져나오게 멈춘다. 해제는 읽는 스레드가 한다.
        runCatching { rec.stop() }
    }
}
