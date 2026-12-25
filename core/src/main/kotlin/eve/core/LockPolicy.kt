package eve.core

import eve.core.tools.LockRule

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

/** 설계 문서의 잠금 상태 규칙 표. 도구마다의 규칙은 도구 정의에 있다. */
fun decide(action: Action, ctx: SecurityContext, isFavorite: Boolean): Decision {
    val rule = ToolCatalog.of(action).lock
    if (!ctx.locked) return if (rule == LockRule.CONTACT) Decision.CONFIRM else Decision.ALLOW
    val owner = ctx.voiceVerified
    val trusted = owner && ctx.rulesEnabled
    return when (rule) {
        LockRule.ANYONE -> Decision.ALLOW
        LockRule.UNLOCK -> Decision.REQUIRE_UNLOCK
        LockRule.OWNER_VOICE -> if (owner) Decision.ALLOW else Decision.REQUIRE_UNLOCK
        LockRule.LOOKUP -> if (trusted) Decision.ALLOW else Decision.REQUIRE_UNLOCK
        LockRule.APP -> if (trusted && ctx.styleOk) Decision.CONFIRM else Decision.REQUIRE_UNLOCK
        LockRule.CONTACT -> when {
            !trusted -> Decision.REQUIRE_UNLOCK
            ctx.styleOk -> if (isFavorite) Decision.ALLOW else Decision.CONFIRM
            else -> if (isFavorite) Decision.CONFIRM else Decision.REQUIRE_UNLOCK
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
