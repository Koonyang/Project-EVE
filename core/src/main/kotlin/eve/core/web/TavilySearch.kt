package eve.core.web

import eve.core.EveJson
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val RESULTS = 5
private const val MAX_SNIPPET = 400
private val BLOGS = listOf("blog.naver.com", "m.blog.naver.com", "tistory.com", "brunch.co.kr")

/** Tavily 검색(tavily.com). 결과를 AI에 넣어도 되는 검색 서비스. 한 번에 1크레딧. */
class TavilySearch(
    private val http: OkHttpClient,
    private val key: String,
    private val base: String = "https://api.tavily.com",
) : WebSearch {
    @Serializable private data class Reply(val results: List<Item>)
    @Serializable private data class Item(
        val title: String? = null,
        val url: String? = null,
        val content: String? = null,
        @SerialName("published_date") val published: String? = null,
    )

    override suspend fun search(query: String, kind: SearchKind): List<SearchHit> = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("query", query)
            put("max_results", RESULTS)
            put("search_depth", "basic")
            put("country", "south korea")
            put("include_published_date", true)
            if (kind == SearchKind.NEWS) put("time_range", "month")
            if (kind == SearchKind.BLOG) put("include_domains", buildJsonArray { BLOGS.forEach { add(JsonPrimitive(it)) } })
        }.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("$base/search").header("Authorization", "Bearer $key").post(body).build()
        val text = try {
            http.newCall(req).await().use { r ->
                when {
                    r.code == 401 || r.code == 403 -> throw WebSearchException("검색 키 확인 필요")
                    r.code == 432 || r.code == 433 -> throw WebSearchException("이번 달 검색 한도를 다 썼어요")
                    r.code == 429 -> throw WebSearchException("검색이 잠깐 막혔어요. 조금 뒤에 다시 해 주세요")
                    !r.isSuccessful -> throw WebSearchException("검색 서버 오류")
                }
                r.body?.string().orEmpty()
            }
        } catch (e: IOException) {
            throw WebSearchException("검색 서버에 연결하지 못했어요")
        }
        val items = runCatching { EveJson.decodeFromString(Reply.serializer(), text).results }.getOrNull()
            ?: throw WebSearchException("검색 결과를 읽지 못했어요")
        items.take(RESULTS).map(::toHit)
    }

    private fun toHit(i: Item): SearchHit {
        val body = i.content.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_SNIPPET)
        return SearchHit(i.title.orEmpty().trim(), listOfNotNull(day(i.published), body.ifEmpty { null }).joinToString(" · "), i.url.orEmpty())
    }

    /** "Tue, 11 Mar 2025 17:00:00 GMT" → "2025-03-11". 다른 형식이면 뺀다. */
    private fun day(s: String?): String? = s?.let {
        runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate().toString() }.getOrNull()
    }
}
