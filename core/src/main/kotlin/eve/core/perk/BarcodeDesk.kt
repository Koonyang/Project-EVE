package eve.core.perk

import eve.core.Near
import eve.core.routine.Routine
import java.time.LocalDate

/** 바코드를 띄우라고 했을 때 할 일. */
sealed interface BarcodeShow {
    data class Code(val perk: Perk, val code: Barcode) : BarcodeShow
    /** 번호가 바뀌는 바코드라 앱에서 봐야 한다. */
    data class InApp(val perk: Perk) : BarcodeShow
    /** AI에 돌려줄 이유. "오류"로 시작해 AI가 이어서 설명한다. */
    data class No(val why: String) : BarcodeShow
}

data class BarcodeSaved(val book: PerkBook, val perk: Perk)

/** 혜택 지갑의 바코드. 저장은 app이 한다. */
object BarcodeDesk {
    private val COUNTDOWN = Regex("(남은|유효|제한)\\s?시간|\\d\\s?분\\s?\\d{1,2}\\s?초|\\d\\s?초\\s?(후|뒤|남)")

    /** 말 없이 "00:54"만 따로 적힌 것. 시각("09:30")과 헷갈리지 않게 6분이 안 되는 것만. */
    private val CLOCK = Regex("0?[0-5]\\s?:\\s?[0-5]\\d")

    /** 화면에 남은 시간이 보이는 바코드는 곧 못 쓰게 된다. */
    fun countsDown(texts: List<String>): Boolean = texts.any { COUNTDOWN.containsMatchIn(it) || CLOCK.matches(it.trim()) }

    /** 이 혜택으로 띄울 바코드가 든 것. 혜택을 여러 건으로 나눠 적은 멤버십은 이름이 같은 것끼리 바코드를 나눠 쓴다. */
    fun owner(book: PerkBook, p: Perk): Perk? = p.takeIf { it.hasCode }
        ?: if (p.kind == PerkKind.COUPON) null else book.perks.firstOrNull { it.hasCode && it.kind != PerkKind.COUPON && same(it.name, p.name) }

    /** 바코드가 있는 혜택들. 같은 바코드는 하나만. */
    fun list(book: PerkBook, today: LocalDate): List<Perk> = book.perks.filter { it.hasCode && !it.expired(today) }.sortedBy { it.name }

    fun show(book: PerkBook, target: String, today: LocalDate): BarcodeShow {
        val hits = PerkDesk.search(book, target).let { all -> all.filter { same(it.name, target) }.ifEmpty { all } }
        if (hits.isEmpty()) return BarcodeShow.No(Near.pick("오류: '$target'에 맞는 혜택이 없음", list(book, today).map { it.name }.distinct()) + ". 맞는 것이 없으면 $HOW")
        val live = hits.filterNot { it.expired(today) }
        if (live.isEmpty()) return BarcodeShow.No("오류: ${hits.first().name}은(는) 이미 끝났음")
        val owners = live.mapNotNull { owner(book, it) }.filterNot { it.expired(today) }.distinctBy { it.id }
        val one = when {
            owners.isEmpty() -> return BarcodeShow.No("오류: ${live.first().name}에 저장한 바코드가 없음. $HOW")
            owners.size > 1 -> return BarcodeShow.No("오류: 여러 개라 못 고름: ${owners.take(5).joinToString(" / ") { PerkDesk.line(it, today) }}. 어느 것인지 사용자에게 물어봐")
            else -> owners.single()
        }
        val code = one.code
        return if (one.changing || code == null) BarcodeShow.InApp(one) else BarcodeShow.Code(one, code)
    }

    /**
     * 저장한 [target] 바코드가 화면에서 읽은 [seen]과 같은지. AI로 가는 글이라 번호는 넣지 않는다.
     * @param countsDown 화면에 남은 시간이 보였는지
     */
    fun compare(book: PerkBook, target: String, seen: List<Barcode>, countsDown: Boolean, today: LocalDate): String {
        val hits = PerkDesk.search(book, target).let { all -> all.filter { same(it.name, target) }.ifEmpty { all } }
        if (hits.isEmpty()) return Near.pick("오류: '$target'에 맞는 혜택이 없음", list(book, today).map { it.name }.distinct())
        val owners = hits.mapNotNull { owner(book, it) }.distinctBy { it.id }
        if (owners.isEmpty()) return "오류: ${hits.first().name}에 저장한 바코드가 없음. $HOW"
        val saved = owners.filter { it.code != null }
        if (saved.isEmpty()) return "견줄 번호가 없음: ${owners.first().name}은(는) $CHANGES"
        if (seen.isEmpty()) return "오류: 화면에서 바코드를 못 찾음. 바코드가 전부 보이게 한 뒤 다시 말하게 해"
        val match = saved.firstOrNull { p -> seen.any { digits(it) == digits(p.code!!) } }
        val changes = countsDown || (match?.let(::listOf) ?: saved).any { it.changing }
        return when {
            match != null -> "같음: 저장한 ${match.name} 바코드와 지금 화면의 바코드가 같음" + if (changes) ". 다만 $CHANGES" else ""
            else -> "다름: 저장한 ${saved.map { it.name }.distinct().joinToString(", ")} 바코드와 지금 화면의 바코드가 다름" + if (changes) ". $CHANGES" else ""
        }
    }

    /** 모양(QR·막대)이 달라도 든 값이 같으면 같은 바코드다. UPC-A는 0으로 시작하는 EAN-13과 같다. */
    private fun digits(b: Barcode) = if (b.format == "UPC_A") "0${b.text}" else b.text

    /**
     * 읽은 바코드를 [name] 혜택에 붙인다. 없으면 바코드만 있는 혜택을 새로 만든다.
     * @param changing 화면에 남은 시간이 보였는지
     * @param app 바코드가 떠 있던 앱 이름
     */
    fun save(book: PerkBook, name: String, kind: PerkKind?, code: Barcode, changing: Boolean, app: String?, today: LocalDate, now: Long, newId: () -> String): BarcodeSaved {
        val title = name.trim()
        require(title.isNotEmpty()) { "바코드 이름이 필요함" }
        val named = book.perks.filter { same(it.name, title) && !it.expired(today) && (kind == null || (it.kind == PerkKind.COUPON) == (kind == PerkKind.COUPON)) }
        val old = named.firstOrNull { it.code == code } 
            // 방금 말로 저장한 쿠폰이면 거기에 붙인다.
            ?: named.firstOrNull { it.kind == PerkKind.COUPON && !it.hasCode }
            ?: named.firstOrNull { it.hasCode } ?: named.firstOrNull()
        // 번호가 다른 쿠폰은 바뀐 게 아니라 다른 쿠폰이다.
        val other = old != null && old.kind == PerkKind.COUPON && old.code != null && old.code != code && !changing
        val base = old?.takeUnless { other } ?: Perk(newId(), kind ?: old?.kind ?: PerkKind.MEMBERSHIP, title, "", at = now)
        val moved = base.code != null && base.code != code
        val perk = base.copy(code = code, changing = changing || moved || base.changing, app = base.app ?: app?.trim()?.ifEmpty { null })
        return BarcodeSaved(PerkDesk.put(book, perk, today), perk)
    }

    /** 바뀌는 바코드의 화면까지 데려다줄 루틴. 이름이 맞는 것부터, 없으면 같은 앱의 '바코드' 루틴. */
    fun routineFor(p: Perk, packageName: String?, routines: List<Routine>): Routine? {
        fun words(r: Routine) = (r.triggers + r.name).map(::norm)
        val key = norm(p.name)
        val named = routines.filter { r -> words(r).any { key in it } }
        return named.firstOrNull { r -> words(r).any { "바코드" in it } } ?: named.firstOrNull()
            ?: routines.firstOrNull { r -> packageName != null && r.packageName == packageName && words(r).any { "바코드" in it } }
    }

    internal fun same(a: String, b: String) = norm(a) == norm(b)
    private fun norm(s: String) = s.filterNot { it.isWhitespace() }.lowercase()

    private const val CHANGES = "제한 시간마다 번호가 바뀌는 바코드라 저장한 것은 곧 못 쓰게 되고, 쓸 때마다 앱에서 새로 띄워야 함"
    private const val HOW = "바코드가 보이는 화면에서 '이 바코드 저장해 줘'라고 하거나 스크린샷을 빌레로 공유하면 된다고 알려 줘"
}
