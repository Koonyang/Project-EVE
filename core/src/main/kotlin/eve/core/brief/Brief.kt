package eve.core.brief

import eve.core.calendar.CalEvent
import eve.core.calendar.inWindow
import eve.core.calendar.ref
import eve.core.game.GameBrief
import eve.core.life.LifeBook
import eve.core.life.LifeKind
import eve.core.life.LifePeriod
import eve.core.life.LifeQuery
import eve.core.life.LifeText
import eve.core.perk.Perk
import eve.core.perk.PerkAlerts
import eve.core.perk.PerkBook
import eve.core.perk.PerkDesk
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 브리핑에 넣고 뺄 수 있는 항목. 적힌 순서대로 보인다. */
enum class BriefPart(val label: String) { GENSHIN("원신"), SILVER("실버 팰리스"), WEATHER("날씨"), CALENDAR("일정"), PERK("끝나가는 혜택"), SPEND("지출") }

/** 저절로 뜨는 때: 5시부터 12시 전까지 하루 한 번. */
object BriefTime {
    /** 접근성이 꺼져 있어 잠금 해제를 못 볼 때 알리는 시각. */
    const val FALLBACK_HOUR = 8

    /** [shown]은 마지막으로 보여 준 날(YYYY-MM-DD). */
    fun due(now: LocalDateTime, shown: String?): Boolean = now.hour in 5..11 && shown != now.toLocalDate().toString()

    fun nextFallback(now: LocalDateTime): LocalDateTime =
        now.toLocalDate().atTime(FALLBACK_HOUR, 0).let { if (it > now) it else it.plusDays(1) }
}

/** 모은 재료. 못 가져왔거나 끈 것은 null. */
data class BriefData(
    val weather: Weather? = null,
    val events: List<CalEvent>? = null,
    /** 이미 계산된 나갈 시각. 일정의 ref → epoch ms. */
    val leaves: Map<String, Long> = emptyMap(),
    val perks: PerkBook? = null,
    val life: LifeBook? = null,
    /** 아침에 제일 먼저 하는 것이라 맨 위에, 많이 찬 것부터 놓는다. */
    val games: List<GameBrief> = emptyList(),
)

/** 완성된 브리핑. [perkIds]는 글에 실제로 보인 혜택. */
data class Brief(val title: String, val lines: List<String>, val spoken: String, val perkIds: Set<String> = emptySet(), val topGame: String? = null) {
    val text: String get() = lines.joinToString("\n")
}

/** 브리핑 글. AI를 거치지 않는다. */
object BriefText {
    const val NOTHING = "오늘 브리핑에 넣을 게 없어요."
    /** 읽을 때는 "96/200"을 "96"으로. */
    private val OF_MAX = Regex("(?<=레진 |기력 )(\\d+)/\\d+")
    private const val MAX_EVENTS = 4
    private const val MAX_PERKS = 4
    private val DAY = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)
    private val TIME = DateTimeFormatter.ofPattern("H:mm")
    /** 제목 두 글자와 빈칸 두 개만큼. 이어지는 줄을 맞춘다. */
    private const val INDENT = "\u3000\u3000  "

    /** 넣을 게 하나도 없으면 null. */
    fun write(d: BriefData, now: LocalDateTime, zone: ZoneId): Brief? {
        val today = now.toLocalDate()
        val events = d.events?.let { events(it, now, zone) }.orEmpty()
        val perks = d.perks?.let { ending(it, today) }.orEmpty()
        val spent = d.life?.let { spent(it, today) }.orEmpty()
        if (d.games.isEmpty() && d.weather == null && events.isEmpty() && perks.isEmpty() && spent.isEmpty()) return null

        fun more(n: Int, max: Int) = if (n > max) listOf("외 ${n - max}개") else emptyList()
        val eventLines = events.take(MAX_EVENTS).map { event(it, d.leaves[it.ref], now, zone) } + more(events.size, MAX_EVENTS)
        val shown = perks.take(MAX_PERKS)
        val perkLines = shown.map { "${it.name} ${PerkDesk.until(it.lastDay!!, today)}" } + more(perks.size, MAX_PERKS)
        val title = today.format(DAY) + (d.weather?.let { " · ${degrees(it)} · ${it.sky}" + if (it.umbrella) ", 우산 챙기세요" else "" } ?: "")
        val games = d.games.sortedByDescending { it.filled }
        val top = games.flatMap { listOf(it.head) + it.lines }
        return Brief(
            top.firstOrNull() ?: title,
            (if (top.isEmpty()) top else top.drop(1) + title) + section("일정", eventLines) + section("혜택", perkLines) + section("지출", listOfNotNull(spent.joinToString(" · ").ifEmpty { null })),
            spoken(today, games, d.weather, eventLines, perkLines, spent),
            shown.mapTo(HashSet()) { it.id },
            games.firstOrNull()?.name,
        )
    }

    private fun degrees(w: Weather) = if (w.low == w.high) "${w.high}°" else "${w.low}~${w.high}°"

    private fun section(name: String, lines: List<String>) = lines.mapIndexed { i, l -> (if (i == 0) "$name  " else INDENT) + l }

    /** 오늘 남은 일정. 종일을 앞에, 거절했거나 숨긴 것과 같은 것이 여러 캘린더에 있는 것은 뺀다. */
    private fun events(all: List<CalEvent>, now: LocalDateTime, zone: ZoneId): List<CalEvent> {
        val ms = now.atZone(zone).toInstant().toEpochMilli()
        return inWindow(all, now.toLocalDate(), now.toLocalDate(), zone)
            .filter { !it.declined && !it.hidden && (it.allDay || it.end > ms) }
            .distinctBy { Triple(it.title, it.begin, it.allDay) }
            .sortedWith(compareBy({ !it.allDay }, { it.begin }))
    }

    private fun event(e: CalEvent, leave: Long?, now: LocalDateTime, zone: ZoneId): String {
        val title = e.title.ifBlank { "제목 없는 일정" }
        if (e.allDay) return "종일 $title"
        fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
        val begin = at(e.begin)
        val time = if (begin.toLocalDate() < now.toLocalDate()) "진행 중" else begin.format(TIME)
        val go = leave?.let(::at)?.takeIf { it > now }?.let { " (${it.format(TIME)} 출발)" }.orEmpty()
        return "$time $title$go"
    }

    private fun ending(b: PerkBook, today: LocalDate): List<Perk> =
        b.perks.filter { p -> p.lastDay?.let { it in today..today.plusDays(PerkAlerts.SOON_DAYS) } == true }.sortedBy { it.until }

    private fun spent(b: LifeBook, today: LocalDate): List<String> =
        listOf(LifePeriod.Named.YESTERDAY, LifePeriod.Named.THIS_MONTH).mapNotNull { p ->
            LifeText.card(b, LifeQuery(LifeKind.SPEND, p), today)?.big?.let { "${p.label} $it" }
        }

    private fun spoken(today: LocalDate, games: List<GameBrief>, w: Weather?, events: List<String>, perks: List<String>, spent: List<String>) = listOfNotNull(
        today.format(DAY) + "이에요.",
        games.takeIf { it.isNotEmpty() }?.let { l -> l.flatMap { listOf(it.head) + it.lines }.joinToString(". ").replace(OF_MAX, "$1").replace(" · ", ", ") + "." },
        w?.let { "기온은 ${said(it.low)}도에서 ${said(it.high)}도, 하늘은 ${it.sky}." + if (it.umbrella) " 우산 챙기세요." else "" },
        events.takeIf { it.isNotEmpty() }?.let { "일정은 ${it.joinToString(", ")}." },
        perks.takeIf { it.isNotEmpty() }?.let { "혜택은 ${it.joinToString(", ")}." },
        spent.takeIf { it.isNotEmpty() }?.let { "지출은 ${it.joinToString(", ")}." },
    ).joinToString(" ")

    private fun said(t: Int) = if (t < 0) "영하 ${-t}" else "$t"
}
