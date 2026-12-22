package eve.core.web

import java.io.IOException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

/** 웹 요청에 쓰는 일반 클라이언트 이름(개인정보 없음). */
const val WEB_UA = "Mozilla/5.0 (Android) EVE"

enum class SearchKind(val wire: String, val naverPath: String) {
    WEB("web", "webkr"), NEWS("news", "news"), BLOG("blog", "blog"), LOCAL("local", "local"),
}

data class SearchHit(val title: String, val snippet: String, val link: String)

/** 사용자에게 그대로 보여 줄 수 있는 짧은 이유를 담는다. */
class WebSearchException(message: String) : Exception(message)

/** 검색 소스. 네이버 말고 다른 소스를 붙일 때 이걸 구현한다. */
interface WebSearch {
    suspend fun search(query: String, kind: SearchKind): List<SearchHit>
}

private val TAG = Regex("<[^>]*>")

fun stripTags(s: String): String = s.replace(TAG, "")
    .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'").replace("&apos;", "'")
    .replace("&nbsp;", " ").replace("&amp;", "&").trim()

fun formatHits(hits: List<SearchHit>): String =
    if (hits.isEmpty()) "검색 결과 없음"
    else hits.mapIndexed { i, h ->
        "${i + 1}. ${h.title}" + (if (h.snippet.isNotBlank()) " — ${h.snippet}" else "") + (if (h.link.isNotBlank()) "\n   ${h.link}" else "")
    }.joinToString("\n")

/** 코루틴이 취소되면 요청도 끊는다. 반환된 응답은 호출한 쪽이 닫는다. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWith(Result.failure(e)) }
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resumeWith(Result.success(response)) else response.close()
        }
    })
}
