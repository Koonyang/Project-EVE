package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ToolsTest {
    @Test fun parsesSetAlarm() =
        assertEquals(Action.SetAlarm(7, 30, "기상", null),
            ToolParser.parse("set_alarm", """{"hour":7,"minute":30,"label":"기상"}""").getOrThrow())

    @Test fun parsesAlarmDays() =
        assertEquals(Action.SetAlarm(6, 0, null, listOf(2, 3)),
            ToolParser.parse("set_alarm", """{"hour":6,"minute":0,"days":[2,3]}""").getOrThrow())

    @Test fun rejectsOutOfRangeAlarm() =
        assertTrue(ToolParser.parse("set_alarm", """{"hour":24,"minute":0}""").isFailure)

    @Test fun rejectsNonPositiveTimer() =
        assertTrue(ToolParser.parse("set_timer", """{"seconds":0}""").isFailure)

    @Test fun parsesSendSms() =
        assertEquals(Action.SendSms("01012345678", "늦어"),
            ToolParser.parse("send_sms", """{"to":"01012345678","body":"늦어"}""").getOrThrow())

    @Test fun parsesSearchInApp() =
        assertEquals(Action.SearchInApp("유튜브", "밤수록"),
            ToolParser.parse("search_in_app", """{"app":"유튜브","query":"밤수록"}""").getOrThrow())

    @Test fun rejectsNonUrl() =
        assertTrue(ToolParser.parse("open_url", """{"url":"그냥 글자"}""").isFailure)

    @Test fun failsOnMalformedJson() =
        assertTrue(ToolParser.parse("call", "{to:").isFailure)

    @Test fun failsOnMissingField() =
        assertTrue(ToolParser.parse("call", "{}").isFailure)

    @Test fun failsOnUnknownTool() {
        val r = ToolParser.parse("delete_all", "{}")
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("알 수 없는 도구"))
    }

    @Test fun catalogHasAllTools() = assertEquals(
        setOf("set_alarm", "set_timer", "find_contact", "send_sms", "call", "open_app", "search_in_app", "open_url", "run_routine", "operate_screen", "remember", "forget", "calculate", "recall_memory", "look_at_screen", "device_control"),
        ToolCatalog.specs.map { it.function.name }.toSet())
}
