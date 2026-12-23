package eve.core

/** 이번 호출의 보안 상태. 잠금 아님이 기본. */
data class SecurityContext(
    val locked: Boolean = false,
    val voiceVerified: Boolean = false,
    val styleOk: Boolean = false,
    val rulesEnabled: Boolean = true,
)

enum class Decision { ALLOW, CONFIRM, REQUIRE_UNLOCK }

fun interface Unlocker {
    suspend fun unlock(): Boolean
}

/** 설계 문서의 잠금 상태 규칙 표. */
fun decide(action: Action, ctx: SecurityContext, isFavorite: Boolean): Decision {
    val harmless = action is Action.SetAlarm || action is Action.SetTimer || action is Action.Calculate || action is Action.DeviceControl ||
        action is Action.WebSearch || action is Action.ReadPage
    val contactAction = action is Action.SendSms || action is Action.Call

    if (!ctx.locked) return if (contactAction) Decision.CONFIRM else Decision.ALLOW
    // 화면 읽기와 통역 화면은 잠금 상태에서는 늘 잠금 해제가 필요하다.
    if (action is Action.LookAtScreen || action is Action.Interpret) return Decision.REQUIRE_UNLOCK
    // 기억·캘린더는 본인 목소리일 때만 바꾼다(남이 잠금화면에서 엉뚱한 걸 심지 못하게).
    if (action is Action.Remember || action is Action.Forget || action is Action.RecallMemory ||
        action is Action.CalendarList || action is Action.CalendarAdd || action is Action.CalendarUpdate || action is Action.CalendarDelete
    ) return if (ctx.voiceVerified) Decision.ALLOW else Decision.REQUIRE_UNLOCK
    if (harmless) return Decision.ALLOW
    if (!ctx.rulesEnabled || !ctx.voiceVerified) return Decision.REQUIRE_UNLOCK
    if (action is Action.FindContact) return Decision.ALLOW

    return if (ctx.styleOk) {
        when {
            contactAction && isFavorite -> Decision.ALLOW
            else -> Decision.CONFIRM
        }
    } else {
        when {
            contactAction && isFavorite -> Decision.CONFIRM
            else -> Decision.REQUIRE_UNLOCK
        }
    }
}

const val CANCELLED = "사용자가 취소함"
const val NEED_UNLOCK = "잠금 해제가 필요해요. 사용자가 잠금을 풀지 않아 실행하지 않음"

/**
 * 저장된 보안 상태에 실제 잠금 여부를 덮어쓴다.
 * 핸즈프리 대화 밖에서 잠겨 있으면 목소리 인증은 무효(예: 잠금화면에서 버튼 길게 눌러 부른 경우).
 */
fun effectiveSecurity(stored: SecurityContext, keyguardLocked: Boolean, handsFreeActive: Boolean): SecurityContext = when {
    !keyguardLocked -> stored.copy(locked = false)
    handsFreeActive -> stored.copy(locked = true)
    else -> SecurityContext(locked = true, voiceVerified = false, styleOk = false, rulesEnabled = stored.rulesEnabled)
}

/** 실행 전 정책 적용. 통과하면 null, 막히면 AI에 돌려줄 문자열. 잠금 해제 후엔 다시 판정한다. */
class ActionGuard(
    private val security: () -> SecurityContext,
    private val confirm: suspend (title: String, detail: String) -> Boolean,
    private val unlocker: () -> Unlocker?,
) {
    suspend fun check(action: Action, isFavorite: Boolean, describe: suspend () -> Pair<String, String>): String? {
        var unlockedOnce = false
        while (true) {
            when (decide(action, security(), isFavorite)) {
                Decision.ALLOW -> return null
                Decision.CONFIRM -> {
                    val (title, detail) = describe()
                    return if (confirm(title, detail)) null else CANCELLED
                }
                Decision.REQUIRE_UNLOCK -> {
                    if (unlockedOnce || unlocker()?.unlock() != true) return NEED_UNLOCK
                    unlockedOnce = true
                }
            }
        }
    }
}
