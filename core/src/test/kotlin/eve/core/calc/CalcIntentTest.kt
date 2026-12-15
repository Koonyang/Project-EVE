package eve.core.calc

import eve.core.Action
import eve.core.ToolParser
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class CalcIntentTest {
    @Test fun pureExpression() {
        assertEquals("1,234 나와요.", matchCalc("1000+234"))
        assertEquals("7,500 나와요.", matchCalc("3만/4는 얼마야?"))
    }

    @Test fun split() {
        assertEquals("한 명당 8,334원이에요.", matchCalc("2만 5천원 3명이서 나누면"))
        assertEquals("한 명당 7,500원이에요.", matchCalc("3만원 4명 엔빵"))
    }

    @Test fun discount() = assertEquals("할인하면 42,500원이에요.", matchCalc("5만원 15% 할인하면?"))

    @Test fun percentOf() = assertEquals("4,500 나와요.", matchCalc("3만의 15%"))

    @Test fun notIntercepted() {
        listOf("3시 30분 알람", "엄마한테 2만원 보냈다고 문자", "2명이 5시에 만나", "오늘 날씨", "1+1 행사 뭐 있어", "", "2026")
            .forEach { assertNull(matchCalc(it), it) }
    }

    @Test fun phoneNumbersAndDatesNotIntercepted() {
        listOf("010-1234-5678", "12/25", "2026-12-15", "02-123-4567", "2026/12/15").forEach { assertNull(matchCalc(it), it) }
        assertEquals("25 나와요.", matchCalc("100/4"))
        assertEquals("5 나와요.", matchCalc("8-3"))
    }

    @Test fun calculateTool() =
        assertEquals(Action.Calculate("3*4"), ToolParser.parse("calculate", """{"expr":"3*4"}""").getOrThrow())
}
