package eve.core

import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class SpeechTest {
    @Test fun styleAccepts() = listOf("엄마한테 문자 보내렴", "보내거라.", "그리하라", "보내도록 하라!", "알람 맞추렴 ")
        .forEach { assertTrue(matchesStyle(it), it) }

    @Test fun styleRejects() = listOf("보내라", "해라", "엄마 문자 늦어", "하라고 했어", "", "   ")
        .forEach { assertFalse(matchesStyle(it), it) }

    @Test fun customEndings() = assertTrue(matchesStyle("가시오", listOf("시오")))

    @Test fun yes() = listOf("응", "그래 보내", "그리하라", "네").forEach { assertEquals(true, parseYesNo(it), it) }
    @Test fun no() = listOf("아니", "아니 보내", "취소해", "하지마").forEach { assertEquals(false, parseYesNo(it), it) }
    @Test fun unclear() = assertNull(parseYesNo("음…"))

    @Test fun promptHasNameAndShortStyle() {
        val p = systemPrompt(ZonedDateTime.parse("2026-12-11T09:00+09:00[Asia/Seoul]"), Locale.KOREA, "빌레")
        assertTrue(p.contains("빌레"))
        assertTrue(p.contains("짧게"))
    }
}

class YesNoNegationTest {
    @Test fun negatedVerbsAreNo() = listOf("보내지 마", "보내지마", "안 보내", "보내면 안 돼", "걸지 마", "하지 말아")
        .forEach { assertEquals(false, parseYesNo(it), it) }

    @Test fun positiveVerbsStillYes() = listOf("보내", "보내줘", "보내렴", "걸어", "그렇게 하라")
        .forEach { assertEquals(true, parseYesNo(it), it) }
}
