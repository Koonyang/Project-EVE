package eve.core.web

import eve.core.EveJson
import java.io.IOException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val DISPLAY = 5

/** 네이버 검색 API(developers.naver.com). 상위 5개. */
class NaverSearch(
    private val http: OkHttpClient,
    private val id: String,
    private val secret: String,
    private val base: String = "https://openapi.naver.com/v1/search",
) : WebSearch {
    override suspend fun search(query: String, kind: SearchKind): List<SearchHit> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { searchNow(query, kind) }

    private suspend fun searchNow(query: String, kind: SearchKind): List<SearchHit> {
        val url = "$base/${kind.naverPath}.json".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("display", DISPLAY.toString())
            .build()
        val req = Request.Builder().url(url)
            .header("X-Naver-Client-Id", id)
            .header("X-Naver-Client-Secret", secret)
            .header("User-Agent", WEB_UA)
            .build()
        val body = try {
            http.newCall(req).await().use { r ->
                when {
                    r.code == 401 || r.code == 403 -> throw WebSearchException("검색 키 확인 필요")
                    r.code == 429 -> throw WebSearchException("검색 한도 초과")
                    !r.isSuccessful -> throw WebSearchException("검색 서버 오류")
                }
                r.body?.string().orEmpty()
            }
        } catch (e: IOException) {
            throw WebSearchException("검색 서버에 연결하지 못했어요")
        }
        return parse(body, kind)
    }

    private fun parse(body: String, kind: SearchKind): List<SearchHit> {
        val items = runCatching { EveJson.parseToJsonElement(body).jsonObject["items"]?.jsonArray }.getOrNull()
            ?: throw WebSearchException("검색 결과를 읽지 못했어요")
        return items.take(DISPLAY).map { el ->
            val o = el.jsonObject
            fun f(k: String) = (o[k] as? JsonPrimitive)?.content?.let(::stripTags).orEmpty()
            val snippet = if (kind == SearchKind.LOCAL) listOf(f("description"), f("address")).filter { it.isNotBlank() }.joinToString(" · ")
            else f("description")
            SearchHit(f("title"), snippet, f("link"))
        }
    }
}
