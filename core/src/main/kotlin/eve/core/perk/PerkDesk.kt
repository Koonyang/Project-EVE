package eve.core.perk

import eve.core.Action
import eve.core.Near
import eve.core.life.LifeText
import eve.core.life.Payment
import java.time.LocalDate

/** 바뀐 지갑(안 바뀌었으면 null)과 답 문장. */
data class PerkOutcome(val book: PerkBook?, val reply: String)

/** 결제할 때 쓸 수 있는 혜택 하나. saving이 null이면 금액이 모자라 못 쓴다. */
data class Usable(val perk: Perk, val saving: Long?)

/** 혜택 지갑 도구가 할 일. 저장은 app이 하고, 저장에 성공했을 때만 reply를 답으로 쓴다. */
object PerkDesk {
    private const val MAX = 300
    private const val MAX_OTHERS = 15
    private const val KEEP_EXPIRED_DAYS = 30L
    /** 금액을 모를 때 정률과 정액을 견주는 기준. */
    private const val GUESS_WON = 10_000L
    private const val LAST = "마지막"
    /** 이 안에 저장한 것만 '마지막'으로 지울 수 있다. */
    private const val JUST_NOW_MS = 10L * 60 * 1000
    private const val MISSED_EVERY_MS = 7L * 24 * 3600 * 1000

    fun run(book: PerkBook, a: Action.Perks, today: LocalDate, now: Long, newId: () -> String): PerkOutcome = when (a) {
        is Action.SavePerk -> save(book, a, today, now, newId)
        is Action.FindPerk -> PerkOutcome(null, find(book, a, today))
        is Action.RemovePerk -> {
            val it = one(book, a.target)
            when {
                it == null -> PerkOutcome(null, many(book, a.target, today))
                // 이름을 말했는데도 AI가 '마지막'으로 불러 엉뚱한 혜택을 지울 때가 있다.
                a.target.trim() == LAST && now - it.at > JUST_NOW_MS ->
                    PerkOutcome(null, "오류: 방금 저장한 혜택이 없어 '$LAST'으로는 지우지 않음. 사용자가 말한 이름으로 다시 불러. 이름을 말하지 않았으면 물어봐")
                else -> PerkOutcome(remove(book, it.id), "지웠음: ${line(it, today)}")
            }
        }
    }

    private fun save(book: PerkBook, a: Action.SavePerk, today: LocalDate, now: Long, newId: () -> String): PerkOutcome {
        require(!a.fromWeb || a.confirmed) { "웹에서 찾은 혜택은 틀릴 수 있음. 내용을 사용자에게 보여 주고, 맞다고 하면 confirmed=true로 다시 불러" }
        val old = a.target?.let { t -> one(book, t) ?: return PerkOutcome(null, many(book, t, today)) }
        require(a.benefit == null || !empty(a.benefit, if ((a.kind ?: old?.kind) == PerkKind.COUPON) "" else a.name ?: old?.name.orEmpty())) {
            "'${a.benefit}'만으로는 무슨 혜택인지 알 수 없어 저장하지 않음. 사용자에게 묻기 전에 지금 바로 web_search를 query='${a.name ?: old?.name} 혜택'으로 불러. " +
                "찾은 내용을 보여 주고 맞는지 물어본 뒤 저장하고, 찾아도 없을 때만 무슨 혜택인지 물어봐"
        }
        // 바코드만 먼저 저장해 둔 것이 있으면 거기에 혜택을 채운다.
        val stub = if (old == null) book.perks.firstOrNull { it.benefit.isEmpty() && a.name != null && BarcodeDesk.same(it.name, a.name) } else null
        val base = old ?: stub ?: Perk(newId(), PerkKind.COUPON, "", "", at = now)
        val perk = clean(base.copy(
            kind = a.kind ?: base.kind, name = a.name ?: base.name, benefit = a.benefit ?: base.benefit, places = a.places ?: base.places,
            until = a.until?.let { upcoming(it, today) } ?: base.until, note = a.note ?: base.note, app = a.app ?: base.app,
        ), today)
        if (old == null) book.perks.firstOrNull { it.copy(id = perk.id, at = perk.at, told = perk.told, missedAt = 0, code = perk.code, changing = perk.changing) == perk }
            ?.let { return PerkOutcome(null, "이미 저장돼 있음: ${line(it, today)}") }
        return PerkOutcome(put(book, perk, today), (if (old == null) "저장했음: " else "고쳤음: ") + line(perk, today))
    }

    /** 연말에 "1월 5일까지"라고 하면 AI가 올해 1월로 적는다. 한 해 뒤가 반년 안이면 그날로 본다. */
    private fun upcoming(until: String, today: LocalDate): String {
        val day = runCatching { LocalDate.parse(until) }.getOrNull() ?: return until
        val next = day.plusYears(1)
        return if (day < today && next >= today && next <= today.plusMonths(6)) next.toString() else until
    }

    private val FILLER = Regex("혜택|할인|적립|멤버십|멤버쉽|회원|쿠폰|카드|포인트|서비스|제휴|전용|다양한|여러|각종|기본|제공|이용|사용|가능|있음|받기|모름|미정|없음|등")

    /**
     * "우주패스 혜택"처럼 이름과 흔한 말뿐이라 얼마나 이득인지 알 수 없는 글. AI가 모르면서 채워 넣을 때 이렇게 적는다.
     * 쿠폰은 "무료배송 쿠폰"처럼 이름에 혜택이 들어 있을 때가 많아 [name]을 비워서 부른다.
     */
    internal fun empty(benefit: String, name: String): Boolean = benefit.none { it.isDigit() } &&
        name.split(' ').filter { it.isNotEmpty() }.sortedByDescending { it.length }.fold(benefit) { s, w -> s.replace(w, "", ignoreCase = true) }
            .replace(FILLER, "").none { it.isLetterOrDigit() }

    /** 말로 저장할 때와 화면에서 적을 때 같이 쓴다. */
    fun clean(p: Perk, today: LocalDate): Perk {
        fun String?.tidy() = this?.trim()?.takeIf { it.isNotEmpty() }
        val name = requireNotNull(p.name.tidy()) { "혜택 이름이 필요함" }
        val benefit = requireNotNull(p.benefit.tidy() ?: "".takeIf { p.hasCode }) { "무슨 혜택인지 필요함. 모르면 사용자에게 묻거나 웹에서 찾아봐" }
        val day = p.until.tidy()?.let { u -> requireNotNull(runCatching { LocalDate.parse(u) }.getOrNull()) { "날짜는 2026-12-28처럼 적어야 함" } }
        require(day == null || day >= today) { "이미 끝난 혜택임($day)" }
        val left = day?.let { it.toEpochDay() - today.toEpochDay() }
        // 저장한 날 바로 "곧 끝나요"라고 되풀이하지 않는다.
        val told = when { left == null || left > PerkAlerts.SOON_DAYS -> 0; left > 0 -> 1; else -> 2 }
        return p.copy(name = name, benefit = benefit, places = p.places.map { it.trim() }.filter { it.isNotEmpty() && it != "어디서나" }.distinct(),
            until = day?.toString(), note = p.note.tidy(), app = p.app.tidy(), told = told)
    }

    fun put(book: PerkBook, p: Perk, today: LocalDate): PerkBook {
        val kept = book.perks.filter { it.id != p.id && it.lastDay?.let { d -> d >= today.minusDays(KEEP_EXPIRED_DAYS) } != false }
        require(kept.size < MAX) { "혜택은 ${MAX}개까지 저장할 수 있음. 안 쓰는 것을 지워야 함" }
        return PerkBook(kept + p)
    }

    /** 이름이 같은 멤버십이 바코드를 나눠 쓰고 있었으면 남은 것에 옮긴다. */
    fun remove(book: PerkBook, id: String): PerkBook {
        val gone = book.perks.firstOrNull { it.id == id } ?: return book
        val rest = book.perks - gone
        val heir = if (!gone.hasCode || gone.kind == PerkKind.COUPON) null
            else rest.firstOrNull { it.kind != PerkKind.COUPON && BarcodeDesk.same(it.name, gone.name) }
        if (heir == null || rest.any { it.hasCode && it.kind != PerkKind.COUPON && BarcodeDesk.same(it.name, gone.name) }) return PerkBook(rest)
        return PerkBook(rest.map { if (it == heir) it.copy(code = gone.code, changing = gone.changing) else it })
    }

    internal fun search(book: PerkBook, target: String): List<Perk> {
        if (target.trim() == LAST) return listOfNotNull(book.perks.maxByOrNull { it.at })
        val words = target.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        fun text(p: Perk) = (listOf(p.name, p.benefit, p.kind.label) + p.places).joinToString(" ")
        fun has(p: Perk, w: String) = text(p).lowercase().let { w in it || w in it.replace(" ", "") }
        return book.perks.filter { p -> words.all { has(p, it) } }.ifEmpty {
            // 가게 이름을 달리 불렀을 수 있다. "배민"과 "배달의민족".
            val brands = words.associateWith(PerkPlaces::brands)
            book.perks.filter { p ->
                val at = PerkPlaces.brands(text(p))
                words.all { w -> has(p, w) || brands.getValue(w).any { it in at } }
            }
        }
    }

    /** 이름이 똑같은 것이 하나면 그것, 아니면 하나만 맞을 때. */
    private fun one(book: PerkBook, target: String): Perk? =
        search(book, target).let { all -> all.filter { BarcodeDesk.same(it.name, target) }.singleOrNull() ?: all.singleOrNull() }

    private fun many(book: PerkBook, target: String, today: LocalDate): String {
        val found = search(book, target)
        return if (found.isEmpty()) Near.askFirst("오류: '$target'에 맞는 혜택이 없음", book.perks.sortedByDescending { it.at }.map { it.name }.distinct())
        else "오류: 여러 개라 못 고름: ${found.take(5).joinToString(" / ") { line(it, today) }}. 어느 것인지 사용자에게 물어봐"
    }

    /** 이득이 큰 순서. 금액이 모자라 못 쓰는 것은 끝에 둔다. */
    fun usable(book: PerkBook, where: String?, amount: Long?, today: LocalDate, broad: Boolean): List<Usable> =
        book.perks.filter { !it.expired(today) && (where == null || (known(it, where) && PerkPlaces.matches(it, where, broad))) }
            .map { p -> Benefit.parse(p.benefit).let { b -> Usable(p, b.saving(amount ?: maxOf(GUESS_WON, b.min ?: 0))) } }
            .sortedWith(compareByDescending<Usable> { it.saving ?: -1L }.thenBy { it.perk.lastDay ?: LocalDate.MAX })

    /** 바코드만 저장해 어디서 쓰는지 모르는 것은 그 이름을 말했을 때만. */
    private fun known(p: Perk, where: String) = p.benefit.isNotEmpty() || p.usedAt.isNotEmpty() || where.filterNot { it.isWhitespace() } in p.name.filterNot { it.isWhitespace() }

    private fun find(book: PerkBook, a: Action.FindPerk, today: LocalDate): String {
        if (book.perks.none { !it.expired(today) }) return "저장한 혜택이 없음. 가진 카드·멤버십·쿠폰을 말하면 저장할 수 있다고 알려 줘"
        val found = usable(book, a.where, a.amount, today, broad = true)
        if (found.isEmpty()) return "저장한 혜택 중 '${a.where}'에서 쓸 수 있는 것은 없음. 가진 혜택: " +
            book.perks.filterNot { it.expired(today) }.take(MAX_OTHERS).joinToString(" / ") { line(it, today) } +
            ". '${a.where}'이(가) 이 중 하나의 이름이거나 쓸 곳과 뜻이 같으면 그것으로 답하고, 아니면 쓸 수 있는 것이 없다고 말해"
        val (can, cannot) = found.partition { it.saving != null }
        val basis = a.amount?.let { LifeText.won(it.toDouble()) } ?: "금액을 몰라 1만 원"
        return buildList {
            if (can.isNotEmpty()) add("쓸 수 있는 혜택(이득이 큰 순서, $basis 결제 기준). 함께 쓸 수 있는지는 모름:")
            can.forEachIndexed { i, u ->
                val won = u.saving!!.takeIf { it > 0 }?.let { ", 약 ${LifeText.won(it.toDouble())} 이득" }.orEmpty()
                add("${i + 1}. ${line(u.perk, today)}$won${u.perk.app?.let { ", 여는 앱: $it" }.orEmpty()}${if (BarcodeDesk.owner(book, u.perk) != null) ", 바코드 있음" else ""}")
            }
            cannot.forEach { add("금액이 모자라 못 씀: ${line(it.perk, today)}") }
        }.joinToString("\n")
    }

    /**
     * 방금 한 결제에서 놓친 혜택. 멤버십이나 쿠폰은 썼는지 알 수 없어, 같은 것을 7일에 한 번만 말한다.
     * 어디서나 되는 혜택은 결제마다 울리게 되므로 뺀다.
     */
    fun missed(book: PerkBook, p: Payment, now: Long): Pair<PerkBook, List<Perk>>? {
        if (p.canceled || p.won <= 0 || p.shop.isEmpty()) return null
        val day = LocalDate.parse(p.date)
        val here = usable(book, p.shop, p.won, day, broad = false).filter { it.saving != null }
        val paidWith = here.filter { it.perk.kind == PerkKind.CARD && sameMaker(it.perk.name, p.issuer) }
        val best = paidWith.maxOfOrNull { it.saving ?: 0L } ?: -1L
        val out = here.filter { u ->
            u.perk.benefit.isNotEmpty() && u.perk.usedAt.isNotEmpty() && u !in paidWith && now - u.perk.missedAt >= MISSED_EVERY_MS &&
                (u.perk.kind != PerkKind.CARD || (u.saving ?: 0L) > best)
        }.map { it.perk }.take(3)
        if (out.isEmpty()) return null
        val ids = out.mapTo(HashSet()) { it.id }
        return PerkBook(book.perks.map { if (it.id in ids) it.copy(missedAt = now) else it }) to out
    }

    private val MAKERS = listOf("NH|농협", "신한", "KB|국민", "삼성", "현대", "롯데", "우리", "하나", "BC|비씨", "카카오", "토스", "네이버", "IBK|기업", "케이뱅크|K뱅크", "씨티")
        .map { Regex(it, RegexOption.IGNORE_CASE) }

    private fun sameMaker(card: String, issuer: String) = MAKERS.any { it.containsMatchIn(card) && it.containsMatchIn(issuer) }

    /** "CU 쿠폰: 3천 원 할인 (CU, 내일까지, 전월 실적 확인 필요)" */
    fun line(p: Perk, today: LocalDate): String {
        val check = when {
            p.note != null -> "${p.note} 확인 필요"
            p.kind == PerkKind.CARD -> "실적·한도 확인 필요"
            else -> null
        }
        val where = p.usedAt.joinToString("·").ifEmpty { if (p.benefit.isEmpty()) null else "어디서나" }
        val more = listOfNotNull(where, p.lastDay?.let { until(it, today) }, check).joinToString(", ")
        return "${p.name}: ${p.benefit.ifEmpty { "바코드" }}" + if (more.isEmpty()) "" else " ($more)"
    }

    fun until(day: LocalDate, today: LocalDate): String = when (day.toEpochDay() - today.toEpochDay()) {
        0L -> "오늘까지"
        1L -> "내일까지"
        else -> if (day < today) "끝남" else (if (day.year == today.year) "" else "${day.year}년 ") + "${day.monthValue}월 ${day.dayOfMonth}일까지"
    }
}
