package dev.eve.assistant.voice

import eve.core.voice.SentenceFeed
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** AI가 쓰는 중인 답을 다 쓴 문장부터 읽는다. 메인 스레드에서 쓸 것. force: 설정에서 읽기를 꺼도 말함(핸즈프리). */
class ReplyReader(private val speaker: Speaker, private val force: Boolean) {
    private val feed = SentenceFeed()
    private var reading: Speaker.Reading? = null

    /** 지금까지 쓴 글 전체. null이면 답이 아니었으니 아직 안 읽은 건 버린다. */
    fun draft(text: String?) {
        if (!speaker.willSpeak(force)) return
        if (text == null) {
            feed.reset()
            reading?.dropPending()
        } else {
            say(feed.draft(text))
        }
    }

    /** 완성된 답. 아직 안 읽은 나머지를 읽는다. onDone은 다 읽었거나 읽을 게 없을 때(중간에 멈추면 안 부름). */
    fun finish(text: String, onDone: () -> Unit = {}) {
        if (!speaker.willSpeak(force)) return speaker.post(onDone)
        say(feed.finish(text))
        val r = reading?.takeIf { it.active }
        reading = null
        if (r != null) r.end(onDone) else speaker.post(onDone)
    }

    suspend fun finishAndWait(text: String) = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { speaker.stop() }
        finish(text) { if (cont.isActive) cont.resume(Unit) }
    }

    private fun say(pieces: List<String>) {
        if (pieces.isEmpty()) return
        val r = reading?.takeIf { it.active } ?: speaker.startReading().also { reading = it }
        pieces.forEach(r::add)
    }
}
