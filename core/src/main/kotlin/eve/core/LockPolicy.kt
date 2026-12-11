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
    val harmless = action is Action.SetAlarm || action is Action.SetTimer
    val contactAction = action is Action.SendSms || action is Action.Call

    if (!ctx.locked) return if (contactAction) Decision.CONFIRM else Decision.ALLOW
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
