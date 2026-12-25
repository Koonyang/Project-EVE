package dev.eve.assistant.exec

import dev.eve.assistant.data.SecureSettings
import eve.core.Action
import eve.core.searchUrl
import eve.core.web.PageReader
import eve.core.web.TavilySearch
import eve.core.web.WebSearchException
import eve.core.web.formatHits
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** 웹 검색과 본문 읽기. */
class WebHandler(private val launcher: Launcher, private val settings: SecureSettings) {
    suspend fun run(action: Action.Web): String = when (action) {
        is Action.WebSearch -> search(action)
        is Action.ReadPage -> pageReader.read(action.url)
    }

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
    private val pageReader by lazy { PageReader(http) }

    /** 키가 있으면 직접 찾고, 없으면 네이버 검색 화면을 연다. */
    private suspend fun search(a: Action.WebSearch): String {
        if (settings.tavilyKey.isBlank()) {
            val opened = searchUrl("네이버", a.query)?.let { launcher.view(it) == null } ?: false
            return (if (opened) "네이버 검색 화면을 열었어. " else "") + "설정 > 웹 검색에서 Tavily 키를 넣으면 내가 직접 찾아줄 수 있어"
        }
        return try {
            formatHits(TavilySearch(http, settings.tavilyKey).search(a.query, a.kind))
        } catch (e: WebSearchException) {
            e.message ?: "검색 실패"
        }
    }
}
