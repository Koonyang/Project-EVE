package eve.core

import eve.core.gauge.CountOp
import eve.core.gauge.Direction
import eve.core.gauge.GaugeKind
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class QuickCommandTest {
    private val now = ZonedDateTime.parse("2027-01-02T09:00:00+09:00")
    private fun act(t: String, at: ZonedDateTime = now) = QuickCommand.of(t, at)?.let { ToolParser.parse(it.name, it.arguments).getOrThrow() }
    private fun alarm(h: Int, m: Int = 0) = Action.SetAlarm(h, m, null, null)
    private fun timer(s: Int) = Action.SetTimer(s, null)
    private fun op(o: DeviceOp, v: Int? = null, ring: Boolean = false) = Action.DeviceControl(o, v, if (ring) VolumeStream.RING else VolumeStream.MEDIA)

    @Test fun plainCommands() {
        val cases = mapOf(
            "내일 아침 7시 알람 맞춰줘" to alarm(7), "오후 3시 20분에 깨워줘" to alarm(15, 20), "저녁 일곱 시 반 알람" to alarm(19, 30),
            "알람 오전 6시로 맞춰 줘." to alarm(6), "18시 알람" to alarm(18), "오후 12시 알람" to alarm(12),
            "5분 타이머" to timer(300), "타이머 1시간 30분 맞춰줘" to timer(5400), "한 시간 타이머 시작해줘" to timer(3600), "30초 타이머 해줘" to timer(30),
            "손전등 켜줘" to op(DeviceOp.FLASHLIGHT_ON), "플래시 꺼" to op(DeviceOp.FLASHLIGHT_OFF), "방해 금지 모드 켜 주세요" to op(DeviceOp.DND_ON),
            "소리 줄여줘" to op(DeviceOp.VOLUME_DOWN), "볼륨 좀 키워줘" to op(DeviceOp.VOLUME_UP), "벨소리 50%로 해줘" to op(DeviceOp.VOLUME_SET, 50, true),
            "소리 꺼줘" to op(DeviceOp.VOLUME_MUTE), "음소거" to op(DeviceOp.VOLUME_MUTE), "다음 곡" to op(DeviceOp.MEDIA_NEXT), "노래 멈춰" to op(DeviceOp.MEDIA_PAUSE),
            "유튜브 켜줘" to Action.OpenApp("유튜브"), "카카오톡 앱 열어줘" to Action.OpenApp("카카오톡"),
            "오늘 브리핑 해 줘" to Action.DailyBrief, "원신 레진 얼마야?" to Action.GenshinStatus, "실버 팰리스 기력 몇이야" to Action.SilverStatus,
        )
        val gauges = mapOf(
            "북쪽 어디야?" to Action.FindDirection(Direction.N), "남동쪽이 어디야" to Action.FindDirection(Direction.SE), "지금 무슨 방향이야?" to Action.FindDirection(Direction.N),
            "나침반 켜줘" to Action.FindDirection(Direction.N), "수평기 열어 줘" to Action.OpenGauge(GaugeKind.LEVEL), "자 켜줘" to Action.OpenGauge(GaugeKind.RULER),
            "계수기 켜줘" to Action.OpenGauge(GaugeKind.COUNTER), "계수기 하나 추가해줘" to Action.Count(CountOp.ADD), "계수기 올려" to Action.Count(CountOp.ADD),
            "계수기 초기화" to Action.Count(CountOp.RESET), "계수기 몇이야?" to Action.Count(CountOp.SHOW),
        )
        gauges.forEach { (t, a) -> assertEquals(a, act(t), t) }
        cases.forEach { (t, a) -> assertEquals(a, act(t), t) }
    }

    @Test fun anythingUnclearGoesToTheAi() = listOf(
        "7시 알람", "오전 12시 알람", "밤 12시 알람", "평일 오전 7시 알람", "오전 7시 알람 꺼줘", "오늘 오전 7시 알람", "내일 오후 3시 알람", "오전 7시 75분 알람",
        "타이머", "0분 타이머", "30분 뒤에 깨워줘", "손전등 켜져 있어?", "손전등 말고 불 켜줘!?",
        "볼륨 5로", "하나 추가해줘", "여기서 북쪽 출구 어디야?", "계수기 다섯 추가", "지금 몇이야?", "소리 300%로", "소리 많이 줄여줘", "음악 틀어줘", "브리핑 시간 바꿔줘", "레진 다 차면 알려줘", "안녕", "", "유튜브에서 노래 찾아 켜줘?",
    ).forEach { assertNull(act(it), it) }

    /** 해낸 뒤 앱이 답을 못 만들면 AI가 또 하게 된다. */
    @Test fun everyDoneCommandHasAnAppAnswer() {
        fun answer(t: String, a: Action, r: String) = assertNotNull(QuickReply.of(t, listOf(a to r), now), t)
        for (t in listOf("내일 아침 7시 알람 맞춰줘", "저녁 일곱 시 반 알람", "18시 알람", "알람 오전 6시로 맞춰 줘")) (act(t) as Action.SetAlarm).let { answer(t, it, QuickReply.Result.alarm(it)) }
        for (t in listOf("5분 타이머", "타이머 1시간 30분 맞춰줘")) (act(t) as Action.SetTimer).let { answer(t, it, QuickReply.Result.timer(it)) }
        for (t in listOf("손전등 켜줘", "방해 금지 모드 켜 주세요", "다음 곡")) (act(t) as Action.DeviceControl).let { answer(t, it, QuickReply.Result.device(it.op)) }
        answer("카카오톡 앱 열어줘", act("카카오톡 앱 열어줘")!!, QuickReply.Result.opened("카카오톡"))
    }

    @Test fun gaugesAnswerThemselves() {
        fun said(t: String, r: String, casual: Boolean = false) = QuickReply.of(t, listOf(act(t)!! to r), now, casual)
        assertEquals("북쪽은 왼쪽으로 45도예요. 지금은 북동쪽을 보고 있어요.", said("북쪽 어디야?", "북쪽은 왼쪽으로 45도예요. 지금은 북동쪽을 보고 있어요."))
        assertEquals("계수기 3이야.", said("계수기 하나 추가해줘", "계수기 3이에요.", casual = true))
        assertEquals("수평기 화면을 열었어요.", said("수평기 열어 줘", "수평기 화면을 열었어요."))
        assertNull(said("수평기 열어 줘", NEED_UNLOCK))
        assertNull(QuickReply.of("계수기 올리고 음악 틀어줘", listOf(Action.Count(CountOp.ADD) to "계수기 3이에요."), now))
    }

    @Test fun statusIsReadAsIs() {
        val resin = "레진 120/200 · 오늘 22:00에 꽉 참\n일퀘 2/4 함"
        fun said(t: String, r: String = resin, a: Action = Action.GenshinStatus) = QuickReply.of(t, listOf(a to r), now)
        assertEquals("레진 120, 오늘 22:00에 꽉 참. 일퀘 2/4 함.", said("원신 레진 얼마야?"))
        assertEquals("1월 2일. 일정 9:00 회의.", said("오늘 브리핑 해줘", "1월 2일\n일정  9:00 회의", Action.DailyBrief))
        assertNull(said("레진 지금 써야 할까?"))
        assertNull(said("오늘 우산 필요해?", a = Action.DailyBrief))
        assertNull(said("원신 레진 얼마야?", NEED_UNLOCK))
    }

    @Test fun appMustMatchExactly() {
        val apps = listOf(AppEntry("YouTube", "a"), AppEntry("YouTube Music", "b"), AppEntry("멜론", "c"))
        assertEquals("a", exactApp("유튜브", apps)?.packageName)
        assertNull(exactApp("와이파이", apps))
        assertNull(exactApp((act("5분 타이머 맞추고 유튜브 켜줘") as Action.OpenApp).name, apps), "이어지는 말은 그런 이름의 앱이 없어 AI로 간다")
        assertNull(exactApp("멜", apps))
    }
}
