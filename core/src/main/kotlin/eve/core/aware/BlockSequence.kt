package eve.core.aware

import eve.core.routine.UiNode
import eve.core.routine.clickTarget
import eve.core.routine.flatten
import eve.core.routine.normText

/** 문자 앱 대화 화면에서 번호 차단까지 누를 순서. AI 없이 기기 안에서만 쓴다. */
object BlockSequence {
    val SUPPORTED: Set<String> = ScreenGuard.MESSAGING - "com.kakao.talk"
    const val STEPS = 3

    private val MORE = setOf("옵션 더보기", "더보기", "more options", "옵션", "기타 옵션")
    private val CONFIRM = setOf("차단", "확인", "block", "ok")

    private fun UiNode.labels() = listOfNotNull(normText(text), normText(contentDesc))

    fun target(root: UiNode, step: Int): UiNode? {
        val all = root.flatten()
        return when (step) {
            0 -> all.firstOrNull { n -> n.clickable && n.labels().any { it.lowercase() in MORE } }
            1 -> all.firstOrNull { n ->
                n.labels().any { l ->
                    val s = l.lowercase()
                    ("차단" in s || "block" in s) && "해제" !in s && "unblock" !in s
                }
            }?.let { clickTarget(root, it) }
            2 -> all.filter { n -> n.clickable && n.labels().any { it.lowercase() in CONFIRM } }.maxByOrNull { it.bounds[3] }
            else -> null
        }
    }
}
