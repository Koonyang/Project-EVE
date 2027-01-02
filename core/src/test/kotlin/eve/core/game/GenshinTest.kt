package eve.core.game

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GenshinTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2027, 1, d, h, m).atZone(zone).toInstant().toEpochMilli()
    private val login = GenshinLogin("c", "8", "os_asia")
    private val all = GenshinPrefs(true, 21, true, briefTells = true)
    private fun state(at: Long, done: Int = 2, taken: Boolean = false, transformer: Long? = null, resin: Int = 96) =
        GenshinState(at, resin, 200, at + (200 - resin) * 480_000L, done, 4, taken, transformer)
    private fun next(b: GenshinBook, now: Long, p: GenshinPrefs = all) = GenshinAlerts.next(b, p, now, zone)
    private fun tick(b: GenshinBook, now: Long, r: HoyoResult<GenshinState>, p: GenshinPrefs = all) = GenshinAlerts.tick(b, p, r, now, zone)
    private fun ok(s: GenshinState) = HoyoResult.Ok(s)

    @Test fun resinGrowsWithTime() {
        val s = state(at(2, 9))
        assertEquals(96, s.resinAt(at(2, 9)))
        assertEquals(96, s.resinAt(at(2, 9, 7)))
        assertEquals(97, s.resinAt(at(2, 9, 8)))
        assertEquals(200, s.resinAt(at(3, 9)))
        assertEquals(230, state(at(2, 9), resin = 230).resinAt(at(3, 9)))
    }

    @Test fun dailyIsCheckedOnceAtNight() {
        val b = GenshinBook(login, state(at(2, 9)))
        assertEquals(at(2, 21), next(b, at(2, 9)))
        val (told, news) = tick(b, at(2, 21), ok(state(at(2, 21))))
        assertEquals("원신 일퀘 2/4 했어요", news.single().title)
        assertEquals(at(3, 21), next(told, at(2, 21)))
        // 꺼져 있다 밤늦게 켜져도 그날 것은 확인한다
        assertTrue(next(b, at(2, 23))!! <= at(2, 23))
    }

    @Test fun dailySaysNothingWhenDoneAndRemindsReward() {
        val b = GenshinBook(login, state(at(2, 9)))
        assertTrue(tick(b, at(2, 21), ok(state(at(2, 21), 4, true))).second.isEmpty())
        assertEquals("원신 일퀘 보상을 안 받았어요", tick(b, at(2, 21), ok(state(at(2, 21), 4, false))).second.single().title)
    }

    @Test fun gameDayTurnsAtServerMorning() {
        assertEquals(1, GenshinAlerts.gameDay("os_asia", at(2, 4, 59)).dayOfMonth)
        assertEquals(2, GenshinAlerts.gameDay("os_asia", at(2, 5)).dayOfMonth)
        assertEquals(1, GenshinAlerts.gameDay("os_usa", at(2, 17, 59)).dayOfMonth)
        assertEquals(2, GenshinAlerts.gameDay("os_usa", at(2, 18)).dayOfMonth)
    }

    @Test fun transformerIsToldOnceThenAgainAfterUse() {
        val ready = at(2, 15)
        val b = GenshinBook(login, state(at(2, 9), transformer = ready))
        assertEquals(ready, next(b, at(2, 9)))
        val (told, news) = tick(b, ready, ok(state(ready, transformer = ready)))
        assertEquals(GenshinNews.TRANSFORMER, news.single().kind)
        assertEquals(at(2, 21), next(told, ready))
        assertTrue(tick(told, at(2, 21), ok(state(at(2, 21), 4, true, at(2, 21)))).second.isEmpty())
        val used = told.absorb(ok(state(at(2, 16), transformer = at(9, 14))))
        assertFalse(used.transformerTold)
        assertEquals(at(9, 14), next(used.copy(checkedDay = "2027-01-09"), at(9, 9)))
    }

    @Test fun roughTimeIsCheckedAgainInsteadOfTold() {
        val b = GenshinBook(login, state(at(2, 9), transformer = at(3, 9)))
        val (after, news) = tick(b.copy(checkedDay = "2027-01-02"), at(3, 9), ok(state(at(3, 9), transformer = at(3, 14))))
        assertTrue(news.isEmpty())
        assertEquals(at(3, 14), next(after, at(3, 9)))
    }

    @Test fun nightIsLeftToBriefingOrMorning() {
        val b = GenshinBook(login, state(at(2, 22), transformer = at(3, 2)), checkedDay = "2027-01-02")
        assertEquals(at(3, 21), next(b, at(2, 22)))
        assertTrue(tick(b, at(3, 21), ok(state(at(3, 21), 4, true, at(3, 21)))).second.isEmpty())
        val alone = all.copy(briefTells = false)
        assertEquals(at(3, 8), next(b, at(2, 22), alone))
        assertEquals(GenshinNews.TRANSFORMER, tick(b, at(3, 8), ok(state(at(3, 8), transformer = at(3, 8))), alone).second.single().kind)
    }

    @Test fun failureIsNeverCalledUndone() {
        var b = GenshinBook(login, state(at(2, 9), done = 0))
        var now = at(2, 21)
        repeat(3) {
            val (n, news) = tick(b, now, HoyoResult.Failed("x"))
            assertTrue(news.isEmpty())
            b = n
            assertTrue(next(b, now)!! > now, "바로 다시 깨어나 맴돌지 않는다")
            now = next(b, now)!!
        }
        assertEquals(at(3, 21), now)
    }

    @Test fun lostLoginIsToldOnceAndStops() {
        val b = GenshinBook(login, state(at(2, 9)))
        val (lost, news) = tick(b, at(2, 21), HoyoResult.LoginNeeded)
        assertEquals(GenshinNews.LOGIN, news.single().kind)
        assertNull(next(lost, at(2, 22)))
        assertFalse(lost.absorb(ok(state(at(2, 22)))).lost)
    }

    @Test fun quietWhenOffOrNotConnected() {
        assertNull(next(GenshinBook(), at(2, 9)))
        assertNull(next(GenshinBook(login, state(at(2, 9), transformer = at(2, 10))), at(2, 9), GenshinPrefs(false, 21, false, true)))
        assertNull(next(GenshinBook.connected(login, state(at(2, 9), transformer = at(2, 9))), at(2, 9), all.copy(daily = false)))
    }

    @Test fun briefText() {
        val now = at(2, 7, 30)
        assertNull(GenshinText.brief(GenshinBook(login), now, zone))
        assertEquals(GameBrief("원신", "원신 레진 96/200 · 21:22에 꽉 참", emptyList(), 0.48f), GenshinText.brief(GenshinBook(login, state(now, transformer = at(5, 1))), now, zone))
        val old = assertNotNull(GenshinText.brief(GenshinBook(login, state(at(1, 9), transformer = at(2, 1)), lost = true), now, zone))
        assertEquals("원신 레진 200/200 · 꽉 참", old.head)
        assertEquals(listOf("변환기 쓸 수 있음", "어제 9:00에 본 값 기준", GenshinText.LOST), old.lines)
    }

    @Test fun statusText() {
        val now = at(2, 20)
        fun status(b: GenshinBook) = GenshinText.status(b, now, zone).lines()
        assertEquals(listOf(GenshinText.OFF), status(GenshinBook()))
        assertEquals(listOf("레진 96/200 · 내일 9:52에 꽉 참", "일퀘 2/4 함", "변환기 2일쯤 뒤"), status(GenshinBook(login, state(now, transformer = at(4, 21)))))
        assertEquals("일퀘 4/4 함, 추가 보상은 안 받음", status(GenshinBook(login, state(now, 4)))[1])
        assertEquals("일퀘 오늘 것은 아직 못 봄", status(GenshinBook(login, state(at(1, 20))))[1])
    }

    @Test fun savesAndForgives() {
        val b = GenshinBook(login, state(at(2, 9)), transformerTold = true, checkedDay = "2027-01-02")
        assertEquals(b, GenshinBook.decode(b.encode()))
        assertEquals(GenshinBook(), GenshinBook.decode("깨진 글"))
    }
}
