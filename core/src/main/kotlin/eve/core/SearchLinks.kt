package eve.core

import java.net.URLEncoder

private val SEARCH_TEMPLATES: List<Pair<Set<String>, String>> = listOf(
    setOf("유튜브", "youtube") to "https://www.youtube.com/results?search_query=%s",
    setOf("네이버", "naver") to "https://m.search.naver.com/search.naver?query=%s",
    setOf("구글", "google") to "https://www.google.com/search?q=%s",
    setOf("플레이스토어", "playstore", "플레이스토아", "googleplay", "구글플레이") to "market://search?q=%s",
    setOf("네이버지도", "navermap", "naver지도") to "nmap://search?query=%s&appname=dev.eve.assistant",
    setOf("카카오맵", "kakaomap", "카카오지도") to "kakaomap://search?q=%s",
)

fun searchUrl(app: String, query: String): String? {
    val key = app.lowercase().filterNot { it.isWhitespace() }
    val template = SEARCH_TEMPLATES.firstOrNull { key in it.first }?.second ?: return null
    return template.replace("%s", URLEncoder.encode(query.trim(), Charsets.UTF_8))
}
