package eve.core.update

/** 시스템 설치 창이 "자동 차단이 막았다"고 알리는 창인지. 앱에는 "취소됨"으로만 올 수 있어 창의 글로 가려낸다. */
object InstallDialog {
    private val OWNER = Regex("packageinstaller|rampart", RegexOption.IGNORE_CASE)
    private val BLOCKER = Regex("자동\\s?차단|auto\\s?blocker", RegexOption.IGNORE_CASE)
    /** 이 버튼이 있으면 막힌 게 아니라 물어보거나 권하는 창이다. */
    private val GO = Regex("(무시하고\\s?|그래도\\s?)?(설치|업데이트)|(install|update)( anyway)?", RegexOption.IGNORE_CASE)

    fun blocked(pkg: String, texts: List<String>): Boolean =
        OWNER.containsMatchIn(pkg) && texts.any { BLOCKER.containsMatchIn(it) } && texts.none { GO.matches(it.trim()) }
}
