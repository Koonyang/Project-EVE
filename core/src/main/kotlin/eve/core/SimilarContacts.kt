package eve.core

/**
 * 연락처에 없는 이름일 때 소리가 비슷한 이름을 찾는다. 음성 인식이 "최서율"을 "최소율"로 적으면 글자로는 못 찾아서다.
 * 비슷한 이름은 짐작일 뿐이라 번호 없이 이름만 알려 주고, 사용자에게 물어보게 한다([ContactGuard]).
 */
object SimilarContacts {
    private const val MAX = 3
    private const val MAX_COMMON = 5
    /** 자모 중 이만큼까지 달라도 비슷한 이름으로 본다. */
    private const val MAX_DIFF = 0.3

    fun of(query: String, names: List<String>): List<String> {
        val q = jamo(query)
        if (query.count { it.isLetterOrDigit() } < 2) return emptyList()
        return names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .map { name -> name to parts(name).minOf { editDistance(q, it).toDouble() / maxOf(q.length, it.length, 1) } }
            .filter { it.second <= MAX_DIFF }
            .sortedBy { it.second }.take(MAX).map { it.first }
            .ifEmpty { sharing(query, names) }
    }

    /** 소리로도 못 찾으면 이름에 같은 두 글자가 든 사람("민수 형" → 김민수). "팀장"처럼 여러 명에게 있는 글자는 단서가 안 된다. */
    private fun sharing(query: String, names: List<String>): List<String> {
        fun pairs(s: String) = Near.norm(s).windowed(2).filter { p -> p.all { it in '가'..'힣' } }.toSet()
        val each = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { it to pairs(it) }
        val clues = pairs(query).filter { q -> each.count { q in it.second } <= MAX_COMMON }
        return each.map { (name, p) -> name to clues.count { it in p } }.filter { it.second > 0 }
            .sortedByDescending { it.second }.take(MAX).map { it.first }
    }

    /** 못 찾았을 때 AI에 돌려줄 결과. */
    fun notFound(query: String, names: List<String>): String {
        val near = of(query, names)
        val none = "'$query'과 일치하는 연락처 없음"
        if (near.isEmpty()) return none
        return "$none. $HINT ${near.joinToString(", ") { "\"$it\"" }}. 이름을 잘못 들었을 수 있으니 아무에게도 보내거나 걸지 말고, " +
            "이 사람이 맞는지 사용자에게 먼저 물어볼 것. 맞다고 하면 그 이름으로 find_contact를 다시 부를 것"
    }

    internal const val HINT = "비슷한 이름의 연락처:"

    /** 이름 전체, 띄어 쓴 낱말, 성을 뗀 이름("최서율 팀장" → 최서율팀장·최서율·서율·팀장). */
    private fun parts(name: String): Set<String> {
        val words = name.split(' ').filter { w -> w.count { it.isLetterOrDigit() } >= 2 }
        val given = words.filter { w -> w.length == 3 && w.all { it in '가'..'힣' } }.map { it.drop(1) }
        return (words + given + name).map(::jamo).toSet()
    }

    /** 한글을 첫소리·가운뎃소리·끝소리로 푼다. 첫소리와 끝소리는 다른 글자로 두고, 띄어쓰기와 기호는 뺀다. */
    internal fun jamo(s: String): String = buildString {
        for (c in s.lowercase()) {
            if (c in '가'..'힣') {
                val i = c - '가'
                append('\u1100' + i / 588)
                append('\u1161' + i % 588 / 28)
                if (i % 28 > 0) append('\u11A7' + i % 28)
            } else if (c.isLetterOrDigit()) append(c)
        }
    }
}

/**
 * 요청 하나 동안, 비슷한 이름만 찾았으면 사용자가 대답하기 전에 그 사람에게 연락하지 못하게 막는다.
 * AI가 묻지 않고 짐작한 이름으로 다시 찾거나, 앞 대화에서 본 번호를 써 버리는 것까지 막는다.
 */
internal class ContactGuard(private val userText: String) {
    private var hint = ""
    private val found = mutableSetOf<String>()

    /** 실행하면 안 되면 AI에 돌려줄 까닭, 괜찮으면 null. */
    fun block(action: Action): String? {
        val to = when (action) {
            is Action.SendSms -> action.to
            is Action.Call -> action.to
            else -> return null
        }.filter { it.isDigit() }
        if (hint.isEmpty() || to in found || to.isNotEmpty() && to in userText.filter { it.isDigit() }) return null
        return ASK
    }

    /** 연락처를 찾은 결과를 기억하고, 짐작한 이름을 되찾은 줄은 뺀다. */
    fun check(action: Action, result: String): String {
        if (action !is Action.FindContact) return result
        if (SimilarContacts.HINT in result) {
            hint += result
            return result
        }
        val (guessed, sure) = result.lines().partition { hint.isNotEmpty() && "\"${it.substringBeforeLast(": ")}\"" in hint }
        sure.forEach { line -> line.substringAfterLast(": ", "").filter { it.isDigit() }.takeIf { it.isNotEmpty() }?.let(found::add) }
        return if (guessed.isEmpty()) result else (sure + ASK).joinToString("\n")
    }

    companion object {
        const val ASK = "오류: 비슷한 이름일 뿐 사용자가 말한 사람인지 아직 몰라. 이 사람이 맞는지 먼저 물어보고 답을 기다릴 것"
    }
}
