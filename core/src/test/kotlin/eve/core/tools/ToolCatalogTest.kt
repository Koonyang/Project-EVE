package eve.core.tools

import eve.core.Action
import eve.core.ToolCatalog
import java.lang.reflect.Modifier
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** 정의 하나로 모은 대신 컴파일러가 못 잡아 주는 빠뜨림을 여기서 잡는다. */
class ToolCatalogTest {
    @Test fun everyActionHasExactlyOneTool() {
        val actions = Action::class.java.declaredClasses.filter { !it.isInterface && !Modifier.isAbstract(it.modifiers) }.toSet()
        assertEquals(actions, ToolCatalog.tools.map { it.type }.toSet())
        assertEquals(actions.size, ToolCatalog.tools.size)
        assertEquals(actions.size, ToolCatalog.tools.map { it.name }.toSet().size)
    }

    /** 잠긴 폰에서 본인 목소리 없이 되는 도구가 실수로 늘지 않게 못 박는다. */
    @Test fun onlyTheseRunForAnyoneWhenLocked() = assertEquals(
        setOf("set_alarm", "set_timer", "calculate", "device_control", "web_search", "read_page", "compare_report", "compass", "counter"),
        ToolCatalog.tools.filter { it.lock == LockRule.ANYONE }.map { it.name }.toSet(),
    )

    @Test fun onlySmsAndCallAreContactActions() = assertEquals(
        setOf("send_sms", "call"),
        ToolCatalog.tools.filter { it.lock == LockRule.CONTACT }.map { it.name }.toSet(),
    )

    @Test fun confirmTextIsWrittenForPeople() {
        fun text(a: Action, who: String = "") = ToolCatalog.of(a).confirmText(a, who)
        assertEquals("문자 보내기" to "받는 사람: 엄마 (010)\n\n늦어", text(Action.SendSms("010", "늦어"), "엄마 (010)"))
        assertEquals("전화 걸기" to "엄마 (010)", text(Action.Call("010"), "엄마 (010)"))
        assertEquals("화면 조작" to "원신: 출석", text(Action.OperateScreen("출석", "원신")))
        assertEquals("화면 조작" to "출석", text(Action.OperateScreen("출석", null)))
        assertEquals("출발 알림" to "강남역 · 2026-12-23 15:00까지", text(Action.DepartureAlert("강남역", "2026-12-23T15:00")))
    }
}
