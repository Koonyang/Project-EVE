package eve.core

import eve.core.QuickReply.Result
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class QuickReplyTest {
    private val now = ZonedDateTime.parse("2026-12-25T14:00+09:00[Asia/Seoul]")
    private fun alarm(h: Int, m: Int = 0, vararg days: Int) = Action.SetAlarm(h, m, null, days.toList().ifEmpty { null })
    private fun say(text: String, a: Action.SetAlarm) = QuickReply.of(text, listOf(a to Result.alarm(a)), now)
    private fun device(text: String, op: DeviceOp, result: String = Result.device(op)) =
        QuickReply.of(text, listOf(Action.DeviceControl(op, null, VolumeStream.MEDIA) to result), now)
    private fun open(text: String, name: String, label: String = name) =
        QuickReply.of(text, listOf(Action.OpenApp(name) to Result.opened(label)), now)

    /** 실제로 언제 울릴지 말해 줘서, 잘못 알아들었으면 바로 알 수 있다. */
    @Test fun alarmSaysWhenItRings() {
        assertEquals("내일 오전 7시 알람 맞췄어요.", say("7시 알람", alarm(7)))
        assertEquals("오늘 오후 3시 30분 알람 맞췄어요.", say("3시 반 알람 맞춰줘", alarm(15, 30)))
        assertEquals("내일 오전 12시 5분 알람 맞췄어요.", say("0시 5분 알람", alarm(0, 5)))
        assertEquals("오늘 오후 12시 알람 맞췄어요.", QuickReply.of("12시 알람", listOf(alarm(12) to Result.alarm(alarm(12))), now.withHour(9)))
        assertEquals("평일 오전 6시 40분 알람 맞췄어요.", say("평일마다 6시 40분 알람 맞춰줘", alarm(6, 40, 2, 3, 4, 5, 6)))
        assertEquals("매주 월요일, 일요일 오전 8시 알람 맞췄어요.", say("월요일 일요일 8시 알람", alarm(8, 0, 1, 2)))
    }

    @Test fun alarmOnAnotherDayIsLeftToTheAi() {
        assertNull(say("모레 7시 알람", alarm(7)))
        assertNull(say("토요일 7시 알람", alarm(7)))
        assertNull(say("28일 7시 알람", alarm(7)))
    }

    @Test fun timerAndDevice() {
        fun t(s: Int) = Action.SetTimer(s, null).let { QuickReply.of("타이머", listOf(it to Result.timer(it)), now) }
        assertEquals("3분 타이머 시작했어요.", t(180))
        assertEquals("1시간 30분 타이머 시작했어요.", t(5400))
        assertEquals("1분 5초 타이머 시작했어요.", t(65))
        assertEquals("손전등 켰어요.", device("불 좀 켜봐 폰 손전등", DeviceOp.FLASHLIGHT_ON))
        assertEquals("멈췄어요.", device("노래 꺼", DeviceOp.MEDIA_PAUSE))
    }

    @Test fun volumeSaysTheRealLevel() {
        val v = Action.DeviceControl(DeviceOp.VOLUME_SET, 30, VolumeStream.MEDIA)
        fun of(a: Action.DeviceControl, r: String) = QuickReply.of("소리 30퍼센트로", listOf(a to r), now)
        assertEquals("소리 33퍼센트로 맞췄어요.", of(v, Result.volume(VolumeStream.MEDIA, 33)))
        assertEquals("벨소리 껐어요.", of(v.copy(stream = VolumeStream.RING), Result.volume(VolumeStream.RING, 0)))
        assertNull(of(v, "방해 금지 중이라 벨소리 볼륨을 못 바꿔요"))
    }

    @Test fun failureIsExplainedByTheAi() {
        assertNull(device("손전등 켜줘", DeviceOp.FLASHLIGHT_ON, "이 폰은 손전등을 못 써요"))
        assertNull(device("방해 금지 켜줘", DeviceOp.DND_ON, "설정에서 빌레의 방해 금지 접근을 허용해 주세요"))
        assertNull(QuickReply.of("7시 알람", listOf(alarm(7) to "처리할 수 있는 앱 없음"), now))
        assertNull(QuickReply.of("7시 알람", emptyList(), now))
    }

    @Test fun everyDeviceOpHasAnAnswer() = DeviceOp.entries.forEach { op ->
        val volume = op.name.startsWith("VOLUME")
        val a = Action.DeviceControl(op, null, VolumeStream.MEDIA)
        assertTrue(QuickReply.of("해줘", listOf(a to if (volume) Result.volume(a.stream, 50) else Result.device(op)), now) != null, op.name)
    }

    /** 앱을 열고 나서 할 일이 더 있으면 AI가 이어서 해야 한다. */
    @Test fun openingAnAppMustBeTheWholeRequest() {
        assertEquals("유튜브 열었어요.", open("유튜브 켜줘", "유튜브"))
        assertEquals("카카오톡 열었어요.", open("카톡", "카톡", "카카오톡"))
        assertEquals("네이버 지도 열었어요.", open("네이버 지도 앱 좀 열어줘", "네이버 지도"))
        assertNull(open("배민 주문 내역 열어줘", "배민"))
        assertNull(open("유튜브 켜서 첫 번째 영상 틀어줘", "유튜브"))
        assertNull(open("유튜브에서 피아노 틀어줘", "유튜브"))
    }

    @Test fun moreThanOneThingIsNotSingle() {
        for (t in listOf("타이머 10분 맞추고 손전등 켜줘", "불 켜줘 그리고 노래도 틀어줘", "6시랑 6시 10분 알람", "아침 6시 7시 알람",
            "손전등 켜서 비춰줘", "노래 끄고", "7시 알람 맞춰줘, 내일 날씨는", "알람 두 개", "7시에 깨워줘 몇 시간 자는 거지?", "소리 몇이야")
        ) assertFalse(QuickReply.isSingleRequest(t), t)
        for (t in listOf("7시 알람", "라면 끓이게 3분 타이머", "벨소리 최대로 키워", "방해 금지 켜줘", "다음 노래", "한 시간 반 타이머", "주말엔 아침 9시에 깨워줘"))
            assertTrue(QuickReply.isSingleRequest(t), t)
    }

    @Test fun casualDropsYo() =
        assertEquals("손전등 켰어.", QuickReply.of("불", listOf(Action.DeviceControl(DeviceOp.FLASHLIGHT_ON, null, VolumeStream.MEDIA) to "손전등 켬"), now, casual = true))
}
