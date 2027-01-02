package eve.core

/** 이름 호출 대기 상태 알림에 보일 문구. 위에서부터 먼저 맞는 조건이 이긴다. */
data class WakeStatusInput(
    val ready: Boolean,
    val paused: Boolean,
    val micError: Boolean,
    val listening: Boolean,
    val appInFront: Boolean,
    val assistantName: String,
    val reasons: Set<ListenReason>,
    val awayRule: Boolean,
    val homeSsid: String?,
    val ssid: String?,
    val wifiConnected: Boolean,
    val screenOn: Boolean,
    /** 배터리 절전이라 자는 중. */
    val asleep: Boolean = false,
)

fun wakeStatusText(i: WakeStatusInput): String = when {
    !i.ready -> "목소리 등록이 필요해요"
    i.paused -> "대화 중"
    i.asleep -> "절전 중이라 자는 중"
    i.micError && i.listening -> "마이크를 쓸 수 없어 잠시 후 다시 시도"
    i.listening -> "\"${i.assistantName}\" 듣는 중 · ${i.reasons.joinToString { it.label }}"
    i.appInFront -> "앱 사용 중이라 쉬는 중"
    // SSID를 못 읽어도(위치 권한·정책) 와이파이에 붙어 있으면 집으로 본다.
    i.awayRule && i.homeSsid != null && (i.ssid == i.homeSsid || (i.ssid == null && i.wifiConnected)) -> "집이라 쉬는 중"
    i.screenOn -> "화면이 켜져 있어 쉬는 중"
    else -> "대기 중"
}

/** 인식 결과 앞에 붙은 호출어("빌레야, …")는 뗀다. */
fun stripWakeName(text: String, name: String): String =
    text.trim().replace(Regex("^" + Regex.escape(name) + "(야|아|님|씨)?[\\s,.!?~]*"), "").trim()
