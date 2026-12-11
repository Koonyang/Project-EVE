package eve.core

/** 안드로이드가 주는 SSID("\"이름\"", "<unknown ssid>")를 정리. */
fun normalizeSsid(raw: String?): String? {
    val t = raw?.trim()?.removeSurrounding("\"")?.trim()
    return if (t.isNullOrEmpty() || t == "<unknown ssid>") null else t
}

/** 이름 호출 대기 조건: 기능 켜짐 AND 화면 꺼짐 AND 집 와이파이 아님. */
/**
 * wifiConnected인데 SSID를 못 읽으면(백그라운드 위치 권한 없음 등) 집일 수 있으므로 듣지 않는다(배터리 보호).
 */
fun shouldListen(
    enabled: Boolean,
    screenOn: Boolean,
    currentSsid: String?,
    homeSsid: String?,
    wifiConnected: Boolean = false,
): Boolean {
    if (!enabled || screenOn) return false
    val home = normalizeSsid(homeSsid) ?: return true
    val current = normalizeSsid(currentSsid)
    if (current == null) return !wifiConnected
    return current != home
}
