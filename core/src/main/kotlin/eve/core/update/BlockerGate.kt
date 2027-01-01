package eve.core.update

/**
 * 삼성 '보안 위험 자동 차단'을 끄러 보냈다가 돌아오면 설치를 이어간다.
 * 꺼도 30분 뒤 저절로 켜지고, 켜져 있으면 아무 알림 없이 설치만 막힌다. 그래서 켜졌는지 따지지 않고 늘 먼저 보낸다.
 */
class BlockerGate {
    private var sentAt: Long? = null

    /** 자동 차단 화면으로 보냄. */
    fun onSent(now: Long) { sentAt = now }

    /** 앱으로 돌아옴. true면 설치를 이어간다. 한참 뒤에 돌아왔으면 갑자기 설치 창을 띄우지 않는다. */
    fun onReturn(now: Long): Boolean {
        val at = sentAt ?: return false
        sentAt = null
        return now - at <= LIMIT_MS
    }

    private companion object {
        const val LIMIT_MS = 10L * 60 * 1000
    }
}
