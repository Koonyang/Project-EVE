package eve.core.perk

import java.time.LocalDate
import java.time.LocalDateTime

/** 만료 알림: 끝나기 3일 전과 당일 오전 10시. 폰이 꺼져 있었으면 늦게라도 한 번. */
object PerkAlerts {
    const val SOON_DAYS = 3L
    private const val HOUR = 10

    /** 다음에 알릴 시각과 그때의 단계. 더 알릴 게 없으면 null. */
    private fun next(p: Perk, today: LocalDate): Pair<LocalDateTime, Int>? {
        val day = p.lastDay ?: return null
        return when {
            day < today || p.told >= 2 -> null
            p.told == 0 && today < day -> day.minusDays(SOON_DAYS).atTime(HOUR, 0) to 1
            else -> day.atTime(HOUR, 0) to 2
        }
    }

    fun due(book: PerkBook, now: LocalDateTime): List<Perk> =
        book.perks.filter { p -> next(p, now.toLocalDate())?.let { it.first <= now } == true }.sortedBy { it.until }

    /** [due]로 알린 것을 표시한다. */
    fun mark(book: PerkBook, now: LocalDateTime): PerkBook =
        PerkBook(book.perks.map { p -> next(p, now.toLocalDate())?.takeIf { it.first <= now }?.let { p.copy(told = it.second) } ?: p })

    /** 브리핑에서 이미 본 것([ids])은 오늘 10시에 다시 알리지 않는다. */
    fun markShown(book: PerkBook, ids: Set<String>, now: LocalDateTime): PerkBook {
        val marked = mark(book, maxOf(now, now.toLocalDate().atTime(HOUR, 0))).perks.associateBy { it.id }
        return PerkBook(book.perks.map { if (it.id in ids) marked.getValue(it.id) else it })
    }

    /** 다음에 깨어날 시각. */
    fun wakeAt(book: PerkBook, now: LocalDateTime): LocalDateTime? =
        book.perks.mapNotNull { next(it, now.toLocalDate())?.first }.minOrNull()?.let { maxOf(it, now) }
}
