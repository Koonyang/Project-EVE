package eve.core

/**
 * 말한 것과 글자가 맞는 것이 없을 때, "없음"으로 끝내지 않고 가진 것을 보여 줘 AI가 뜻으로 고르게 한다.
 * 줄임말이나 다른 이름을 하나하나 규칙으로 적지 않으려는 것이다.
 */
object Near {
    private const val ASK = "뜻이 같은 것이 있으면 지우거나 고치기 전에 그것이 맞는지 사용자에게 먼저 물어보고, 없으면 없다고 말해"
    private const val MAX = 15

    /** 지우거나 고칠 것을 못 찾았을 때. [GuessGuard]가 이 글을 보고 묻기 전에 실행하는 것을 막는다. */
    fun askFirst(none: String, items: List<String>): String = if (items.isEmpty()) none else "$none. ${list(items)}. $ASK"

    /** 보여 주거나 여는 것처럼 틀려도 괜찮은 일일 때. AI가 골라 바로 다시 부른다. */
    fun pick(none: String, items: List<String>): String =
        if (items.isEmpty()) none else "$none. ${list(items)}. 이 중 사용자가 말한 것과 뜻이 같은 것이 있으면 그 이름으로 바로 다시 불러. 여럿이면 물어봐"

    private fun list(items: List<String>) = "가진 것: ${items.take(MAX).joinToString(" / ")}" + if (items.size > MAX) " 등 ${items.size}개" else ""

    internal fun asks(result: String) = ASK in result

    internal fun norm(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
}

/** 요청 하나 동안, 짐작으로 고른 것을 사용자에게 묻지 않고 지우거나 고치지 못하게 막는다. */
internal class GuessGuard(userText: String) {
    private val said = Near.norm(userText)
    private val guessing = mutableSetOf<Class<out Action>>()

    /** 실행하면 안 되면 AI에 돌려줄 까닭, 괜찮으면 null. 사용자가 그 이름을 직접 말했으면 짐작이 아니다. */
    fun block(action: Action): String? {
        val target = target(action)?.let(Near::norm) ?: return null
        return if (action.javaClass !in guessing || target.length >= 2 && target in said) null else ASK
    }

    fun check(action: Action, result: String) {
        if (target(action) != null && Near.asks(result)) guessing += action.javaClass
    }

    private fun target(a: Action): String? = when (a) {
        is Action.RemovePerk -> a.target
        is Action.SavePerk -> a.target
        is Action.EditLog -> a.target
        is Action.DepartureCancel -> a.to
        is Action.TicketWatchStop -> a.target
        is Action.Forget -> a.fact
        is Action.ScheduleRoutine -> a.name
        else -> null
    }

    companion object {
        const val ASK = "오류: 뜻이 비슷할 뿐 사용자가 말한 것인지 아직 몰라. 이것이 맞는지 먼저 물어보고 답을 기다릴 것"
    }
}
