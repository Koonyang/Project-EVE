package eve.core

import eve.core.life.LifeText
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * 결과가 뻔한 한 가지 명령(알람, 타이머, 기기 조작, 앱 열기)은 AI를 다시 부르지 않고 앱이 바로 답한다.
 * 조금이라도 애매하면 null을 돌려 예전처럼 AI가 이어서 처리한다.
 */
object QuickReply {
    /** 성공했을 때 실행기가 AI에 돌려주는 글. 여기 적힌 모양일 때만 성공으로 본다. */
    object Result {
        fun alarm(a: Action.SetAlarm) = "알람을 %02d:%02d에 맞춤".format(a.hour, a.minute)
        fun timer(a: Action.SetTimer) = "타이머 ${a.seconds}초 시작"
        fun opened(label: String) = "$label$OPENED"
        fun volume(stream: VolumeStream, percent: Int) = "${if (stream == VolumeStream.RING) "벨소리" else "미디어"} 볼륨 $percent%"
        /** 볼륨 말고 나머지. 볼륨은 실제로 맞춰진 크기를 알아야 해서 [volume]을 쓴다. */
        fun device(op: DeviceOp): String = when (op) {
            DeviceOp.FLASHLIGHT_ON -> "손전등 켬"
            DeviceOp.FLASHLIGHT_OFF -> "손전등 끔"
            DeviceOp.DND_ON -> "방해 금지 켬"
            DeviceOp.DND_OFF -> "방해 금지 끔"
            DeviceOp.MEDIA_PLAY -> "재생"
            DeviceOp.MEDIA_PAUSE -> "일시정지"
            DeviceOp.MEDIA_NEXT -> "다음 곡"
            DeviceOp.MEDIA_PREVIOUS -> "이전 곡"
            DeviceOp.VOLUME_UP, DeviceOp.VOLUME_DOWN, DeviceOp.VOLUME_SET, DeviceOp.VOLUME_MUTE -> error("volume을 쓸 것")
        }
        internal const val OPENED = " 실행함"
    }

    /**
     * @param done 이번에 부른 도구와 결과 전부
     * @param casual 반말로 답할지
     */
    fun of(userText: String, done: List<Pair<Action, String>>, now: ZonedDateTime, casual: Boolean = false): String? {
        life(userText, done, casual)?.let { return it }
        status(userText, done, casual)?.let { return it }
        gauge(userText, done, casual)?.let { return it }
        if (done.isEmpty() || !isSingleRequest(userText)) return null
        val lines = done.map { (a, r) -> line(userText, a, r, now) ?: return null }.distinct()
        return lines.joinToString(" ") { (if (casual) it.removeSuffix("요") else it) + "." }
    }

    /**
     * 생활 기록장은 답 문장을 실행기가 만든다([eve.core.life.LifeText]). 숫자를 AI가 옮기다 틀리지 않게 그대로 말한다.
     * 이유나 조언을 묻거나 다른 일이 섞였으면 AI에 넘긴다.
     */
    private fun life(text: String, done: List<Pair<Action, String>>, casual: Boolean): String? {
        if (done.isEmpty() || done.any { (a, r) -> a !is Action.Life || !(r.endsWith("요.") || r.endsWith("요?")) }) return null
        val t = text.trim()
        if (t.length > MAX_LIFE_LENGTH || LIFE_THINK.containsMatchIn(t)) return null
        // 지우거나 고치려고 먼저 찾아본 것이면 아직 할 일이 남았다.
        if (done.all { it.first is Action.QueryLog } && LIFE_CHANGE.containsMatchIn(t)) return null
        // "커피 4500원이랑 버스 1500원"은 적은 건수만큼 말한 것이다.
        if (done.any { it.first !is Action.QueryLog } && MORE_TO_DO.containsMatchIn(if (done.size > 1) t.replace(LIFE_AND, " ") else t.replace(COMMA_NUMBER, ""))) return null
        val said = done.map { it.second }.distinct().joinToString(" ")
        return if (casual) LifeText.casual(said) else said
    }

    /** 브리핑과 게임 상태는 글이 이미 답이다. 통째로 물었을 때만 그대로 말하고, 판단을 묻거나 하나만 물으면 AI에 넘긴다. */
    private fun status(text: String, done: List<Pair<Action, String>>, casual: Boolean): String? {
        val (action, result) = done.singleOrNull() ?: return null
        val asked = when (action) {
            Action.DailyBrief -> ASKS_BRIEF
            Action.GenshinStatus, Action.SilverStatus -> ASKS_GAME
            else -> return null
        }
        val t = text.trim()
        if (t.length > MAX_LENGTH || !asked.containsMatchIn(t) || JUDGE.containsMatchIn(t) || LIFE_THINK.containsMatchIn(t) || MORE_TO_DO.containsMatchIn(t)) return null
        if (result.isBlank() || result.startsWith("오류") || result == CANCELLED || result == NEED_UNLOCK) return null
        return readable(result).let { if (casual) LifeText.casual(it) else it }
    }

    /** 나침반·계수기·도구 화면은 결과가 이미 답이다. 다른 일이 섞였으면 AI에 넘긴다. */
    private fun gauge(text: String, done: List<Pair<Action, String>>, casual: Boolean): String? {
        val (action, result) = done.singleOrNull() ?: return null
        val t = text.trim()
        if (action !is Action.Gauge || !result.endsWith("요.") || t.length > MAX_LENGTH || MORE_TO_DO.containsMatchIn(t) || JUDGE.containsMatchIn(t)) return null
        return if (casual) LifeText.casual(result) else result
    }

    /** 화면용 줄글을 소리 내어 읽어도 되는 문장으로. */
    internal fun readable(text: String): String = text.lines().map { it.replace(Regex("[\\s\u3000]+"), " ").trim() }.filter { it.isNotEmpty() }
        .joinToString(" ") { l -> l.replace(GAUGE, "$1 $2").replace(" · ", ", ").let { if (it.last() in ".!?)") it else "$it." } }

    /** 일이 하나뿐이고 묻는 말이 아닌지. 헷갈리면 false(AI를 한 번 더 부를 뿐 틀리지는 않는다). */
    internal fun isSingleRequest(text: String): Boolean {
        val t = text.trim()
        return t.length <= MAX_LENGTH && !MORE_TO_DO.containsMatchIn(t) && !ASKS.containsMatchIn(t) && CLOCK.findAll(t).count() <= 1
    }

    /** 바코드를 띄우거나 루틴을 돌린 뒤에도 할 일이 남은 말인지("바코드 띄워 주고 혜택도 설명해 줘"). */
    internal fun wantsMore(text: String): Boolean = THEN.containsMatchIn(text)

    private fun line(text: String, a: Action, result: String, now: ZonedDateTime): String? = when (a) {
        is Action.SetAlarm -> when {
            result != Result.alarm(a) -> null
            // 알람 앱은 날짜를 못 정한다. 오늘·내일이 아닌 날을 말했으면 AI가 설명하게 둔다.
            a.days.isNullOrEmpty() && OTHER_DAY.containsMatchIn(text) -> null
            else -> "${alarmDay(a, now)} ${clock(a.hour, a.minute)} 알람 맞췄어요"
        }
        is Action.SetTimer -> if (result == Result.timer(a)) "${length(a.seconds)} 타이머 시작했어요" else null
        is Action.DeviceControl -> device(a, result)
        is Action.OpenApp -> result.takeIf { it.endsWith(Result.OPENED) }?.removeSuffix(Result.OPENED)
            ?.takeIf { onlyOpens(text, a.name, it) }?.let { "$it 열었어요" }
        else -> null
    }

    private fun alarmDay(a: Action.SetAlarm, now: ZonedDateTime): String {
        val days = a.days.orEmpty().toSet()
        return when {
            days.isEmpty() -> if (LocalTime.of(a.hour, a.minute) > now.toLocalTime()) "오늘" else "내일"
            days.size == 7 -> "매일"
            days == setOf(2, 3, 4, 5, 6) -> "평일"
            days == setOf(1, 7) -> "주말"
            else -> "매주 " + days.sortedBy { (it + 5) % 7 }.joinToString(", ") { "일월화수목금토"[it - 1] + "요일" }
        }
    }

    private fun clock(h: Int, m: Int) =
        (if (h < 12) "오전 " else "오후 ") + "${(h + 11) % 12 + 1}시" + if (m == 0) "" else " ${m}분"

    private fun length(sec: Int) = listOf(sec / 3600 to "시간", sec / 60 % 60 to "분", sec % 60 to "초")
        .filter { it.first > 0 }.joinToString(" ") { "${it.first}${it.second}" }

    private fun device(a: Action.DeviceControl, result: String): String? {
        if (a.op in VOLUME) {
            // 폰은 단계가 있어 말한 크기와 조금 다를 수 있다. 실제로 맞춰진 크기를 말한다.
            val percent = Regex("볼륨 (\\d+)%$").find(result)?.groupValues?.get(1)?.toInt() ?: return null
            if (result != Result.volume(a.stream, percent)) return null
            val what = if (a.stream == VolumeStream.RING) "벨소리" else "소리"
            return if (percent == 0) "$what 껐어요" else "$what ${percent}퍼센트로 맞췄어요"
        }
        if (result != Result.device(a.op)) return null
        return when (a.op) {
            DeviceOp.FLASHLIGHT_ON -> "손전등 켰어요"
            DeviceOp.FLASHLIGHT_OFF -> "손전등 껐어요"
            DeviceOp.DND_ON -> "방해 금지 켰어요"
            DeviceOp.DND_OFF -> "방해 금지 껐어요"
            DeviceOp.MEDIA_PLAY -> "재생했어요"
            DeviceOp.MEDIA_PAUSE -> "멈췄어요"
            DeviceOp.MEDIA_NEXT -> "다음 곡으로 넘겼어요"
            DeviceOp.MEDIA_PREVIOUS -> "이전 곡으로 돌아갔어요"
            else -> null
        }
    }

    /** "유튜브 켜줘"처럼 앱을 여는 말뿐인지. "배민 주문 내역 열어줘"는 열고 나서 할 일이 더 있다. */
    private fun onlyOpens(text: String, vararg names: String): Boolean {
        var rest = text.lowercase()
        names.sortedByDescending { it.length }.forEach { rest = rest.replace(it.lowercase(), " ") }
        return rest.split(Regex("[\\s.,!~]+")).filter { it.isNotEmpty() }.all { OPEN_WORDS.matches(it) }
    }

    private val ASKS_BRIEF = Regex("브리핑|정리|오늘 뭐 있")
    private val ASKS_GAME = Regex("레진|기력|에너지|일퀘|변환기|상태")
    /** 상태를 보고 판단해 달라는 말. */
    private val JUDGE = Regex("까(요)?\\??$|해야|돼|되나|충분")
    private val GAUGE = Regex("(레진|기력) (\\d+)/\\d+")
    private const val MAX_LENGTH = 30
    private const val MAX_LIFE_LENGTH = 60
    private val LIFE_THINK = Regex("왜|이유|어떻게\\s?(해|하|줄)|줄이|줄일|아끼|괜찮|많은\\s?(편|거)|적은\\s?(편|거)|조언|추천|분석|비싸|비싼")
    private val LIFE_CHANGE = Regex("빼\\s?(줘|주|줄)|지워|지우|삭제|없애|고쳐|바꿔|수정|취소")
    private val LIFE_AND = Regex(",|이?랑(\\s|$)|그리고")
    private val COMMA_NUMBER = Regex("(?<=\\d),(?=\\d)")
    private val VOLUME = setOf(DeviceOp.VOLUME_UP, DeviceOp.VOLUME_DOWN, DeviceOp.VOLUME_SET, DeviceOp.VOLUME_MUTE)
    /** 이어지는 일이 있다는 표시: "맞추고", "켜서", "그리고", "6시랑", "두 개". */
    private val MORE_TO_DO = Regex("[,]|고(\\s|$)|(해|켜|꺼|열|추|여|어|아)서\\s|랑(\\s|$)|하면|한테|에게|까지|그리고|다음에|뒤에\\s?도|(?!지도)[가-힣]도\\s|둘|[두세네]\\s?개|각각|또\\s|기억")
    /** "~하고 …"로 이어지는 말. "찍고 싶어", "갖고 있는"은 한 가지 일이다. */
    private val THEN = Regex("[가-힣]고(,\\s*|\\s+)(?!싶|있|나서|나면)\\S|그리고\\s")
    private val ASKS = Regex("\\?|뭐|몇|언제|어때|얼마|어디|왜|(나|니|까|지)$")
    private val CLOCK = Regex("\\d+\\s*시(?!간)|(한|두|세|네|다섯|여섯|일곱|여덟|아홉|열|열한|열두)\\s?시(?!간)")
    private val OTHER_DAY = Regex("모레|글피|다음\\s?(주|달)|[월화수목금토일]요일|주말|\\d+\\s*일(\\s|에|$)|\\d+월")
    private val OPEN_WORDS = Regex("앱|어플|좀|을|를|이나|다시|(켜|열어|실행|틀어|띄워)(줘|줘요|주세요|봐|봐줘|해|해줘|시켜|시켜줘)?")
}
