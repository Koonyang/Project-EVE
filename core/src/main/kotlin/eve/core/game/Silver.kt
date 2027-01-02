package eve.core.game

import java.time.ZoneId

/** 실버 팰리스 게이지. [max]에서 저절로 차는 것이 멈춘다. 수치는 공략 사이트 기준. */
enum class SilverGauge(val label: String, val max: Int, minutes: Int) {
    ENERGY("기력", 240, 6), FREE("자유 일정표", 300, 24);

    val eachMs = minutes * 60_000L
}

/** 마지막으로 안 게이지 값. [at]은 epoch ms. 아이템으로는 최대치를 넘을 수 있다. */
data class SilverState(val amount: Int, val at: Long, val gauge: SilverGauge = SilverGauge.ENERGY) {
    fun amountAt(now: Long): Int = if (amount >= gauge.max) amount else minOf(gauge.max.toLong(), amount + (now - at).coerceAtLeast(0) / gauge.eachMs).toInt()
    val fullAt: Long get() = at + (gauge.max - amount).coerceAtLeast(0) * gauge.eachMs

    fun encode() = "$amount,$at"

    companion object {
        fun decode(text: String?, gauge: SilverGauge = SilverGauge.ENERGY): SilverState? = text?.split(',')?.takeIf { it.size == 2 }
            ?.let { (n, at) -> SilverState(n.toIntOrNull() ?: return null, at.toLongOrNull() ?: return null, gauge) }
    }
}

/** 화면 글자에서 게이지 찾기. */
object SilverReader {
    private val FRACTION = Regex("(?<![\\d/.,:])(\\d{1,4})\\s*/\\s*(\\d{1,4})(?![\\d/]|[.,:]\\d)")

    /** 화면에 보이는 `숫자/숫자`. 못 읽는 까닭을 볼 때 쓴다. */
    fun fractions(lines: List<String>): List<String> = lines.flatMap { l -> FRACTION.findAll(l).map { "${it.groupValues[1]}/${it.groupValues[2]}" } }

    /** 최대치로 가린다. 같은 최대치에 서로 다른 값이 여럿이면 어느 게 맞는지 몰라 버린다. */
    fun read(lines: List<String>): Map<SilverGauge, Int> {
        val seen = fractions(lines)
        return buildMap {
            for (g in SilverGauge.entries) seen.filter { it.endsWith("/${g.max}") }.map { it.substringBefore('/') }
                .distinct().singleOrNull()?.takeIf { it.length <= 3 }?.let { put(g, it.toInt()) }
        }
    }
}

/** 게임을 켜서 나갈 때까지 한 판. 둘 다 썼으면 그만 찍는다. */
class SilverSession {
    private val lows = HashMap<SilverGauge, Int>()

    /** 둘 다 낮은 것을 확인했다. 잘못 읽은 한 번에 멈추지 않게 저마다 잇따라 두 번 낮아야 한다. */
    val finished: Boolean get() = SilverGauge.entries.all { (lows[it] ?: 0) >= 2 }

    /** 읽은 값을 넣는다. 방금 처음 낮아진 것이 있어 곧바로 다시 봐야 하면 true. */
    fun saw(read: Map<SilverGauge, Int>): Boolean {
        read.forEach { (g, n) -> lows[g] = if (n <= LOW) (lows[g] ?: 0) + 1 else 0 }
        return read.keys.any { lows[it] == 1 }
    }

    private companion object { const val LOW = 20 }
}

object SilverText {
    const val NAME = "실버 팰리스"
    const val NONE = "실버 팰리스 기력과 자유 일정표를 아직 본 적이 없어요. 설정 → 실버 팰리스에서 켜고 게임을 열거나, 남은 값을 말해 주세요."

    private fun line(s: SilverState, now: Long, zone: ZoneId): String {
        val n = s.amountAt(now)
        return "${s.gauge.label} $n/${s.gauge.max} · " + if (n >= s.gauge.max) "꽉 참" else "${GameClock.say(s.fullAt, now, zone)}에 꽉 참"
    }

    /** 게이지 줄들과 언제 본 값인지. 본 때가 서로 다르면 어느 것인지 적는다. */
    private fun lines(all: List<SilverState>, now: Long, zone: ZoneId): List<String> {
        val seen = all.map { it.gauge.label to GameClock.seen(it.at, now, zone) }
        return all.map { line(it, now, zone) } +
            if (seen.distinctBy { it.second }.size == 1) listOfNotNull(seen.first().second)
            else seen.mapNotNull { (label, at) -> at?.let { "$label: $it" } }
    }

    /** [all]은 본 적 있는 게이지만, 보여 줄 차례로. */
    fun brief(all: List<SilverState>, now: Long, zone: ZoneId): GameBrief? {
        if (all.isEmpty()) return null
        val l = lines(all, now, zone)
        return GameBrief(NAME, "$NAME ${l.first()}", l.drop(1), all.maxOf { it.amountAt(now) / it.gauge.max.toFloat() })
    }

    fun status(all: List<SilverState>, now: Long, zone: ZoneId): String =
        if (all.isEmpty()) NONE else lines(all, now, zone).joinToString("\n")
}
