package eve.core.voice

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class RecognizerOrderTest {
    private val google = "com.google.android.googlequicksearchbox"
    private val tts = "com.google.android.tts"

    @Test fun autoUsesKnownOrderThenRest() {
        assertEquals(listOf(google, tts, "x.other"), recognizerOrder(listOf("x.other", tts, google), chosen = "", failedAt = emptyMap(), now = 0))
    }

    @Test fun chosenComesFirst() {
        assertEquals(listOf(tts, google), recognizerOrder(listOf(google, tts), chosen = tts, failedAt = emptyMap(), now = 0))
    }

    @Test fun removedChoiceIsIgnored() {
        assertEquals(listOf(google), recognizerOrder(listOf(google), chosen = tts, failedAt = emptyMap(), now = 0))
    }

    @Test fun recentlyFailedGoesLastThenRecovers() {
        val failed = mapOf(google to 1_000L)
        assertEquals(listOf(tts, google), recognizerOrder(listOf(google, tts), google, failed, now = 2_000))
        assertEquals(listOf(google, tts), recognizerOrder(listOf(google, tts), google, failed, now = 1_000 + RECOGNIZER_RETRY_MS))
    }

    @Test fun failureInOneLanguageDoesNotDemoteAnother() {
        val f = RecognizerFailures()
        f.mark(google, "ja-JP", now = 1_000)
        assertEquals(listOf(tts, google), recognizerOrder(listOf(google, tts), "", f.of("ja-JP"), now = 2_000))
        assertEquals(listOf(google, tts), recognizerOrder(listOf(google, tts), "", f.of("ko-KR"), now = 2_000))
    }

    @Test fun notUnderstandingIsNotARecognizerFault() {
        // 3=마이크 오류, 6=말 없음, 7=못 알아들음
        for (e in listOf(3, 6, 7)) assertFalse(isRecognizerFault(e), "$e")
        // 1·2=네트워크, 4=서버, 5=클라이언트, 8=사용 중, 9=권한, 12·13=언어
        for (e in listOf(1, 2, 4, 5, 8, 9, 12, 13)) assertTrue(isRecognizerFault(e), "$e")
    }
}
