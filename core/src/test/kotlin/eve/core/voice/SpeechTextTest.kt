package eve.core.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeechTextTest {
    @Test fun stripsMarkdown() {
        assertEquals(
            "제목\n굵게 말해\n항목 하나\n여기 참고",
            cleanForSpeech("## 제목\n**굵게** 말해\n- 항목 하나\n[여기](https://x.com) 참고"),
        )
        assertTrue("링크" in cleanForSpeech("주소는 https://a.b/c 야"))
    }

    @Test fun splitsAtSentences() {
        val parts = splitForSpeech("안녕. 반가워! 오늘 뭐 해?", maxLen = 7)
        assertEquals(listOf("안녕.", "반가워!", "오늘 뭐 해?"), parts)
        assertEquals(listOf("안녕. 반가워!"), splitForSpeech("안녕. 반가워!", maxLen = 50))
    }

    @Test fun splitsLongSentence() {
        val long = "가나다 ".repeat(100).trim()
        val parts = splitForSpeech(long, maxLen = 50)
        assertTrue(parts.all { it.length <= 50 })
        assertEquals(long.replace(" ", ""), parts.joinToString("").replace(" ", ""))
    }

    @Test fun splitsFullWidth() {
        assertEquals(listOf("すごい！", "本当？", "はい。"), splitForSpeech("すごい！本当？はい。", maxLen = 5))
    }
}
