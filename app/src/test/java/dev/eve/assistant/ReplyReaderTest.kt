package dev.eve.assistant

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.voice.ReplyReader
import dev.eve.assistant.voice.Speaker
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

/** 인터넷이 없을 때처럼 폰 기본 목소리로 읽게 해서, 무엇을 어떤 순서로 읽는지 본다. */
@RunWith(RobolectricTestRunner::class)
class ReplyReaderTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private lateinit var speaker: Speaker
    private lateinit var tts: TextToSpeech

    @Before fun setUp() {
        FakeKeyStore.install()
        shadowOf(app.getSystemService(android.net.ConnectivityManager::class.java)).setDefaultNetworkActive(false)
        shadowOf(app.getSystemService(android.net.ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        ShadowTextToSpeech.addVoice(Voice("ko", Locale.KOREAN, Voice.QUALITY_HIGH, Voice.LATENCY_LOW, false, emptySet()))
        speaker = Speaker(app, app.settings)
        tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
        shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
    }

    private fun spoken(): List<String> = shadowOf(tts).spokenTextList

    @Test fun firstSentenceIsReadBeforeTheAnswerIsDone() {
        val r = ReplyReader(speaker, force = true)
        r.draft("좋아요. 그")
        waitUntil("첫 문장") { spoken().isNotEmpty() }
        assertEquals(listOf("좋아요."), spoken())
        var done = false
        r.finish("좋아요. 그럼 시작할게요.") { done = true }
        waitUntil("끝") { done }
        assertEquals(listOf("좋아요.", "그럼 시작할게요."), spoken())
    }

    @Test fun wholeReplyWithoutDraft() {
        var done = false
        ReplyReader(speaker, force = true).finish("알람을 맞췄어요.") { done = true }
        waitUntil("끝") { done }
        assertEquals(listOf("알람을 맞췄어요."), spoken())
    }

    /** 확인 질문이 끼어들어 읽기가 끊긴 뒤에도 마지막 답은 읽고 끝을 알린다. */
    @Test fun survivesInterruption() {
        val r = ReplyReader(speaker, force = true)
        r.draft("찾아볼게요. 잠")
        r.draft(null)
        var asked = false
        speaker.speak("보낼까요?", force = true) { asked = true }
        waitUntil("질문") { asked }
        var done = false
        r.finish("보냈어요.") { done = true }
        waitUntil("끝") { done }
        assertEquals("보냈어요.", spoken().last())
    }

    @Test fun silentWhenReadingIsOff() {
        app.settings.ttsEnabled = false
        val r = ReplyReader(speaker, force = false)
        var done = false
        r.draft("좋아요. 그")
        r.finish("좋아요. 그래요.") { done = true }
        waitUntil("끝") { done }
        assertTrue(spoken().isEmpty())
    }

    @Test fun stopEndsReadingWithoutCallback() {
        val r = ReplyReader(speaker, force = true)
        var done = false
        r.draft("하나. 둘")
        r.finish("하나. 둘.") { done = true }
        speaker.stop()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(done)
    }
}
