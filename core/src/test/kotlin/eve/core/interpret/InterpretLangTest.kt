package eve.core.interpret

import eve.core.voice.EdgeTts
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class InterpretLangTest {
    @Test fun parsesLanguage() {
        for (s in listOf("일본어", "일어", "Japanese", "ja", "일본말", " 일본어로 ")) assertEquals(InterpretLang.JA, interpretLang(s), s)
        for (s in listOf("영어", "english", "en-US")) assertEquals(InterpretLang.EN, interpretLang(s), s)
        for (s in listOf("중국어", "zh-CN", "Chinese")) assertEquals(InterpretLang.ZH, interpretLang(s), s)
        for (s in listOf("한국어", "프랑스어", "", null)) assertNull(interpretLang(s), "$s")
    }

    @Test fun everyLanguageHasCopy() {
        for (l in InterpretLang.entries) {
            val u = l.ui
            for (s in listOf(u.tapToSpeak, u.preparing, u.listening, u.translating, u.notHeard, u.network, u.quota, u.failed, u.stop, u.cannotListen)) {
                assertTrue(s.isNotBlank(), "$l")
            }
            for (v in listOf(l.femaleVoice, l.maleVoice)) {
                assertTrue(v.startsWith(l.tag), v)
                assertTrue(EdgeTts.voiceName(v).startsWith("Microsoft Server"), v)
            }
        }
    }
}
