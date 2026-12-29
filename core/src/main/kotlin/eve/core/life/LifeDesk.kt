package eve.core.life

import eve.core.Action
import eve.core.Near
import java.time.LocalDate

/** 바뀐 기록장(안 바뀌었으면 null)과 답 문장. */
data class LifeOutcome(val book: LifeBook?, val reply: String)

/** 기록장 도구가 할 일. 저장은 app이 하고, 저장에 성공했을 때만 reply를 답으로 쓴다. */
object LifeDesk {
    /** 못 찾았을 때 보여 줄 최근 기록 수. */
    private const val RECENT = 10
    private const val BIG_WON = 100_000_000L

    fun run(book: LifeBook, a: Action.Life, today: LocalDate, now: Long, newId: () -> String): LifeOutcome = when (a) {
        is Action.LogEntry -> log(book, a, today, now, newId())
        is Action.QueryLog -> LifeOutcome(null, LifeText.answer(book, a.query, today))
        is Action.EditLog -> edit(book, a, today)
    }

    /** 지출 금액. 못 읽으면 AI가 되물을 수 있는 말로 던진다. */
    fun spend(text: String, refund: Boolean, confirmed: Boolean): Double {
        require(!LifeNumbers.isForeign(text)) { "외화는 못 적음. 원화로 얼마인지 사용자에게 물어봐" }
        val won = requireNotNull(LifeNumbers.won(text)) { "금액 '$text'을(를) 읽을 수 없음. 얼마인지 사용자에게 다시 물어봐" }
        require(won <= BIG_WON || confirmed) { "${LifeText.won(won.toDouble())}이 맞는지 사용자에게 물어보고, 맞다고 하면 confirmed=true로 다시 불러" }
        return if (refund) -won.toDouble() else won.toDouble()
    }

    private fun measure(name: String, text: String) =
        requireNotNull(LifeUnits.read(name, text)) { "값 '$text'을(를) 읽을 수 없음. 사용자에게 다시 물어봐" }

    private fun past(date: String?, today: LocalDate): String {
        val d = date?.let(LocalDate::parse) ?: today
        require(d <= today) { "앞날의 기록은 적을 수 없음" }
        return d.toString()
    }

    private fun log(book: LifeBook, a: Action.LogEntry, today: LocalDate, now: Long, id: String): LifeOutcome {
        val e = if (a.kind == LifeKind.SPEND) {
            LifeEntry(id, past(a.date, today), now, a.kind, a.name.trim(), spend(a.valueText, a.refund, a.confirmed), "원", a.category ?: SpendCategory.OTHER).also { e ->
                val paid = book.entries.lastOrNull { it.pay != null && it.date == e.date && it.value == e.value && it.value > 0 }
                if (paid != null && !a.separate) return LifeOutcome(null, LifeText.alreadyPaid(paid))
            }
        } else {
            val name = LifeUnits.name(a.name)
            val (v, unit) = measure(name, a.valueText)
            // "혈압 120"처럼 단위를 빼고 말하면 지난번에 쓴 단위로 본다.
            val used = unit.ifEmpty { book.entries.filter { it.kind == a.kind && it.name == name }.maxByOrNull { it.at }?.unit.orEmpty() }
            LifeEntry(id, past(a.date, today), now, a.kind, name, v, used)
        }
        return LifeOutcome(LifeLog.put(book, e), LifeText.logged(e, today))
    }

    private fun edit(book: LifeBook, a: Action.EditLog, today: LocalDate): LifeOutcome {
        val found = LifeLog.find(book, a.target)
        require(found.isNotEmpty()) {
            Near.askFirst("'${a.target}'에 맞는 기록이 없음", book.entries.sortedByDescending { it.at }.take(RECENT).map { LifeText.line(it) }.distinct())
        }
        if (found.size > 1) {
            val more = if (found.size > 5) " 등 ${found.size}개" else ""
            return LifeOutcome(null, "여러 개라 못 고름: ${found.take(5).joinToString(" / ") { LifeText.line(it) }}$more. 어느 것인지 사용자에게 물어봐")
        }
        val e = found.single()
        return if (a.delete) LifeOutcome(LifeLog.remove(book, e.id), LifeText.deleted(e))
        else changed(e, a.valueText, a.name, a.category, a.date, today).let { LifeOutcome(LifeLog.put(book, it), LifeText.edited(it)) }
    }

    /** 고친 기록. 말로 고칠 때와 화면에서 고칠 때 같이 쓴다. null인 것은 그대로 둔다. */
    fun changed(e: LifeEntry, valueText: String?, name: String?, category: SpendCategory?, date: String?, today: LocalDate): LifeEntry {
        val spend = e.kind == LifeKind.SPEND
        val newName = name?.trim()?.takeIf { it.isNotEmpty() }?.let { if (spend) it else LifeUnits.name(it) } ?: e.name
        val (v, unit) = when {
            valueText == null -> e.value to e.unit
            spend -> spend(valueText, refund = e.value < 0, confirmed = true) to e.unit
            else -> measure(newName, valueText).let { (v, u) -> v to u.ifEmpty { e.unit } }
        }
        return e.copy(name = newName, value = v, unit = unit, category = if (spend) category ?: e.category else null, date = date?.let { past(it, today) } ?: e.date)
    }
}
