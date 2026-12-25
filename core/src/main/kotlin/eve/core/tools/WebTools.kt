package eve.core.tools

import eve.core.Action
import eve.core.web.SearchKind

private val HTTP_URL = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

internal val webTools = listOf<Tool<*>>(
    tool<Action.WebSearch>(
        "web_search", "인터넷에서 찾아 답한다(최신 정보·맛집·뉴스 등). 결과의 날짜를 보고 오래된 글은 믿지 않는다. 답할 때 출처 링크 하나를 붙인다",
        text("query", "검색어. 날씨·시세·행사처럼 때가 중요하면 날짜를 넣는다"),
        optText("kind", "web|news|blog|local, 기본 web. 가게·장소는 local"),
        lock = LockRule.ANYONE,
    ) {
        Action.WebSearch(str("query"), optStr("kind")?.lowercase()?.let { k ->
            SearchKind.entries.firstOrNull { it.wire == k } ?: bad("kind는 web|news|blog|local")
        } ?: SearchKind.WEB)
    },
    tool<Action.ReadPage>(
        "read_page", "웹페이지 본문을 읽는다. web_search 결과 링크를 더 자세히 볼 때",
        text("url", "http(s):// 주소"),
        lock = LockRule.ANYONE,
    ) { Action.ReadPage(str("url").also { require(HTTP_URL.matches(it)) { "url 형식 오류(http/https)" } }) },
)
