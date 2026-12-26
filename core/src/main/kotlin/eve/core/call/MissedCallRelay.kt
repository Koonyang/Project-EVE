package eve.core.call

import kotlinx.serialization.Serializable

@Serializable
data class RelayContact(val name: String, val number: String)

/** 부재중 비상 안내 설정. [since] 이전 통화는 보지 않는다(켜기 전 부재중으로 문자가 나가지 않게). */
@Serializable
data class RelayConfig(
    val enabled: Boolean = false,
    val since: Long = 0,
    val watched: List<RelayContact> = emptyList(),
    val emergency: List<RelayContact> = emptyList(),
    val tellEmergency: Boolean = true,
    /** 번호(정리된 형태) → 마지막으로 안내한 시각. */
    val lastSent: Map<String, Long> = emptyMap(),
    val siren: Boolean = false,
    /** 번호 → 마지막으로 사이렌을 울린 시각. 문자가 실패해 [lastSent]가 풀려도 또 울리지 않게 따로 둔다. */
    val lastSiren: Map<String, Long> = emptyMap(),
)

enum class CallKind { MISSED, HANDLED, OTHER }
data class CallEntry(val number: String, val at: Long, val kind: CallKind)

data class RelaySms(val to: RelayContact, val body: String)
data class RelayPlan(val caller: RelayContact, val messages: List<RelaySms>, val siren: Boolean = false)

/** 지켜보는 사람의 부재중이 쌓이면 누구에게 무슨 문자를 보낼지 정한다. AI 없이 규칙으로만. */
object MissedCallRelay {
    const val MISSES = 5
    const val WINDOW_MIN = 30
    const val WINDOW_MS = WINDOW_MIN * 60_000L
    const val COOLDOWN_MS = 60 * 60_000L

    /** 숫자만 남기고 +82를 0으로 바꾼다. 저장 형식이 달라도 같은 번호로 보게. */
    fun normalize(number: String): String {
        val digits = number.filter { it in '0'..'9' }
        val local = when {
            number.trim().startsWith("+82") -> digits.drop(2)
            digits.startsWith("0082") -> digits.drop(4)
            else -> return digits
        }
        return "0" + local.removePrefix("0")
    }

    /** 집 전화(지역번호)는 문자를 못 받는다. */
    fun isLandline(number: String): Boolean = LANDLINE.containsMatchIn(normalize(number))
    private val LANDLINE = Regex("""^0(2|[3-6]\d)""")

    fun plans(config: RelayConfig, calls: List<CallEntry>, now: Long): List<RelayPlan> {
        if (!config.enabled) return emptyList()
        return config.watched.distinctBy { normalize(it.number) }.mapNotNull { caller ->
            val key = normalize(caller.number)
            if (key.isEmpty()) return@mapNotNull null
            if (recent(config.lastSent[key], now)) return@mapNotNull null
            val misses = calls
                .filter { normalize(it.number) == key && it.at >= config.since && now - it.at in 0..WINDOW_MS }
                .sortedByDescending { it.at }
                .takeWhile { it.kind != CallKind.HANDLED }
                .count { it.kind == CallKind.MISSED }
            if (misses < MISSES) return@mapNotNull null
            messages(caller, config).takeIf { it.isNotEmpty() }?.let {
                RelayPlan(caller, it, siren = config.siren && !recent(config.lastSiren[key], now))
            }
        }
    }

    /** 보낼 것을 고른 시각을 남긴 설정. */
    fun claimed(config: RelayConfig, plans: List<RelayPlan>, now: Long): RelayConfig {
        fun Map<String, Long>.mark(p: List<RelayPlan>) =
            filterValues { recent(it, now) } + p.associate { normalize(it.caller.number) to now }
        return config.copy(lastSent = config.lastSent.mark(plans), lastSiren = config.lastSiren.mark(plans.filter { it.siren }))
    }

    private fun recent(at: Long?, now: Long) = at != null && now - at in 0 until COOLDOWN_MS

    fun messages(caller: RelayContact, config: RelayConfig): List<RelaySms> {
        val helpers = config.emergency.distinctBy { normalize(it.number) }
            .filter { normalize(it.number) != normalize(caller.number) }
        if (helpers.isEmpty()) return emptyList()
        return buildList {
            if (!isLandline(caller.number)) add(RelaySms(caller,
                "[빌레 자동 문자] 지금 전화를 못 받고 있어요. 급하면 여기로 전화해 주세요.\n" +
                    helpers.joinToString("\n") { "${it.name} ${it.number}" }))
            if (config.tellEmergency) helpers.filterNot { isLandline(it.number) }.forEach {
                add(RelaySms(it, "[빌레 자동 문자] ${caller.name}(${caller.number}) 님이 저한테 여러 번 전화하셨는데 " +
                    "제가 못 받고 있어요. 대신 연락해 봐 주세요."))
            }
        }
    }
}
