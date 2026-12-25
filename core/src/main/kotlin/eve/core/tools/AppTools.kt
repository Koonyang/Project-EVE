package eve.core.tools

import eve.core.Action

private val URL = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://\\S+$")

internal val appTools = listOf<Tool<*>>(
    tool<Action.OpenApp>(
        "open_app", "설치된 앱을 실행한다",
        text("name", "앱 이름"),
        lock = LockRule.APP, usage = { a, e -> e.copy(app = a.name) },
        confirm = { a, _ -> "앱 실행" to a.name },
    ) { Action.OpenApp(str("name")) },
    tool<Action.SearchInApp>(
        "search_in_app", "앱에서 검색 결과 화면을 바로 연다. 지원: 유튜브, 네이버, 구글, 플레이스토어, 네이버지도, 카카오맵",
        text("app", "앱 이름"),
        text("query", "검색어"),
        lock = LockRule.APP, usage = { a, e -> e.copy(app = a.app) },
        confirm = { a, _ -> "검색" to "${a.app}: ${a.query}" },
    ) { Action.SearchInApp(str("app"), str("query")) },
    tool<Action.OpenUrl>(
        "open_url", "웹 주소나 앱 링크를 연다",
        text("url", "scheme://로 시작하는 주소"),
        lock = LockRule.APP, usage = nameOnly,
        confirm = { a, _ -> "열기" to a.url },
    ) { Action.OpenUrl(str("url").also { require(URL.matches(it)) { "url 형식 오류" } }) },
)

internal val interpret = tool<Action.Interpret>(
    "interpret", "외국인과 번갈아 말하는 대화 통역 화면을 연다. 한 문장 번역만 원하면 쓰지 않는다",
    optText("language", "상대가 쓰는 언어: 영어|일본어|중국어. 말하지 않았으면 생략"),
    lock = LockRule.UNLOCK,
    confirm = { a, _ -> "통역" to (a.language ?: "대화 통역") },
) { Action.Interpret(optStr("language")) }
