package eve.core.game

import java.time.ZoneId

/** 마지막으로 안 실버 팰리스 기력. [at]은 epoch ms. 6분에 1씩 차고 [MAX]에서 멈춘다(아이템으로는 넘을 수 있다). */
data class SilverState(val energy: Int, val at: Long) {
    fun energyAt(now: Long): Int = if (energy >= MAX) energy else minOf(MAX.toLong(), energy + (now - at).coerceAtLeast(0) / EACH_MS).toInt()
    val fullAt: Long get() = at + (MAX - energy).coerceAtLeast(0) * EACH_MS

    fun encode() = "$energy,$at"

    companion object {
        const val MAX = 240
        private const val EACH_MS = 6 * 60_000L
        fun decode(text: String?): SilverState? = text?.split(',')?.takeIf { it.size == 2 }
            ?.let { (e, at) -> SilverState(e.toIntOrNull() ?: return null, at.toLongOrNull() ?: return null) }
    }
}

/** 화면 글자에서 기력 찾기. */
object SilverReader {
    private val FRACTION = Regex("(?<![\\d/.,:])(\\d{1,4})\\s*/\\s*(\\d{1,4})(?![\\d/]|[.,:]\\d)")

    /** 화면에 보이는 `숫자/숫자`. 못 읽는 까닭을 볼 때 쓴다. */
    fun fractions(lines: List<String>): List<String> = lines.flatMap { l -> FRACTION.findAll(l).map { "${it.groupValues[1]}/${it.groupValues[2]}" } }

    /** 최대치가 240인 것이 하나뿐일 때만 믿는다. 서로 다른 것이 여럿이면 어느 게 기력인지 몰라 버린다. */
    fun energy(lines: List<String>): Int? = fractions(lines).filter { it.endsWith("/${SilverState.MAX}") }
        .map { it.substringBefore('/') }.distinct().singleOrNull()?.takeIf { it.length <= 3 }?.toInt()
}

/** 게임을 켜서 나갈 때까지 한 판. 다 썼으면 그만 찍는다. */
class SilverSession {
    private var lows = 0

    /** 잘못 읽은 한 번에 멈추지 않게 잇따라 두 번 낮아야 끝낸다. */
    val finished: Boolean get() = lows >= 2

    /** 읽은 값을 넣는다. 방금 처음 낮아져 곧바로 다시 봐야 하면 true. */
    fun saw(energy: Int?): Boolean {
        if (energy == null) return false
        lows = if (energy < ONCE) lows + 1 else 0
        return lows == 1
    }

    /** 한 번에 쓰는 기력. 이보다 적으면 더 쓸 수 없어 볼 것이 없다. */
    private companion object { const val ONCE = 60 }
}

object SilverText {
    const val NAME = "실버 팰리스"
    const val NONE = "실버 팰리스 기력을 아직 본 적이 없어요. 설정 → 실버 팰리스에서 켜고 게임을 열거나, 남은 기력을 말해 주세요."

    private fun line(s: SilverState, now: Long, zone: ZoneId): String {
        val n = s.energyAt(now)
        return "기력 $n/${SilverState.MAX} · " + if (n >= SilverState.MAX) "꽉 참" else "${GameClock.say(s.fullAt, now, zone)}에 꽉 참"
    }

    fun brief(s: SilverState?, now: Long, zone: ZoneId): GameBrief? = s?.let {
        GameBrief(NAME, "$NAME " + line(s, now, zone), listOfNotNull(GameClock.seen(s.at, now, zone)), s.energyAt(now) / SilverState.MAX.toFloat())
    }

    fun status(s: SilverState?, now: Long, zone: ZoneId): String =
        if (s == null) NONE else listOfNotNull(line(s, now, zone), GameClock.seen(s.at, now, zone)).joinToString("\n")
}
