package eve.core

import eve.core.gauge.GaugeKind
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 뻔한 말 한마디를 AI 없이 도구 호출로 바꾼다. 문장 전체가 정해진 모양일 때만 하고, 조금이라도 다르면 null(AI가 처리).
 * 앱 열기는 이름만 뽑으므로 부르는 쪽이 [exactApp]으로 그런 앱이 있는지 확인한다.
 */
object QuickCommand {
    fun of(text: String, now: ZonedDateTime): FunctionCall? {
        val t = text.trim().trimEnd('.', '!', '~', ' ').replace(Regex("\\s+"), " ")
        if (t.isEmpty() || t.length > MAX) return null
        return status(t) ?: gauge(t) ?: timer(t) ?: alarm(t, now.toLocalTime()) ?: device(t) ?: app(t)
    }

    private fun call(name: String, args: JsonObjectBuilder.() -> Unit = {}) = FunctionCall(name, buildJsonObject(args).toString())

    private fun status(t: String): FunctionCall? = when {
        BRIEF.matches(t) -> call("daily_brief")
        RESIN.matches(t) -> call("genshin_status")
        ENERGY.matches(t) -> call("silver_energy")
        else -> null
    }

    private fun gauge(t: String): FunctionCall? {
        WHERE.matchEntire(t)?.let { m -> return call("compass") { put("to", m.groupValues[1]) } }
        if (FACING.matches(t)) return call("compass")
        COUNT_UP.matchEntire(t)?.let { return call("counter") { put("op", "add") } }
        if (COUNT_RESET.matches(t)) return call("counter") { put("op", "reset") }
        if (COUNT_SHOW.matches(t)) return call("counter") { put("op", "show") }
        val kind = OPEN_GAUGE.matchEntire(t)?.groupValues?.get(1)?.let { n -> GaugeKind.entries.first { it.label == n } } ?: return null
        return if (kind == GaugeKind.COMPASS) call("compass") else call("open_gauge") { put("kind", kind.wire) }
    }

    private fun timer(t: String): FunctionCall? {
        val m = TIMER.matchEntire(t) ?: TIMER_FIRST.matchEntire(t) ?: return null
        val (h, min, s) = m.destructured
        val sec = (number(h) ?: 0) * 3600L + (number(min) ?: 0) * 60 + (number(s) ?: 0)
        return if (sec in 1..24 * 3600) call("set_timer") { put("seconds", sec) } else null
    }

    private fun alarm(t: String, now: LocalTime): FunctionCall? {
        val m = ALARM.matchEntire(t) ?: ALARM_FIRST.matchEntire(t) ?: return null
        val (day, part, hour, min, half) = m.destructured
        val h = hour24(part, number(hour) ?: return null) ?: return null
        val minute = if (half.isNotEmpty()) 30 else min.ifEmpty { "0" }.toInt()
        if (minute > 59) return null
        // 알람 앱은 다음에 오는 그 시각으로 맞춘다. 말한 날과 다르면 AI가 설명하게 둔다.
        val today = LocalTime.of(h, minute) > now
        if (day == "오늘" && !today || day == "내일" && today) return null
        return call("set_alarm") { put("hour", h); put("minute", minute) }
    }

    /** 오전인지 오후인지 헷갈리면 null. */
    private fun hour24(part: String, h: Int): Int? = when (part) {
        "" -> h.takeIf { it in 13..23 }
        "오전" -> h.takeIf { it in 1..11 }
        "새벽" -> h.takeIf { it in 1..6 }
        "아침" -> h.takeIf { it in 5..11 }
        "오후" -> if (h == 12) 12 else (h + 12).takeIf { h in 1..11 }
        "저녁" -> (h + 12).takeIf { h in 5..11 }
        "밤" -> (h + 12).takeIf { h in 8..11 }
        else -> null
    }

    private fun device(t: String): FunctionCall? {
        fun op(o: DeviceOp, ring: Boolean = false, value: Int? = null) = call("device_control") {
            put("action", o.wire)
            value?.let { put("value", it) }
            if (ring) put("stream", "ring")
        }
        TORCH.matchEntire(t)?.let { return op(if (it.groupValues[1] == "켜") DeviceOp.FLASHLIGHT_ON else DeviceOp.FLASHLIGHT_OFF) }
        DND.matchEntire(t)?.let { return op(if (it.groupValues[1] == "켜") DeviceOp.DND_ON else DeviceOp.DND_OFF) }
        VOLUME_TO.matchEntire(t)?.let { m ->
            val v = m.groupValues[2].toInt()
            return if (v <= 100) op(DeviceOp.VOLUME_SET, m.groupValues[1].startsWith("벨"), v) else null
        }
        VOLUME.matchEntire(t)?.let { m ->
            val o = when (m.groupValues[2]) { "줄여", "낮춰", "내려" -> DeviceOp.VOLUME_DOWN; "꺼" -> DeviceOp.VOLUME_MUTE; else -> DeviceOp.VOLUME_UP }
            return op(o, m.groupValues[1].startsWith("벨"))
        }
        return when {
            MUTE.matches(t) -> op(DeviceOp.VOLUME_MUTE)
            NEXT.matches(t) -> op(DeviceOp.MEDIA_NEXT)
            PREVIOUS.matches(t) -> op(DeviceOp.MEDIA_PREVIOUS)
            PAUSE.matches(t) -> op(DeviceOp.MEDIA_PAUSE)
            else -> null
        }
    }

    private fun app(t: String): FunctionCall? =
        APP.matchEntire(t)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { n -> call("open_app") { put("name", n) } }

    private fun number(s: String): Int? = s.trim().toIntOrNull() ?: (KOREAN.indexOf(s.trim()) + 1).takeIf { it > 0 }

    private const val MAX = 30
    private val KOREAN = listOf("한", "두", "세", "네", "다섯", "여섯", "일곱", "여덟", "아홉", "열", "열한", "열두")
    private val N = "\\d{1,3}|" + KOREAN.sortedByDescending { it.length }.joinToString("|")
    private const val GIVE = " ?(?:줘|줘요|주세요|줄래)?"
    private const val LENGTH_UNITS = "(?:(%s) ?시간)? ?(?:(\\d{1,3}) ?분)? ?(?:(\\d{1,4}) ?초)?"
    private val LENGTH = LENGTH_UNITS.replace("%s", N)
    private val SET = "(?: ?(?:좀 )?(?:맞춰|설정해|시작해|해)$GIVE)?"
    private val TIMER = Regex("$LENGTH ?(?:짜리 )?타이머$SET")
    private val TIMER_FIRST = Regex("타이머 $LENGTH$SET")
    private val TIME = "(?:(오늘|내일) )?(?:(오전|오후|새벽|아침|저녁|밤) ?)?($N) ?시(?: ?(\\d{1,2}) ?분| ?(반))?"
    private val ALARM = Regex("$TIME(?:에|으로|로)?(?: ?알람(?: ?(?:좀 )?(?:맞춰|설정해|해)$GIVE)?| ?깨워 ?(?:줘|줘요|주세요|줄래))")
    private val ALARM_FIRST = Regex("알람 $TIME(?:에|으로|로)?(?: ?(?:맞춰|설정해|해)$GIVE)?")

    private val TORCH = Regex("(?:손전등|플래시|플래쉬|후레쉬|후레시)(?:을|를)? ?(?:좀 )?(켜|꺼)$GIVE")
    private val DND = Regex("방해 ?금지(?: ?모드)?(?:를)? ?(?:좀 )?(켜|꺼)$GIVE")
    private const val SOUND = "(벨소리(?: ?볼륨)?|소리|볼륨|음량)(?:을|를)?"
    private val VOLUME_TO = Regex("$SOUND ?(\\d{1,3}) ?(?:%|퍼센트|프로)(?:로|으로)?(?: ?(?:맞춰|설정해|해)$GIVE)?")
    private val VOLUME = Regex("$SOUND ?(?:좀 |조금 )?(줄여|낮춰|내려|키워|높여|올려|꺼)$GIVE")
    private val MUTE = Regex("음소거(?: ?해$GIVE)?")
    private const val SONG = "(?:곡|노래)(?:으로|로)?"
    private val NEXT = Regex("다음 ?$SONG(?: ?(?:넘겨|넘어가|틀어|재생해)$GIVE)?")
    private val PREVIOUS = Regex("이전 ?$SONG(?: ?(?:돌아가|틀어|재생해)$GIVE)?")
    private val PAUSE = Regex("(?:노래|음악)(?:을|를)? ?(?:좀 )?(?:멈춰|꺼|정지해|일시 ?정지해)$GIVE")

    private val BRIEF = Regex("(?:오늘 |오늘의 |아침 )?브리핑(?: ?(?:좀 )?(?:해|읽어|들려|보여|알려)$GIVE)?")
    private const val HOW_MUCH = " ?(?:지금 )?(?:얼마|몇)(?:야|예요|이야|나 있어|나 남았어| 남았어|있어)?\\??"
    private val RESIN = Regex("(?:지금 )?(?:원신 )?레진(?:이)?(?:$HOW_MUCH)?")
    private val ENERGY = Regex("(?:지금 )?실버 ?팰리스 기력(?:이)?(?:$HOW_MUCH)?")

    private val WHERE = Regex("([동서남북]|북동|남동|남서|북서)쪽(?:이|은)? ?(?:지금 )?어디(?:야|예요|에요|지)?\\??")
    private val FACING = Regex("(?:나 )?(?:지금 )?(?:나 )?(?:무슨|어느) ?(?:방향|쪽)(?:을)? ?(?:이야|이에요|보고 ?있어)\\??")
    private val OPEN_GAUGE = Regex("(나침반|수평기|계수기|자)(?:을|를)? ?(?:좀 )?(?:켜|열어|띄워|보여)$GIVE")
    private val COUNT_UP = Regex("계수기(?:에)? ?(?:하나|1)? ?(?:더 )?(?:추가|더해|올려)(?:해)?$GIVE")
    private val COUNT_RESET = Regex("계수기(?:를)? ?(?:초기화|리셋)(?: ?해)?$GIVE")
    private val COUNT_SHOW = Regex("계수기(?:가)? ?(?:지금 )?(?:몇|얼마)(?:이야|이에요|야|예요)?\\??")

    private val APP = Regex("([가-힣A-Za-z0-9 ]{1,20}?)(?: ?앱)?(?:을|를)? ?(?:좀 )?(?:켜|열어|실행해) ?(?:줘|줘요|주세요|줄래)?")
}
