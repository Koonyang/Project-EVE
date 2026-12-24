package eve.core.web

import eve.core.EveJson
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Test

class TavilySearchTest {
    private lateinit var server: MockWebServer
    private lateinit var search: TavilySearch

    @BeforeTest fun up() {
        server = MockWebServer().also { it.start() }
        search = TavilySearch(OkHttpClient(), "tvly-1", server.url("/").toString().trimEnd('/'))
    }

    @AfterTest fun down() = server.shutdown()

    private suspend fun sent(kind: SearchKind): JsonObject {
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        assertEquals(emptyList(), search.search("강남 맛집", kind))
        val r = server.takeRequest()
        assertEquals("/search", r.path)
        assertEquals("Bearer tvly-1", r.getHeader("Authorization"))
        return EveJson.parseToJsonElement(r.body.readUtf8()).jsonObject
    }

    @Test fun requestPerKind() = runTest {
        val web = sent(SearchKind.WEB)
        assertEquals("강남 맛집", web["query"]!!.jsonPrimitive.content)
        assertEquals("south korea", web["country"]!!.jsonPrimitive.content)
        assertEquals("basic", web["search_depth"]!!.jsonPrimitive.content)
        assertTrue("time_range" !in web && "include_domains" !in web)
        assertEquals("month", sent(SearchKind.NEWS)["time_range"]!!.jsonPrimitive.content)
        assertTrue(sent(SearchKind.BLOG)["include_domains"]!!.jsonArray.any { it.jsonPrimitive.content == "blog.naver.com" })
        assertEquals(web, sent(SearchKind.LOCAL))
    }

    @Test fun parsesWithDateAndShortSnippet() = runTest {
        val long = "가".repeat(1000)
        server.enqueue(MockResponse().setBody("""{"query":"q","results":[
            {"title":" 제목 ","url":"https://x","content":"a\n\n b","score":0.9,"published_date":"Tue, 11 Mar 2025 17:00:00 GMT"},
            {"title":"둘","url":"https://y","content":"$long","published_date":null},
            {"url":"https://z","published_date":"어제"}]}"""))
        val hits = search.search("q", SearchKind.WEB)
        assertEquals(SearchHit("제목", "2025-03-11 · a b", "https://x"), hits[0])
        assertEquals(400, hits[1].snippet.length)
        assertEquals(SearchHit("", "", "https://z"), hits[2])
    }

    @Test fun errors() = runTest {
        for ((code, msg) in listOf(401 to "검색 키 확인 필요", 432 to "이번 달 검색 한도를 다 썼어요", 433 to "이번 달 검색 한도를 다 썼어요",
            429 to "검색이 잠깐 막혔어요. 조금 뒤에 다시 해 주세요", 500 to "검색 서버 오류")) {
            server.enqueue(MockResponse().setResponseCode(code))
            assertEquals(msg, assertFailsWith<WebSearchException> { search.search("q", SearchKind.WEB) }.message)
        }
        server.enqueue(MockResponse().setBody("<html>"))
        assertEquals("검색 결과를 읽지 못했어요", assertFailsWith<WebSearchException> { search.search("q", SearchKind.WEB) }.message)
    }

    @Test fun formatsHits() {
        assertEquals("검색 결과 없음", formatHits(emptyList()))
        assertEquals("1. 제목 — 요약\n   https://x", formatHits(listOf(SearchHit("제목", "요약", "https://x"))))
    }
}
