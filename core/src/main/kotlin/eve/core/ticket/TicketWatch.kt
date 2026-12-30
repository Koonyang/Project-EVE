package eve.core.ticket

import eve.core.Action
import eve.core.Near
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** 감시 하나. 시각은 HH:mm, 날짜는 YYYY-MM-DD. */
@Serializable
data class TicketWatch(
    val id: String,
    val from: String,
    val to: String,
    val date: String,
    val start: String,
    val end: String,
    val seats: Int = 1,
    val nextAt: Long = 0,
    val fails: Int = 0,
    /** 빈자리를 알려 준 뒤 멈춰 있는지. [계속 보기]를 누르면 다시 본다. */
    val paused: Boolean = false,
    /** 이미 알려 준 편. 자리가 다시 찼다가 나면 또 알린다. */
    val told: List<String> = emptyList(),
) {
    /** 이 시각이 지나면 볼 것이 없다. */
    fun endsAt(zone: ZoneId): Long = LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(end)).atZone(zone).toInstant().toEpochMilli() + 59_999
}

@Serializable
data class TicketBook(val watches: List<TicketWatch> = emptyList()) {
    fun put(w: TicketWatch) = TicketBook(watches.filter { it.id != w.id } + w)
    fun remove(ids: Set<String>) = TicketBook(watches.filter { it.id !in ids })
    fun find(id: String) = watches.find { it.id == id }
    /** 다음에 깨울 시각. */
    fun nextAt(): Long? = watches.filter { !it.paused }.minOfOrNull { it.nextAt }
    fun due(now: Long): TicketWatch? = watches.filter { !it.paused && it.nextAt <= now }.minByOrNull { it.nextAt }
    fun prune(now: Long, zone: ZoneId) = TicketBook(watches.filter { it.endsAt(zone) >= now })
}

/** 폰에 띄울 것. */
sealed interface TicketAlert {
    val watch: TicketWatch
    /** 소리와 진동으로 알린다. */
    data class Found(override val watch: TicketWatch, val rows: List<BusRow>) : TicketAlert
    data class Trouble(override val watch: TicketWatch, val text: String) : TicketAlert
}

/** 등록할 때 한 번 확인한 결과. watch가 있으면 감시를 시작한다. */
data class TicketStart(val watch: TicketWatch?, val reply: String)

object TicketDesk {
    const val EVERY_MS = 5 * 60_000L
    const val SLOW_MS = 30 * 60_000L
    const val MAX_FAILS = 3
    const val MAX_WATCHES = 5
    /** 버스타고가 고를 수 있게 보여 주는 날. */
    const val DAYS_AHEAD = 13L

    /** 등록할 수 없으면 그 까닭. */
    fun refuse(a: Action.TicketWatchStart, book: TicketBook, now: LocalDateTime): String? {
        val date = LocalDate.parse(a.date)
        return when {
            a.start > a.end -> "시간대가 거꾸로야. 시작이 끝보다 앞서야 해"
            LocalDateTime.of(date, LocalTime.parse(a.end)) < now -> "이미 지난 시간대야"
            date > now.toLocalDate().plusDays(DAYS_AHEAD) -> "버스타고는 오늘부터 ${DAYS_AHEAD}일 뒤까지만 볼 수 있어. 등록하지 않았어"
            same(a, book) == null && book.watches.size >= MAX_WATCHES -> "표 감시는 ${MAX_WATCHES}개까지야. 하나를 끄고 다시 말해 줘"
            else -> null
        }
    }

    private fun same(a: Action.TicketWatchStart, book: TicketBook) =
        book.watches.find { it.date == a.date && it.start == a.start && it.end == a.end && Near.norm(it.from) == Near.norm(a.from) && Near.norm(it.to) == Near.norm(a.to) }

    fun draft(a: Action.TicketWatchStart, book: TicketBook, newId: String) =
        TicketWatch(same(a, book)?.id ?: newId, a.from, a.to, a.date, a.start, a.end, a.seats)

    fun inWindow(w: TicketWatch, rows: List<BusRow>, now: LocalDateTime): List<BusRow> =
        rows.filter { it.time in w.start..w.end && LocalDateTime.of(LocalDate.parse(w.date), LocalTime.parse(it.time)) > now }

    fun start(w: TicketWatch, check: BusCheck, now: Long, zone: ZoneId): TicketStart {
        val every = "${EVERY_MS / 60_000}분마다"
        return when (check) {
            is BusCheck.Seen -> {
                val named = w.copy(from = check.from.ifBlank { w.from }, to = check.to.ifBlank { w.to }, nextAt = now + EVERY_MS)
                val rows = inWindow(named, check.rows, local(now, zone))
                val open = rows.filter { (it.seats ?: 0) >= w.seats }
                when {
                    open.isNotEmpty() -> TicketStart(null, "지금 이미 자리가 있어서 감시는 시작하지 않았어. ${named.from}→${named.to} ${rowsText(open)}")
                    rows.isEmpty() -> TicketStart(named, "감시 시작함: ${line(named)}. 그 시간대 버스가 지금 시간표에 안 보여. 매진돼 빠진 것일 수도 있어서 $every 볼게" +
                        check.rows.takeIf { it.isNotEmpty() }?.let { ". 이날 보이는 버스: ${it.joinToString(", ") { r -> r.time }}" }.orEmpty())
                    rows.any { it.seats == null } -> TicketStart(named, "감시 시작함: ${line(named)}. $every 확인. 자리 수를 못 읽은 편이 있어: ${rowsText(rows)}")
                    else -> TicketStart(named, "감시 시작함: ${line(named)}. 지금은 자리 없음(${rowsText(rows)}). $every 확인하고 자리가 나면 알람을 울려")
                }
            }
            is BusCheck.WhichTerminal -> TicketStart(null, whichTerminal(check))
            BusCheck.Blocked -> TicketStart(null, "버스타고가 접속을 막아서 감시를 시작하지 못했어")
            is BusCheck.Failed -> TicketStart(w.copy(nextAt = now + EVERY_MS, fails = 1),
                "감시는 등록했지만 방금 확인은 실패함(${check.why}). $every 다시 해 보고, 계속 안 되면 알릴게: ${line(w)}")
        }
    }

    /** 뒤에서 확인한 뒤의 감시(끝났으면 null)와 띄울 알림. */
    fun after(w: TicketWatch, check: BusCheck, now: Long, zone: ZoneId): Pair<TicketWatch?, TicketAlert?> = when (check) {
        is BusCheck.Seen -> {
            val open = inWindow(w, check.rows, local(now, zone)).filter { (it.seats ?: 0) >= w.seats }
            val fresh = open.filter { it.time !in w.told }
            val next = w.copy(nextAt = now + EVERY_MS, fails = 0, told = open.map { it.time }, paused = fresh.isNotEmpty())
            next to fresh.takeIf { it.isNotEmpty() }?.let { TicketAlert.Found(next, it) }
        }
        BusCheck.Blocked -> null to TicketAlert.Trouble(w, "버스타고가 접속을 막아서 감시를 멈췄어요.")
        is BusCheck.WhichTerminal -> null to TicketAlert.Trouble(w, "터미널을 못 찾아서 감시를 멈췄어요. ${whichTerminal(check)}")
        is BusCheck.Failed -> {
            val fails = w.fails + 1
            val next = w.copy(nextAt = now + if (fails >= MAX_FAILS) SLOW_MS else EVERY_MS, fails = fails)
            next to if (fails == MAX_FAILS) TicketAlert.Trouble(next, "${MAX_FAILS}번 연속 확인하지 못했어요(${check.why}). 30분마다 다시 해 볼게요.") else null
        }
    }

    fun list(book: TicketBook): String =
        if (book.watches.isEmpty()) "보고 있는 표 없음"
        else book.watches.joinToString("\n") { line(it) + if (it.paused) " (빈자리를 알려 주고 멈춤)" else if (it.fails > 0) " (최근 ${it.fails}번 확인 실패)" else "" }

    /** 끌 감시들. 하나로 안 정해지면 비우고 까닭을 준다. */
    fun stop(book: TicketBook, target: String): Pair<Set<String>, String> {
        if (book.watches.isEmpty()) return emptySet<String>() to "보고 있는 표 없음"
        val key = Near.norm(target)
        val hit = if (key in ALL) book.watches else book.watches.filter { key.isNotEmpty() && key in Near.norm(line(it)) }
        return when {
            hit.isEmpty() -> emptySet<String>() to Near.askFirst("그런 표 감시 없음", book.watches.map(::line))
            hit.size > 1 && key !in ALL -> emptySet<String>() to "여러 개야. 어느 것을 끌지 물어봐: ${hit.joinToString(" / ", transform = ::line)}"
            else -> hit.map { it.id }.toSet() to "껐음: ${hit.joinToString(" / ", transform = ::line)}"
        }
    }

    private val ALL = setOf("전부", "모두", "다", "전체")

    fun line(w: TicketWatch): String {
        val d = LocalDate.parse(w.date)
        return "${w.from}→${w.to} ${d.monthValue}월 ${d.dayOfMonth}일 ${w.start}~${w.end}" + if (w.seats > 1) " ${w.seats}명" else ""
    }

    fun rowsText(rows: List<BusRow>): String = rows.joinToString(", ") { r ->
        r.time + " " + when (r.seats) { null -> "확인 안 됨"; 0 -> "매진"; else -> "${r.seats}석" }
    }

    private fun whichTerminal(c: BusCheck.WhichTerminal): String {
        val key = Near.norm(c.spoken)
        val near = c.names.filter { key in Near.norm(it) }.ifEmpty {
            c.names.map { n -> n to key.toSet().count { it in n } }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        }
        return Near.pick("'${c.spoken}' 터미널을 하나로 못 정해서 등록하지 않았어", near)
    }

    private fun local(now: Long, zone: ZoneId): LocalDateTime = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
}
