package eve.core.web

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class NaverSearchTest {
    private lateinit var server: MockWebServer
    private lateinit var naver: NaverSearch

    @BeforeTest fun up() {
        server = MockWebServer().also { it.start() }
        naver = NaverSearch(OkHttpClient(), "id1", "sec1", server.url("/v1/search").toString().trimEnd('/'))
    }

    @AfterTest fun down() = server.shutdown()

    @Test fun sendsHeadersAndQuery() = runTest {
        server.enqueue(MockResponse().setBody("""{"items":[]}"""))
        naver.search("강남 맛집", SearchKind.WEB)
        val req = server.takeRequest()
        assertTrue(req.path!!.startsWith("/v1/search/webkr.json?query=%EA%B0%95%EB%82%A8%20%EB%A7%9B%EC%A7%91&display=5"), req.path)
        assertEquals("id1", req.getHeader("X-Naver-Client-Id"))
        assertEquals("sec1", req.getHeader("X-Naver-Client-Secret"))
    }

    @Test fun parsesItems() = runTest {
        server.enqueue(MockResponse().setBody("""{"items":[{"title":"<b>강남</b> 맛집","description":"a &amp; b","link":"https://x"}]}"""))
        assertEquals(listOf(SearchHit("강남 맛집", "a & b", "https://x")), naver.search("q", SearchKind.WEB))
    }

    @Test fun localAddsAddress() = runTest {
        server.enqueue(MockResponse().setBody("""{"items":[{"title":"가게","description":"한식","link":"","address":"서울 강남구"}]}"""))
        assertEquals(SearchHit("가게", "한식 · 서울 강남구", ""), naver.search("q", SearchKind.LOCAL).single())
        assertTrue(server.takeRequest().path!!.startsWith("/v1/search/local.json"))
    }

    @Test fun mapsHttpErrors() = runTest {
        for ((code, msg) in listOf(401 to "검색 키 확인 필요", 429 to "검색 한도 초과", 500 to "검색 서버 오류")) {
            server.enqueue(MockResponse().setResponseCode(code))
            assertEquals(msg, assertFailsWith<WebSearchException> { naver.search("q", SearchKind.NEWS) }.message)
        }
    }

    @Test fun stripsTagsAndEntities() = assertEquals("A \"B\" <c> & 'd'", stripTags("<b>A</b> &quot;B&quot; &lt;c&gt; &amp; &#39;d&#39;"))

    @Test fun formatsHits() {
        assertEquals("검색 결과 없음", formatHits(emptyList()))
        assertEquals("1. 제목 — 요약\n   https://x", formatHits(listOf(SearchHit("제목", "요약", "https://x"))))
    }
}
