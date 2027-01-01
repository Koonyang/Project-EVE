package dev.eve.assistant

import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse

/** 메인 스레드에서 돌 일을 돌려 가며 조건이 될 때까지 기다린다. */
fun waitUntil(what: String, timeoutMs: Long = 10_000, ok: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (!ok()) {
        if (System.currentTimeMillis() > end) throw AssertionError("기다려도 안 됨: $what")
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        Thread.sleep(5)
    }
}

fun sse(body: String): MockResponse = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

/** [first]를 먼저 보내고 1초쯤 쉰 뒤 [rest]를 보내는 응답. 속도 제한이 요청을 받을 때도 걸려서, 첫 부분을 요청보다 크게 채운다. */
fun slowSse(first: String, rest: String): MockResponse {
    val size = 64 * 1024
    val pad = ":" + "x".repeat(size - first.toByteArray().size - 3) + "\n\n"
    return sse(pad + first + rest).throttleBody(size.toLong(), 1, TimeUnit.SECONDS)
}

/** 지금 떠 있는 빌레 카드의 글(버튼 포함). 머리글("빌레 · 제안")이 먼저다. 없으면 빈 목록. */
fun cardTexts(svc: android.content.Context): List<String> = cardViews(svc).map { it.text.toString() }

fun cardViews(svc: android.content.Context): List<android.widget.TextView> {
    fun texts(v: android.view.View): List<android.widget.TextView> = when (v) {
        is android.widget.TextView -> listOf(v)
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
    return org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowWindowManagerImpl>(
        svc.getSystemService(android.view.WindowManager::class.java)).views.flatMap(::texts)
}
