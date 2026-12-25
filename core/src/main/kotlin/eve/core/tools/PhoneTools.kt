package eve.core.tools

import eve.core.Action
import eve.core.DeviceOp
import eve.core.VolumeStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

private const val TO_DESC = "전화번호. 이름만 알면 먼저 find_contact로 번호를 찾을 것"

internal val phoneTools = listOf<Tool<*>>(
    tool<Action.SetAlarm>(
        "set_alarm", "알람을 맞춘다",
        number("hour", "시(0-23)"),
        number("minute", "분(0-59)"),
        optText("label", "알람 이름"),
        optNumbers("days", "반복 요일. 1=일,2=월,…,7=토"),
        lock = LockRule.ANYONE, usage = nameOnly,
    ) {
        Action.SetAlarm(
            int("hour").also { require(it in 0..23) { "hour 범위 오류" } },
            int("minute").also { require(it in 0..59) { "minute 범위 오류" } },
            optStr("label"),
            (this["days"] as? JsonArray)?.map { d ->
                d.jsonPrimitive.int.also { require(it in 1..7) { "days 범위 오류" } }
            },
        )
    },
    tool<Action.SetTimer>(
        "set_timer", "타이머를 시작한다",
        number("seconds", "초 단위 길이"),
        optText("label", "타이머 이름"),
        lock = LockRule.ANYONE, usage = nameOnly,
    ) { Action.SetTimer(int("seconds").also { require(it > 0) { "seconds는 양수여야 함" } }, optStr("label")) },
    tool<Action.FindContact>(
        "find_contact", "연락처에서 이름으로 전화번호를 찾는다",
        text("name", "찾을 이름"),
        lock = LockRule.LOOKUP, usage = nameOnly,
    ) { Action.FindContact(str("name")) },
    tool<Action.SendSms>(
        "send_sms", "문자를 보낸다. 사용자 확인 후 전송됨",
        text("to", TO_DESC),
        text("body", "문자 내용"),
        lock = LockRule.CONTACT, usage = nameOnly,
        confirm = { a, who -> "문자 보내기" to "받는 사람: $who\n\n${a.body}" },
    ) { Action.SendSms(str("to"), str("body")) },
    tool<Action.Call>(
        "call", "전화를 건다. 사용자 확인 후 발신됨",
        text("to", TO_DESC),
        lock = LockRule.CONTACT, usage = nameOnly,
        confirm = { _, who -> "전화 걸기" to who },
    ) { Action.Call(str("to")) },
)

internal val deviceControl = tool<Action.DeviceControl>(
    "device_control", "손전등·볼륨·방해 금지·음악 재생을 직접 조작한다",
    text("action", DeviceOp.entries.joinToString("|") { it.wire }),
    optNumber("value", "volume_set일 때 0-100%"),
    optText("stream", "media|ring. '소리', '볼륨'은 media. '벨소리'라고 콕 집어 말할 때만 ring"),
    lock = LockRule.ANYONE, usage = nameOnly,
) {
    val a = str("action")
    val op = DeviceOp.entries.firstOrNull { it.wire == a } ?: bad("알 수 없는 action: $a")
    val value = optInt("value")
    if (op == DeviceOp.VOLUME_SET) require(value != null && value in 0..100) { "volume_set은 value 0-100 필요" }
    val stream = when (optStr("stream")?.lowercase()) {
        null, "media" -> VolumeStream.MEDIA
        "ring" -> VolumeStream.RING
        else -> bad("stream은 media|ring")
    }
    Action.DeviceControl(op, value.takeIf { op == DeviceOp.VOLUME_SET }, stream)
}
