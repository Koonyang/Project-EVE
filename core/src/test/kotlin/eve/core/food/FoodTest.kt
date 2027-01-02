package eve.core.food

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class FoodTest {
    private val today = LocalDate.of(2027, 1, 2)
    private val both = FoodMart.DEFAULT
    private fun m(name: String, score: Double, sale: String, cost: Int? = null, parts: String = sale, until: String? = "2027-01-03", easy: Boolean = false, miss: List<String> = emptyList()) =
        Menu(name, "일품", score, cost, false, until, easy, sale.split(","), miss, parts)
    private val data = FoodData(1, "2027-01-02T10:07:16+09:00", mapOf(
        "emart24" to MartMenus("이마트24", listOf(m("부대찌개", 44.0, "햄,김치", 2510), m("햄볶음", 43.0, "햄", 1500), m("김치찌개", 42.0, "김치,돼지고기", 6460), m("두부김치", 39.0, "두부", 1980, easy = true))),
        "topmart" to MartMenus("탑마트", listOf(m("떡볶이", 40.0, "떡,어묵"), m("새우죽", 30.0, "쌀", parts = "쌀, 칵테일 새우 10g"))),
        "cu" to MartMenus("CU"),
    ))
    private fun names(ask: FoodAsk = FoodAsk(), recent: Set<String> = emptySet(), day: LocalDate = today, marts: Set<FoodMart> = both) =
        FoodPick.pick(data, marts, ask, recent, day).map { it.menu.name }

    @Test fun everyMartGetsAPlaceAndMainsDiffer() = assertEquals(listOf("부대찌개", "김치찌개", "떡볶이"), names())

    @Test fun avoidLooksAtMinorIngredientsToo() {
        assertTrue("새우죽" in names(FoodAsk(want = listOf("쌀"))))
        assertEquals(emptyList(), names(FoodAsk(avoid = listOf("새우"), want = listOf("쌀"))))
        assertEquals(listOf("부대찌개", "떡볶이", "햄볶음").sorted(), names(FoodAsk(avoid = listOf("돼지 고기", "두부", "새우"))).sorted())
    }

    @Test fun stepsCountForAvoidButNotForWant() {
        val d = FoodData(1, null, mapOf("topmart" to MartMenus("탑마트", listOf(m("떡볶이", 9.0, "떡", parts = "떡, 어묵 / 설탕과 땅콩을 넣어요."), m("어묵탕", 8.0, "어묵")))))
        fun got(a: FoodAsk) = FoodPick.pick(d, both, a, emptySet(), today).map { it.menu.name }
        assertEquals(listOf("어묵탕"), got(FoodAsk(want = listOf("탕"))))
        assertEquals(listOf("어묵탕"), got(FoodAsk(avoid = listOf("땅콩"))))
    }

    @Test fun cheapSortsByKnownPrice() = assertEquals(listOf("햄볶음", "두부김치", "부대찌개"), names(FoodAsk(cheap = true)))

    @Test fun cheapPutsMealsBeforeSides() {
        val d = FoodData(1, null, mapOf("topmart" to MartMenus("탑마트", listOf(m("두부샐러드", 9.0, "두부", 190).copy(cat = "반찬"), m("어묵탕", 8.0, "어묵", 1110, miss = listOf("무", "파", "쑥갓", "다시마", "곤약"))))))
        val got = FoodPick.pick(d, both, FoodAsk(cheap = true), emptySet(), today)
        assertEquals(listOf("어묵탕", "두부샐러드"), got.map { it.menu.name })
        val text = FoodText.write(d, both, got, today)
        assertTrue("두부샐러드(반찬) ·" in text && "따로 살 것 무, 파, 쑥갓, 다시마 외 1개" in text, text)
    }

    @Test fun easyOnly() = assertEquals(listOf("두부김치"), names(FoodAsk(easy = true)))

    @Test fun recentGoesBackButIsNotLost() {
        assertEquals(listOf("햄볶음", "두부김치", "새우죽").sorted(), names(recent = setOf("부대찌개", "김치찌개", "떡볶이")).sorted())
        assertEquals(listOf("두부김치"), names(FoodAsk(easy = true), recent = setOf("두부김치")))
    }

    @Test fun endedSalesAreGone() {
        assertEquals(emptyList(), names(day = today.plusDays(2)))
        assertEquals("할인 정보가 없어서 고를 메뉴가 없음\n참고: 탑마트, 이마트24: 지금 할인 정보 없음", FoodText.write(data, both, emptyList(), today.plusDays(2)))
    }

    @Test fun writesOnlyWhatIsKnown() {
        val marts = both + FoodMart.CU
        assertEquals(
            "오늘 할인으로 고른 메뉴\n부대찌개 · 주재료값 한 끼 약 2,510원 · 이마트24 햄, 김치 할인\n김치찌개 · 주재료값 한 끼 약 6,460원 · 이마트24 김치, 돼지고기 할인\n떡볶이 · 탑마트 떡, 어묵 할인\n" +
                "참고: 이마트24 가격은 1+1 같은 행사대로 여러 개 샀을 때 기준\n참고: 가격이 없는 메뉴는 전단만으로 한 끼 값을 알 수 없음\n참고: CU: 지금 할인 정보 없음",
            FoodText.write(data, marts, FoodPick.pick(data, marts, FoodAsk(), emptySet(), today), today))
        val one = FoodText.write(data, both, listOf(Pick(FoodMart.TOPMART, m("만둣국", 1.0, "떡", 900, miss = listOf("만두")).copy(est = true))), today.plusDays(3))
        assertTrue("만둣국 · 주재료값 한 끼 약 900원(추정) · 탑마트 떡 할인 · 따로 살 것 만두" in one, one)
        assertTrue("1월 2일 것" in one, one)
        assertTrue(FoodText.write(data, both, emptyList(), today).startsWith("조건에 맞는 메뉴가 없음"))
    }

    @Test fun remembersAWeek() {
        val s = FoodRecent.add(FoodRecent.add(null, listOf("떡볶이"), today), listOf("김치찌개"), today.plusDays(3))
        assertEquals(setOf("떡볶이", "김치찌개"), FoodRecent.decode(s, today.plusDays(3)).keys)
        assertEquals(setOf("김치찌개"), FoodRecent.decode(s, today.plusDays(7)).keys)
        assertEquals(emptySet(), FoodRecent.decode("망가진 값", today).keys)
    }

    @Test fun readsTheFileAndRefusesOthers() = runBlocking {
        val web = MockWebServer().apply { start() }
        val food = Martestro(OkHttpClient(), web.url("/v.json").toString())
        web.enqueue(MockResponse().setBody("""{"version":1,"updated":null,"marts":{"topmart":{"name":"탑마트","menus":[{"name":"떡볶이","cat":"일품","score":40,"cost":null,"est":false,"until":"2027-01-03","easy":false,"sale":["떡"],"miss":[],"parts":"떡","new":1}]}}}"""))
        assertEquals("떡볶이", food.load()?.marts?.get("topmart")?.menus?.single()?.name)
        web.enqueue(MockResponse().setBody("""{"version":2,"marts":{}}""")); assertNull(food.load())
        web.enqueue(MockResponse().setBody("<html>")); assertNull(food.load())
        web.enqueue(MockResponse().setResponseCode(404)); assertNull(food.load())
        web.shutdown()
        assertNull(food.load())
    }
}
