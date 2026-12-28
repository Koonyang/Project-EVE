package eve.core.life

import eve.core.Action
import eve.core.QuickReply
import eve.core.ToolParser
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.system.measureTimeMillis
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

private val TODAY = LocalDate.parse("2026-12-28") // 월요일
private fun d(s: String) = LocalDate.parse(s)

class LifeNumbersTest {
    @Test fun readsSpokenWon() {
        val cases = mapOf(
            "9천 원" to 9_000L, "9000" to 9_000L, "9,000원" to 9_000L, "구천원" to 9_000L, "만 이천 원" to 12_000L, "만원" to 10_000L,
            "3만5천" to 35_000L, "3만 5천원" to 35_000L, "이만 삼천오백 원" to 23_500L, "2만 3천 5백원" to 23_500L, "1.5만" to 15_000L,
            "천오백원" to 1_500L, "십이만 원" to 120_000L, "백이십만" to 1_200_000L, "1억 2천만원" to 120_000_000L, "3만500원" to 30_500L, "3만 5000원" to 35_000L, "3만5천500원" to 35_500L, "2천500원" to 2_500L,
            "오십원" to 50L, "이십오원" to 25L, "12만3천" to 123_000L,
        )
        cases.forEach { (t, v) -> assertEquals(v, LifeNumbers.won(t), t) }
    }

    @Test fun refusesUnclearAmounts() {
        for (t in listOf("", "원", "3만5", "비싸게", "9천 달러", "1,00", "천만천만", "백천", "-5000", "0원", "10.5원", "9천쯤", "3 4천", "5천 30000", "만오"))
            assertNull(LifeNumbers.won(t), t)
        assertTrue(LifeNumbers.isForeign("20달러") && LifeNumbers.isForeign("$20") && !LifeNumbers.isForeign("9천 원"))
    }

    @Test fun unitsBecomeComparable() {
        val cases = listOf(
            Triple("몸무게", "70", 70.0 to "kg"), Triple("몸무게", "70.5킬로", 70.5 to "kg"), Triple("몸무게", "칠십", 70.0 to "kg"),
            Triple("달리기", "3킬로", 3.0 to "km"), Triple("달리기", "800m", 0.8 to "km"), Triple("운동", "1시간 반", 90.0 to "분"),
            Triple("운동", "한 시간 20분", 80.0 to "분"), Triple("수면", "7시간", 420.0 to "분"), Triple("걷기", "8천 보", 8000.0 to "보"),
            Triple("물", "2리터", 2000.0 to "ml"), Triple("혈압", "120", 120.0 to ""),
        )
        cases.forEach { (n, t, v) -> assertEquals(v, LifeUnits.read(n, t), "$n $t") }
        assertNull(LifeUnits.read("몸무게", "많이"))
        assertEquals("몸무게", LifeUnits.name("체중"))
    }
}

class LifePeriodTest {
    private fun r(p: LifePeriod, t: String) = p.range(d(t)).let { "${it.from}~${it.to}" }
    private fun b(p: LifePeriod, t: String) = p.before(d(t))!!.range.let { "${it.from}~${it.to}" }

    @Test fun ranges() {
        assertEquals("2026-12-28~2026-12-28", r(LifePeriod.Named.THIS_WEEK, "2026-12-28"))
        assertEquals("2026-12-21~2026-12-27", r(LifePeriod.Named.LAST_WEEK, "2026-12-28"))
        assertEquals("2026-12-01~2026-12-31", r(LifePeriod.Named.LAST_MONTH, "2027-01-31"))
        assertEquals("2028-02-01~2028-02-29", r(LifePeriod.Named.LAST_MONTH, "2028-03-31"))
    }

    @Test fun comparesUpToTheSameDay() {
        assertEquals("2026-11-01~2026-11-28", b(LifePeriod.Named.THIS_MONTH, "2026-12-28"))
        assertEquals("2027-02-01~2027-02-28", b(LifePeriod.Named.THIS_MONTH, "2027-03-31"))
        assertEquals("2026-12-01~2026-12-05", b(LifePeriod.Named.THIS_MONTH, "2027-01-05"))
        assertEquals("2027-01-01~2027-02-28", b(LifePeriod.Named.THIS_YEAR, "2028-02-29"))
        assertEquals("2026-12-21~2026-12-23", b(LifePeriod.Named.THIS_WEEK, "2026-12-30"))
        assertEquals("2026-10-01~2026-10-31", b(LifePeriod.parse("2026-11-01~2026-11-30")!!, "2026-12-28"))
        assertNull(LifePeriod.Named.ALL.before(TODAY))
    }

    @Test fun badPeriods() = listOf("", "언젠가", "2026-13-01", "2026-12-02~2026-12-01", "a~b~c").forEach { assertNull(LifePeriod.parse(it), it) }
}

class LifeDeskTest {
    private var book = LifeBook()
    private var n = 0
    private fun run(name: String, args: String): String {
        val a = ToolParser.parse(name, args).getOrThrow() as Action.Life
        val out = LifeDesk.run(book, a, TODAY, (++n).toLong()) { "id$n" }
        out.book?.let { book = it }
        return out.reply
    }
    private fun spend(name: String, value: String, cat: String, date: String? = null) =
        run("log_entry", """{"kind":"spend","name":"$name","value_text":"$value","category":"$cat"${date?.let { ""","date":"$it"""" } ?: ""}}""")

    private fun sample() {
        spend("점심", "9천 원", "식비"); spend("커피", "4500원", "식비", "2026-12-01"); spend("택시", "만 이천 원", "교통", "2026-12-27")
        spend("점심", "만원", "식비", "2026-11-10"); spend("회식", "5만원", "식비", "2026-11-30")
    }

    @Test fun logsWithSpokenConfirmation() {
        assertEquals("점심, 식비 9,000원 적었어요.", spend("점심", "9천 원", "식비"))
        assertEquals("어제 택시, 교통 12,000원 적었어요.", spend("택시", "만 이천 원", "교통", "2026-12-27"))
        assertEquals("신발, 쇼핑 50,000원 환불로 적었어요.", run("log_entry", """{"kind":"spend","name":"신발","value_text":"5만 원","category":"쇼핑","refund":true}"""))
        assertEquals("몸무게 70kg 적었어요.", run("log_entry", """{"kind":"measure","name":"체중","value_text":70}"""))
        assertEquals(-50000.0, book.entries[2].value)
    }

    @Test fun refusesInsteadOfGuessing() {
        assertFailsWith<IllegalArgumentException> { spend("점심", "좀 많이", "식비") }
        assertFailsWith<IllegalArgumentException> { spend("점심", "20달러", "식비") }
        assertFailsWith<IllegalArgumentException> { spend("병원", "5만원", "의료", "2026-12-29") }
        assertFailsWith<IllegalArgumentException> { spend("집", "3억", "생활") }
        assertFailsWith<IllegalArgumentException> { spend("점심", "9천원", "밥값") }
        assertTrue(book.entries.isEmpty())
        run("log_entry", """{"kind":"spend","name":"집","value_text":"3억","category":"생활","confirmed":"true"}""")
        assertEquals(1, book.entries.size)
    }

    @Test fun totalsAndComparison() {
        sample()
        assertEquals("이번 달 지출은 3건, 25,500원이에요. 식비 13,500원, 교통 12,000원 순이에요.", run("query_log", """{"kind":"spend","period":"this_month"}"""))
        assertEquals("이번 달 식비는 2건, 13,500원이에요. 지난달 28일까지 10,000원보다 3,500원 늘었어요. 지난달 전체는 60,000원이에요.",
            run("query_log", """{"kind":"spend","period":"this_month","category":"식비","compare":true}"""))
        assertEquals("이번 달 커피는 1건, 4,500원이에요. 내역은 12/1 커피 4,500원(식비)예요.", run("query_log", """{"kind":"spend","period":"this_month","word":"커피","list":true}"""))
        assertEquals("오늘 택시 기록은 없어요. 마지막은 12/27 택시 12,000원(교통)이에요.", run("query_log", """{"kind":"spend","period":"today","word":"택시"}"""))
        assertEquals("병원 기록이 아직 없어요.", run("query_log", """{"kind":"spend","period":"all","word":"병원"}"""))
    }

    @Test fun measuresChangeOrAddUp() {
        fun m(name: String, v: String, date: String) = run("log_entry", """{"kind":"measure","name":"$name","value_text":"$v","date":"$date"}""")
        m("몸무게", "71.2", "2026-12-01"); m("몸무게", "69.5킬로", "2026-12-10"); m("몸무게", "70", "2026-12-28")
        assertEquals("이번 달 몸무게는 처음 71.2kg, 마지막 70kg으로 1.2kg 줄었어요. 최저 69.5kg, 최고 71.2kg, 평균 70.2kg이에요.",
            run("query_log", """{"kind":"measure","period":"this_month","name":"몸무게"}"""))
        m("운동", "1시간", "2026-12-02"); m("운동", "30분", "2026-12-03")
        assertEquals("이번 달 운동은 2건, 1시간 30분이에요.", run("query_log", """{"kind":"measure","period":"this_month","name":"운동"}"""))
    }

    @Test fun editsLastFindsByWordsAndAsksWhenUnsure() {
        sample()
        spend("간식", "9천원", "식비")
        assertEquals("12/28 간식 8,000원(식비)로 고쳤어요.", run("edit_log", """{"target":"마지막","value_text":"8천 원"}"""))
        assertTrue(run("edit_log", """{"target":"점심","delete":true}""").startsWith("여러 개라 못 고름: 12/28 점심 9,000원(식비) / 11/10"))
        assertEquals(6, book.entries.size)
        assertEquals("11/10 점심 10,000원(식비) 기록을 지웠어요.", run("edit_log", """{"target":"11/10 점심","delete":true}"""))
        assertEquals("11/30 회식 50,000원(식비) 기록을 지웠어요.", run("edit_log", """{"target":"50,000원","delete":true}"""))
        assertFailsWith<IllegalArgumentException> { run("edit_log", """{"target":"비행기","delete":true}""") }
        assertFailsWith<IllegalArgumentException> { run("edit_log", """{"target":"마지막"}""") }
    }

    @Test fun brokenBookIsNotEmpty() {
        sample()
        assertEquals(book, LifeBook.decode(book.encode()))
        assertNull(LifeBook.decode("{"))
        assertNull(LifeBook.decode(book.encode().replace("2026-12-28", "2026-12-99")))
    }

    @Test fun twentyThousandEntriesStayFast() {
        val big = LifeBook(List(20_000) { LifeEntry("%036d".format(it), TODAY.minusDays(it / 11L).toString(), it.toLong(), LifeKind.SPEND, "점심", 9000.0, "원", SpendCategory.FOOD) })
        val q = Action.QueryLog(LifeQuery(LifeKind.SPEND, LifePeriod.Named.THIS_YEAR, compare = true))
        LifeDesk.run(big, q, TODAY, 0) { "" }
        var bytes = 0
        val ms = measureTimeMillis { LifeDesk.run(big, q, TODAY, 0) { "" }; bytes = big.encode().also { LifeBook.decode(it) }.length }
        println("LIFE20K ${ms}ms ${bytes / 1024}KB")
        assertTrue(ms < 2_000, "$ms")
    }

    private val now = ZonedDateTime.parse("2026-12-28T10:00+09:00")
    private fun quick(text: String, casual: Boolean, vararg r: Pair<Action, String>) = QuickReply.of(text, r.toList(), now, casual)

    @Test fun appSaysTheNumbersItself() {
        val log = Action.LogEntry(LifeKind.SPEND, "커피", "4500원")
        val ask = Action.QueryLog(LifeQuery(LifeKind.SPEND, LifePeriod.Named.THIS_MONTH))
        assertEquals("커피 4,500원 적었어요. 버스 1,500원 적었어요.", quick("커피 4500원이랑 버스 1500원", false, log to "커피 4,500원 적었어요.", log to "버스 1,500원 적었어요."))
        assertEquals("커피 4,500원 적었어.", quick("커피 4,500원", true, log to "커피 4,500원 적었어요."))
        assertEquals("이번 달 지출은 3건, 100원이야. 교통 5원 순이야. 5원 늘었어.", quick("이번 달 얼마 썼어?", true, ask to "이번 달 지출은 3건, 100원이에요. 교통 5원 순이에요. 5원 늘었어요."))
        assertNull(quick("왜 이렇게 많이 썼지?", false, ask to "100원이에요."))
        assertNull(quick("커피 4500원 적고 엄마한테 전화해줘", false, log to "적었어요."))
        assertNull(quick("커피 지워줘", false, Action.EditLog("커피", delete = true) to "여러 개라 못 고름: a / b. 어느 것인지 사용자에게 물어봐"))
        assertNull(quick("점심", false, log to "오류: 기록을 저장하지 못함"))
    }
}
