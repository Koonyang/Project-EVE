package eve.core.compare

import eve.core.Action
import eve.core.ChatMessage

/** 하나만 말했는데 AI가 상대를 골라 비교를 시작하지 못하게 한다. 비교 한 번에 검색 한도와 몇 분이 든다. */
internal class CompareGuard(history: List<ChatMessage>) {
    private val talk = norm(history.filter { it.role == "user" || it.role == "assistant" }.joinToString("\n") { it.content.orEmpty() })
    private var asked = false

    /** 처음 한 번만 막는다. 같은 것을 다르게 부른 이름이면 AI가 다시 불러 진행한다. */
    fun block(action: Action): String? {
        if (action !is Action.CompareReport || asked) return null
        val name = listOf(action.a to action.b, action.b to action.a).firstOrNull { (it, other) -> !said(it, other) }?.first ?: return null
        asked = true
        return "오류: '$name'은 사용자가 말한 대상이 아님. 사용자가 말한 것을 다르게 부른 이름일 때만 그대로 다시 부르고, " +
            "네가 고른 것이면 부르지 말고 무엇과 비교할지 사용자에게 물어봐"
    }

    /** 상대와 겹치지 않는 낱말이 하나라도 대화에 나왔는지. */
    private fun said(name: String, other: String): Boolean {
        val own = name.split(Regex("\\s+")).map(::norm).filter { it.length >= 2 && it !in norm(other) }
        return own.isEmpty() || own.any { it in talk }
    }

    private fun norm(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
}
