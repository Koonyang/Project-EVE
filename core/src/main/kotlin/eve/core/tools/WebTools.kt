package eve.core.tools

import eve.core.Action
import eve.core.web.SearchKind

private val HTTP_URL = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
private const val MAX_TARGET = 60
private const val MAX_FOCUS = 3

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
    tool<Action.CompareReport>(
        "compare_report", "두 가지를 인터넷에서 조사해 가격·별점·장단점을 표와 글로 정리한 레포트를 만든다. 사용자가 물건·서비스 둘의 이름을 모두 말하며 비교해 달라고 할 때만. 하나만 말했으면 쓰지 말고 무엇과 비교할지 물어봐. 상식으로 답할 비교에는 쓰지 마",
        text("a", "첫째 대상. 검색할 수 있는 온전한 이름"),
        text("b", "둘째 대상. 사용자가 말한 것만, 대신 고르지 마"),
        optText("focus", "특히 볼 것. 쉼표로 여럿, 3개까지"),
        flag("not_product", "요금제·여행지처럼 파는 물건이 아니라 가격표와 별점이 없으면 true"),
        lock = LockRule.ANYONE, usage = nameOnly,
    ) {
        fun target(k: String) = str(k).also { require(it.length <= MAX_TARGET) { "${k}가 너무 김(${MAX_TARGET}자까지)" } }
        val a = target("a")
        val b = target("b")
        require(!a.equals(b, ignoreCase = true)) { "서로 다른 두 대상이 필요" }
        val focus = optStr("focus")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct()?.take(MAX_FOCUS).orEmpty()
        Action.CompareReport(a, b, focus, !bool("not_product"))
    },
)
