package eve.core.update

/**
 * 삼성 '보안 위험 자동 차단'을 끄러 보냈다가 돌아오면 설치를 이어갈지 정한다.
 * 켜짐 여부(on)는 공개된 값이 아니라서 못 읽으면 null. 그때는 일단 설치해 보고, 막히면 한 번만 보낸다.
 */
class BlockerGate {
    private var sentAt: Long? = null
    private var retried = false

    /** 설치를 누름. true면 설치하지 말고 자동 차단 화면부터 연다. */
    fun onInstall(on: Boolean?, now: Long): Boolean {
        retried = false
        sentAt = now.takeIf { on == true }
        return on == true
    }

    /** 시스템이 설치를 막음. true면 자동 차단 화면을 연다. 끄고 온 뒤에도 막혔으면 다른 원인이라 되풀이하지 않는다. */
    fun onBlocked(on: Boolean?, now: Long): Boolean {
        if (on == false || retried) return false
        sentAt = now
        return true
    }

    /** 앱으로 돌아옴. true면 설치를 이어간다. 한참 뒤에 돌아왔으면 갑자기 설치 창을 띄우지 않는다. */
    fun onReturn(on: Boolean?, now: Long): Boolean {
        val at = sentAt ?: return false
        sentAt = null
        if (on == true || now - at > LIMIT_MS) return false
        retried = true
        return true
    }

    private companion object {
        const val LIMIT_MS = 10L * 60 * 1000
    }
}
