package eve.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

sealed interface Action {
    /** days: 1=일 … 7=토 (java.util.Calendar 규약) */
    data class SetAlarm(val hour: Int, val minute: Int, val label: String?, val days: List<Int>?) : Action
    data class SetTimer(val seconds: Int, val label: String?) : Action
    data class FindContact(val name: String) : Action
    data class SendSms(val to: String, val body: String) : Action
    data class Call(val to: String) : Action
    data class OpenApp(val name: String) : Action
    data class SearchInApp(val app: String, val query: String) : Action
    data class OpenUrl(val url: String) : Action
    data class RunRoutine(val name: String) : Action
    data class OperateScreen(val goal: String, val app: String?) : Action
    data class Remember(val fact: String, val topic: eve.core.memory.MemoryTopic? = null) : Action
    data class Forget(val fact: String) : Action
    data class Calculate(val expr: String) : Action
    data class RecallMemory(val query: String) : Action
    /** 지금 보고 있는 화면의 글자를 읽는다("이거 봐줘"). */
    data class LookAtScreen(val question: String?) : Action
    data class DeviceControl(val op: DeviceOp, val value: Int?, val stream: VolumeStream) : Action
    /** from/to: YYYY-MM-DD (to 포함). */
    data class CalendarList(val from: String, val to: String) : Action
    data class CalendarAdd(val title: String, val start: String, val end: String?, val place: String?, val repeat: String?) : Action
    data class CalendarUpdate(
        val ref: String, val title: String?, val start: String?, val end: String?, val place: String?,
        val scope: eve.core.calendar.CalScope?,
    ) : Action
    data class CalendarDelete(val ref: String, val scope: eve.core.calendar.CalScope?) : Action
    data class WebSearch(val query: String, val kind: eve.core.web.SearchKind) : Action
    data class ReadPage(val url: String) : Action
    /** arriveBy: YYYY-MM-DDTHH:mm */
    data class TravelTime(val to: String, val arriveBy: String?) : Action
    data class DepartureAlert(val to: String, val arriveBy: String) : Action
    data class DepartureCancel(val to: String, val arriveBy: String? = null) : Action
    /** 지금 있는 곳에서 가까운 곳을 찾는다. */
    data class NearbyPlace(val query: String) : Action
    /** 마주 앉은 상대와 말하는 통역 화면을 연다. language가 null이면 마지막에 쓴 언어. */
    data class Interpret(val language: String?) : Action
}

object ToolCatalog {
    internal fun tool(name: String, desc: String, required: List<String>, props: Map<String, Pair<String, String>>) =
        ToolSpec(function = FunctionSpec(name, desc, buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                props.forEach { (k, v) ->
                    putJsonObject(k) {
                        put("type", v.first)
                        put("description", v.second)
                        if (v.first == "array") putJsonObject("items") { put("type", "integer") }
                    }
                }
            }
            putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
        }))

    private const val WHEN_DESC = "YYYY-MM-DD(종일) 또는 YYYY-MM-DDTHH:mm"
    private const val PLACE_DESC = "장소 이름. 지점까지 구체적으로(예: 스타벅스 강남역점)"
    private const val TO_DESC = "전화번호. 이름만 알면 먼저 find_contact로 번호를 찾을 것"

    val specs: List<ToolSpec> = listOf(
        tool("set_alarm", "알람을 맞춘다", listOf("hour", "minute"), mapOf(
            "hour" to ("integer" to "시(0-23)"),
            "minute" to ("integer" to "분(0-59)"),
            "label" to ("string" to "알람 이름"),
            "days" to ("array" to "반복 요일. 1=일,2=월,…,7=토"),
        )),
        tool("set_timer", "타이머를 시작한다", listOf("seconds"), mapOf(
            "seconds" to ("integer" to "초 단위 길이"),
            "label" to ("string" to "타이머 이름"),
        )),
        tool("find_contact", "연락처에서 이름으로 전화번호를 찾는다", listOf("name"), mapOf(
            "name" to ("string" to "찾을 이름"),
        )),
        tool("send_sms", "문자를 보낸다. 사용자 확인 후 전송됨", listOf("to", "body"), mapOf(
            "to" to ("string" to TO_DESC),
            "body" to ("string" to "문자 내용"),
        )),
        tool("call", "전화를 건다. 사용자 확인 후 발신됨", listOf("to"), mapOf(
            "to" to ("string" to TO_DESC),
        )),
        tool("open_app", "설치된 앱을 실행한다", listOf("name"), mapOf(
            "name" to ("string" to "앱 이름"),
        )),
        tool("search_in_app", "앱에서 검색 결과 화면을 바로 연다. 지원: 유튜브, 네이버, 구글, 플레이스토어, 네이버지도, 카카오맵", listOf("app", "query"), mapOf(
            "app" to ("string" to "앱 이름"),
            "query" to ("string" to "검색어"),
        )),
        tool("open_url", "웹 주소나 앱 링크를 연다", listOf("url"), mapOf(
            "url" to ("string" to "scheme://로 시작하는 주소"),
        )),
        tool("operate_screen", "앱 화면을 보면서 눌러서 일을 처리한다(출석체크, 이어보기 등). 루틴이 있으면 run_routine 우선", listOf("goal"), mapOf(
            "goal" to ("string" to "화면에서 할 일"),
            "app" to ("string" to "시작할 앱 이름(없으면 지금 화면에서 시작)"),
        )),
        tool("remember", "사용자에 대해 오래 기억할 정보를 저장한다(이름, 관계, 취향, 습관 등)", listOf("fact"), mapOf(
            "fact" to ("string" to "기억할 내용 한 문장. 예: 사용자 이름은 수현, 엄마는 연락처에 '어머니'로 저장됨"),
            "topic" to ("string" to "profile|people|habits|prefs|corrections|misc 중 하나. 사용자가 네 실수를 고쳐 주면 corrections"),
        )),
        tool("recall_memory", "프롬프트에 없는 기억과 지난 대화 요약을 주제나 낱말로 찾는다", listOf("query"), mapOf(
            "query" to ("string" to "찾을 낱말 또는 주제(사람, 습관, 취향, 프로필, 교정, 기타)"),
        )),
        tool("forget", "저장된 기억과 그 내용이 든 지난 대화 요약을 지운다", listOf("fact"), mapOf(
            "fact" to ("string" to "지울 기억에 들어 있는 낱말이나 문장"),
        )),
        tool("calculate", "수식을 정확히 계산한다. 숫자 계산은 암산하지 말고 이것을 쓴다", listOf("expr"), mapOf(
            "expr" to ("string" to "계산할 식. 예: 35000/3, 50000*0.85, 3만+2천"),
        )),
        tool("look_at_screen", "지금 사용자가 보고 있는 화면의 글자를 읽는다. '이거 봐줘', '화면에 뭐야'처럼 화면을 가리킬 때만", emptyList(), mapOf(
            "question" to ("string" to "화면에서 알고 싶은 것(선택)"),
        )),
        tool("device_control", "손전등·볼륨·방해 금지·음악 재생을 직접 조작한다", listOf("action"), mapOf(
            "action" to ("string" to DeviceOp.entries.joinToString("|") { it.wire }),
            "value" to ("integer" to "volume_set일 때 0-100%"),
            "stream" to ("string" to "media|ring, 기본 media. 벨소리면 ring"),
        )),
        tool("calendar_list", "기간 안 일정을 본다. 수정·삭제 전에 반드시 이걸로 ref를 얻는다", listOf("from", "to"), mapOf(
            "from" to ("string" to "시작 날짜 YYYY-MM-DD"),
            "to" to ("string" to "끝 날짜 YYYY-MM-DD(포함)"),
        )),
        tool("calendar_add", "기본 캘린더에 일정을 바로 추가한다", listOf("title", "start"), mapOf(
            "title" to ("string" to "일정 제목"),
            "start" to ("string" to WHEN_DESC),
            "end" to ("string" to "$WHEN_DESC. 종일이면 마지막 날짜(포함). 없으면 1시간(종일은 하루)"),
            "place" to ("string" to "장소"),
            "repeat" to ("string" to "none|daily|weekly|monthly|yearly"),
        )),
        tool("calendar_update", "일정을 고친다. 바꿀 항목만 넣는다. 해당 일정이 여럿이면 짐작하지 말고 사용자에게 먼저 물어본다", listOf("ref"), mapOf(
            "ref" to ("string" to "calendar_list 결과의 [ ] 안 값"),
            "title" to ("string" to "새 제목"),
            "start" to ("string" to WHEN_DESC),
            "end" to ("string" to "$WHEN_DESC. 종일이면 마지막 날짜(포함)"),
            "place" to ("string" to "새 장소"),
            "scope" to ("string" to "반복 일정일 때 this(이번만)|all(전체)"),
        )),
        tool("calendar_delete", "일정을 지운다. 해당 일정이 여럿이면 짐작하지 말고 사용자에게 먼저 물어본다", listOf("ref"), mapOf(
            "ref" to ("string" to "calendar_list 결과의 [ ] 안 값"),
            "scope" to ("string" to "반복 일정일 때 this(이번만)|all(전체)"),
        )),
        tool("web_search", "인터넷에서 찾아 답한다(최신 정보·맛집·뉴스 등). 결과의 날짜를 보고 오래된 글은 믿지 않는다. 답할 때 출처 링크 하나를 붙인다", listOf("query"), mapOf(
            "query" to ("string" to "검색어. 날씨·시세·행사처럼 때가 중요하면 날짜를 넣는다"),
            "kind" to ("string" to "web|news|blog|local, 기본 web. 가게·장소는 local"),
        )),
        tool("read_page", "웹페이지 본문을 읽는다. web_search 결과 링크를 더 자세히 볼 때", listOf("url"), mapOf(
            "url" to ("string" to "http(s):// 주소"),
        )),
        tool("travel_time", "현재 위치에서 대중교통으로 얼마나 걸리는지, 언제 나가야 하는지 알아본다", listOf("to"), mapOf(
            "to" to ("string" to PLACE_DESC),
            "arrive_by" to ("string" to "도착해야 하는 시각 YYYY-MM-DDTHH:mm(선택)"),
        )),
        tool("nearby_place", "현재 위치에서 가까운 곳과 거리, 걸어서 걸리는 시간을 찾는다(버스정류장, 지하철역, 편의점, 약국 등). 현재 위치는 이 도구가 알아낸다", listOf("query"), mapOf(
            "query" to ("string" to "찾을 곳의 종류나 이름만. 예: 버스정류장, 약국, 스타벅스"),
        )),
        tool("departure_alert", "도착 시각에 맞춰 나갈 때가 되면 알려 주도록 예약한다. 캘린더에 장소가 있는 일정은 자동으로 알리니 따로 예약하지 않는다. 시각을 바꿀 때는 옛 예약을 departure_cancel로 끄고 새로 예약한다", listOf("to", "arrive_by"), mapOf(
            "to" to ("string" to PLACE_DESC),
            "arrive_by" to ("string" to "도착해야 하는 시각 YYYY-MM-DDTHH:mm"),
        )),
        tool("departure_cancel", "출발 알림을 끈다", listOf("to"), mapOf(
            "to" to ("string" to "끌 출발 알림의 장소나 일정 제목"),
            "arrive_by" to ("string" to "같은 장소가 여럿일 때 도착 시각 YYYY-MM-DDTHH:mm(선택)"),
        )),
        tool("interpret", "외국인과 번갈아 말하는 대화 통역 화면을 연다. 한 문장 번역만 원하면 쓰지 않는다", emptyList(), mapOf(
            "language" to ("string" to "상대가 쓰는 언어: 영어|일본어|중국어. 말하지 않았으면 생략"),
        )),
        tool("run_routine", "등록된 루틴을 실행한다. 시스템 프롬프트의 루틴 목록에 있는 이름만", listOf("name"), mapOf(
            "name" to ("string" to "루틴 이름"),
        )),
    )
}

object ToolParser {
    fun parse(name: String, argumentsJson: String): Result<Action> = runCatching {
        val o = try {
            EveJson.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject
        } catch (e: Exception) {
            throw IllegalArgumentException("인자 JSON 형식 오류")
        }
        when (name) {
            "set_alarm" -> Action.SetAlarm(
                o.int("hour").also { require(it in 0..23) { "hour 범위 오류" } },
                o.int("minute").also { require(it in 0..59) { "minute 범위 오류" } },
                o.optStr("label"),
                (o["days"] as? JsonArray)?.map { d ->
                    d.jsonPrimitive.int.also { require(it in 1..7) { "days 범위 오류" } }
                },
            )
            "set_timer" -> Action.SetTimer(
                o.int("seconds").also { require(it > 0) { "seconds는 양수여야 함" } },
                o.optStr("label"),
            )
            "find_contact" -> Action.FindContact(o.str("name"))
            "send_sms" -> Action.SendSms(o.str("to"), o.str("body"))
            "call" -> Action.Call(o.str("to"))
            "open_app" -> Action.OpenApp(o.str("name"))
            "search_in_app" -> Action.SearchInApp(o.str("app"), o.str("query"))
            "open_url" -> Action.OpenUrl(o.str("url").also {
                require(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://\\S+$").matches(it)) { "url 형식 오류" }
            })
            "run_routine" -> Action.RunRoutine(o.str("name"))
            "operate_screen" -> Action.OperateScreen(o.str("goal"), o.optStr("app"))
            "remember" -> Action.Remember(o.str("fact"), o.optStr("topic")?.let { t ->
                eve.core.memory.MemoryTopic.entries.firstOrNull { it.name.equals(t, ignoreCase = true) }
            })
            "recall_memory" -> Action.RecallMemory(o.str("query"))
            "forget" -> Action.Forget(o.str("fact"))
            "calculate" -> Action.Calculate(o.str("expr"))
            "look_at_screen" -> Action.LookAtScreen(o.optStr("question"))
            "device_control" -> {
                val a = o.str("action")
                val op = DeviceOp.entries.firstOrNull { it.wire == a } ?: throw IllegalArgumentException("알 수 없는 action: $a")
                val value = (o["value"] as? JsonPrimitive)?.intOrNull
                if (op == DeviceOp.VOLUME_SET) require(value != null && value in 0..100) { "volume_set은 value 0-100 필요" }
                val stream = when (o.optStr("stream")?.lowercase()) {
                    null, "media" -> VolumeStream.MEDIA
                    "ring" -> VolumeStream.RING
                    else -> throw IllegalArgumentException("stream은 media|ring")
                }
                Action.DeviceControl(op, value.takeIf { op == DeviceOp.VOLUME_SET }, stream)
            }
            "calendar_list" -> Action.CalendarList(o.date("from"), o.date("to"))
            "calendar_add" -> Action.CalendarAdd(
                o.str("title"), o.whenStr("start")!!, o.whenStr("end", optional = true), o.optStr("place"),
                o.optStr("repeat")?.also { eve.core.calendar.repeatRule(it) },
            )
            "calendar_update" -> Action.CalendarUpdate(
                o.ref(), o.optStr("title"), o.whenStr("start", optional = true), o.whenStr("end", optional = true),
                o.optStr("place"), o.scope(),
            )
            "calendar_delete" -> Action.CalendarDelete(o.ref(), o.scope())
            "travel_time" -> Action.TravelTime(o.str("to"), o.clock("arrive_by", optional = true))
            "nearby_place" -> Action.NearbyPlace(o.str("query"))
            "departure_alert" -> Action.DepartureAlert(o.str("to"), o.clock("arrive_by")!!)
            "departure_cancel" -> Action.DepartureCancel(o.str("to"), o.clock("arrive_by", optional = true))
            "interpret" -> Action.Interpret(o.optStr("language"))
            "read_page" -> Action.ReadPage(o.str("url").also {
                require(Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(it)) { "url 형식 오류(http/https)" }
            })
            "web_search" -> Action.WebSearch(o.str("query"), o.optStr("kind")?.lowercase()?.let { k ->
                eve.core.web.SearchKind.entries.firstOrNull { it.wire == k } ?: throw IllegalArgumentException("kind는 web|news|blog|local")
            } ?: eve.core.web.SearchKind.WEB)
            else -> throw IllegalArgumentException("알 수 없는 도구: $name")
        }
    }

    private val UTC = java.time.ZoneOffset.UTC

    private fun JsonObject.date(k: String): String =
        str(k).also { require(it.length == 10 && eve.core.calendar.parseWhen(it, UTC) != null) { "$k 형식 오류(YYYY-MM-DD)" } }

    private fun JsonObject.whenStr(k: String, optional: Boolean = false): String? {
        val v = if (optional) optStr(k) ?: return null else str(k)
        require(eve.core.calendar.parseWhen(v, UTC) != null) { "$k 형식 오류(YYYY-MM-DD 또는 YYYY-MM-DDTHH:mm)" }
        return v
    }

    /** 날짜만 있는 값은 받지 않는다. */
    private fun JsonObject.clock(k: String, optional: Boolean = false): String? =
        whenStr(k, optional)?.also { require(it.length > 10) { "$k 형식 오류(YYYY-MM-DDTHH:mm)" } }

    private fun JsonObject.ref(): String = str("ref").also { require(eve.core.calendar.parseRef(it) != null) { "ref 형식 오류. calendar_list로 먼저 찾을 것" } }

    private fun JsonObject.scope(): eve.core.calendar.CalScope? = when (optStr("scope")?.lowercase()) {
        null -> null
        "this" -> eve.core.calendar.CalScope.THIS
        "all" -> eve.core.calendar.CalScope.ALL
        else -> throw IllegalArgumentException("scope는 this|all")
    }

    private fun JsonObject.int(k: String): Int =
        (this[k] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("$k 누락 또는 정수 아님")

    private fun JsonObject.str(k: String): String =
        optStr(k) ?: throw IllegalArgumentException("$k 누락")

    private fun JsonObject.optStr(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
}
