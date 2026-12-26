package eve.core.aware

import eve.core.call.CallFollowUps
import eve.core.call.Redactor
import eve.core.routine.UiNode
import eve.core.routine.flatten
import eve.core.routine.normText

/** 메신저 대화창에서 읽은 것. [list]는 메시지 목록, [names]는 가릴 이름(방 제목·보낸 사람), [party]는 상대가 한 명일 때 그 이름. */
class Chat(val list: UiNode, val title: String, val names: List<String>, val party: String, val lines: List<ChatLine>)

data class ChatLine(val who: Who, val text: String) {
    enum class Who { ME, OTHER, DATE }
}

/** 대화창 화면을 나/상대로 나눠 읽는다. 앱마다 다른 이름(id) 대신 말풍선 위치로 나눈다. */
object ChatScreen {
    private const val MAX_NAME = 20
    private val CLOCK = Regex("""(오전|오후|AM|PM)?\s*\d{1,2}:\d{2}\s*(AM|PM)?""", RegexOption.IGNORE_CASE)
    private val DATE_LINE = Regex("""(\d{4}년\s*)?\d{1,2}월\s*\d{1,2}일(\s*\(?[월화수목금토일](요일)?\)?)?""")
    private val COUNT = Regex("""\d{1,3}\+?""")
    private val NAME_ID = Regex("nick|name|sender", RegexOption.IGNORE_CASE)

    /** 날짜를 가리키는 말. 이게 없으면 정해진 약속도 없으니 AI를 부르지 않는다. */
    private val DAY = Regex(
        """\d{1,2}\s*월\s*\d{1,2}\s*일|(?<!\d)\d{1,2}\s*/\s*\d{1,2}(?![\d/])|(?<!\d)\d{1,2}일(?!\s*(동안|간|째|치))|""" +
            """오늘|내일|낼|모레|글피|[월화수목금토일](요일|욜)|주말|(이번|다음|담|다다음)\s*주""")

    /** 대화창이 아니면 null. [width]는 화면 너비. */
    fun read(root: UiNode, width: Int): Chat? {
        val all = root.flatten()
        if (width <= 0 || all.none { it.editable }) return null
        val list = all.filter { it.scrollable || it.className.orEmpty().let { c -> "RecyclerView" in c || "ListView" in c } }
            .maxByOrNull { (it.bounds[2] - it.bounds[0]).toLong() * (it.bounds[3] - it.bounds[1]) } ?: return null
        val header = all.filter { it.bounds[3] <= list.bounds[1] }.mapNotNull { normText(it.text) }
            .filter { it.length <= 30 && !COUNT.matches(it) }
        val senders = mutableListOf<String>()
        val lines = mutableListOf<ChatLine>()
        val texts = list.flatten().filter { !it.editable && normText(it.text)?.let(CLOCK::matches) == false }.sortedBy { it.bounds[1] }
        // 말풍선 옆에 붙은 안 읽은 사람 수는 뺀다. 숫자만 보낸 메시지("7")는 옆에 다른 글이 없으니 남는다.
        val nodes = texts.filterNot { n ->
            COUNT.matches(normText(n.text)!!) && texts.any { o ->
                !COUNT.matches(normText(o.text)!!) && o.bounds[1] < n.bounds[3] && n.bounds[1] < o.bounds[3]
            }
        }
        nodes.forEachIndexed { i, n ->
            val text = normText(n.text)!!
            when {
                DATE_LINE.matches(text) && centered(n, width) -> lines += ChatLine(ChatLine.Who.DATE, text)
                isMine(n, width) -> lines += ChatLine(ChatLine.Who.ME, text)
                isName(n, nodes.getOrNull(i + 1), width) -> senders += text
                else -> lines += ChatLine(ChatLine.Who.OTHER, text)
            }
        }
        return Chat(list, header.joinToString(" "), (header + senders).distinct(),
            senders.distinct().singleOrNull() ?: CallFollowUps.PARTY, lines)
    }

    private fun centered(n: UiNode, w: Int) = kotlin.math.abs(n.bounds[0] - (w - n.bounds[2])) < w / 20

    private fun isMine(n: UiNode, w: Int): Boolean {
        val left = n.bounds[0]
        val right = w - n.bounds[2]
        return right * 2 < left || right < left && left > w / 5
    }

    /** 보낸 사람 이름은 말풍선 밖이라, 바로 아래 메시지 글자보다 살짝 왼쪽에서 시작한다. */
    private fun isName(n: UiNode, next: UiNode?, w: Int): Boolean {
        if (normText(n.text)!!.length > MAX_NAME) return false
        if (n.viewId?.substringAfterLast('/')?.let(NAME_ID::containsMatchIn) == true) return true
        return next != null && !isMine(next, w) && (next.bounds[0] - n.bounds[0]) * 100 in w..6 * w
    }

    /** AI에 물어볼 만한지: 서로 주고받았고 날짜 말이 있다. 날짜 구분선은 세지 않는다. */
    fun worthAsking(chat: Chat): Boolean {
        val said = chat.lines.filter { it.who != ChatLine.Who.DATE }
        return said.any { it.who == ChatLine.Who.ME } && said.any { it.who == ChatLine.Who.OTHER } &&
            said.any { DAY.containsMatchIn(it.text) }
    }

    fun isSecret(chat: Chat): Boolean = chat.title.replace(" ", "").contains("비밀채팅")

    /** AI에 보낼 글. 이름과 민감정보를 가리고, 길면 최근 것을 남긴다. */
    fun transcript(chat: Chat): String = chat.lines.joinToString("\n") { l ->
        when (l.who) {
            ChatLine.Who.DATE -> "[${l.text}]"
            ChatLine.Who.ME -> "나: ${hide(l.text, chat.names)}"
            ChatLine.Who.OTHER -> "${CallFollowUps.PARTY}: ${hide(l.text, chat.names)}"
        }
    }.takeLast(AwareAi.MAX_BODY)

    private fun hide(text: String, names: List<String>) = NoticeText.scrub(Redactor.redact(text), names)
}
