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
    /** 메뉴 항목은 짧다. 긴 글(광고 본문의 "수신차단" 등)은 누르지 않는다. */
    private const val MAX_MENU_LABEL = 12
    private val DANGER = listOf("해제", "unblock", "삭제", "delete", "신고", "report")
    private val REPORT = listOf("신고", "report")

    private fun UiNode.labels() = listOfNotNull(normText(text), normText(contentDesc))

    fun target(root: UiNode, step: Int): UiNode? {
        val all = root.flatten()
        return when (step) {
            0 -> all.firstOrNull { n -> n.clickable && n.labels().any { it.lowercase() in MORE } }
            1 -> all.firstOrNull { n ->
                n.labels().any { l ->
                    val s = l.lowercase()
                    s.length <= MAX_MENU_LABEL && ("차단" in s || "block" in s) && DANGER.none { it in s }
                }
            }?.let { clickTarget(root, it) }
            2 -> all.filter { n -> n.clickable && n.labels().any { it.lowercase() in CONFIRM } }.maxByOrNull { it.bounds[3] }
            else -> null
        }
    }

    /** 확인 창에 켜져 있는 "스팸 신고" 같은 체크 항목. 사용자가 동의하지 않은 신고를 막으려고 확인 전에 끈다. */
    fun reportToggle(root: UiNode): UiNode? = root.flatten().firstOrNull { n ->
        n.checked && n.labels().any { l -> val s = l.lowercase(); REPORT.any { it in s } }
    }

    /** 대화 화면인지(글 입력칸이 있음). 묶음 알림이 대화 목록을 열었으면 false. */
    fun isConversation(root: UiNode): Boolean = root.flatten().any { it.editable }

    /** 열린 메뉴에 "차단 해제"가 있으면 이미 차단된 것. */
    fun isBlocked(root: UiNode): Boolean = root.flatten().any { n ->
        n.labels().any { l ->
            val s = l.lowercase()
            s.length <= MAX_MENU_LABEL && (("차단" in s && "해제" in s) || "unblock" in s)
        }
    }
}
