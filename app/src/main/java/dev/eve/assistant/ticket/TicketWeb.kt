package dev.eve.assistant.ticket

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import eve.core.ticket.BusCheck
import eve.core.ticket.BusPage
import eve.core.ticket.PageProbe
import eve.core.ticket.PageShot
import eve.core.ticket.ProbeVerdict
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 마지막으로 연 페이지의 응답. 화면 글만으로는 막힌 것과 끊긴 것을 가를 수 없다. */
class PageStatus : WebViewClient() {
    var status: Int? = null
        private set
    var error: String? = null
        private set

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { status = null; error = null }
    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (request.isForMainFrame) status = response.statusCode
    }
    override fun onReceivedError(view: WebView, request: WebResourceRequest, e: WebResourceError) {
        if (request.isForMainFrame) error = e.description.toString()
    }
    /** 결제 앱 같은 다른 앱은 열지 않는다. */
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme !in setOf("http", "https")
}

/** 예매 사이트는 스크립트로 돌아간다. 브라우저 이름은 꾸미지 않고 그대로 쓴다. */
@SuppressLint("SetJavaScriptEnabled")
fun WebView.readyForTickets(client: PageStatus) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    webViewClient = client
}

/** 화면에 붙이지 않은 창을 열어 쓰고 닫는다. 폰을 쓰는 중이어도 보이지 않는다. */
suspend fun <T> withHiddenPage(context: Context, block: suspend (WebView, PageStatus) -> T): T = withContext(Dispatchers.Main) {
    val client = PageStatus()
    val web = WebView(context)
    try {
        web.readyForTickets(client)
        web.webChromeClient = Quiet
        web.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2200, View.MeasureSpec.EXACTLY))
        web.layout(0, 0, 1080, 2200)
        block(web, client)
    } finally {
        web.destroy()
    }
}

suspend fun WebView.eval(js: String): String? = withTimeoutOrNull(5_000) {
    suspendCancellableCoroutine { c -> evaluateJavascript(js) { if (c.isActive) c.resume(it) } }
}

suspend fun WebView.shot(): PageShot? = PageProbe.parse(eval(PageProbe.JS))

/** 버스타고에서 한 번 조회한다. 알람 수신기가 쓸 수 있는 시간(60초) 안에 끝난다. */
suspend fun checkBus(context: Context, from: String, to: String, date: LocalDate): BusCheck = withHiddenPage(context) { web, client ->
    web.loadUrl(BusPage.URL)
    val ready = withTimeoutOrNull(OPEN_MS) { while (web.eval(BusPage.READY) != "true") delay(POLL_MS); true }
    if (ready == null) {
        val blocked = PageProbe.judge(web.shot(), client.status, client.error) == ProbeVerdict.BLOCKED
        return@withHiddenPage if (blocked) BusCheck.Blocked else BusCheck.Failed("버스타고가 안 열림")
    }
    web.eval(BusPage.script(from, to, date))
    val result = withTimeoutOrNull(SEARCH_MS) {
        var r = web.eval(BusPage.RESULT)
        while (r == null || r == "null") { delay(POLL_MS); r = web.eval(BusPage.RESULT) }
        r
    }
    val check = BusPage.read(result, date)
    if (check is BusCheck.Failed && PageProbe.judge(web.shot(), client.status, client.error) == ProbeVerdict.BLOCKED) BusCheck.Blocked else check
}

private const val OPEN_MS = 15_000L
private const val SEARCH_MS = 28_000L
private const val POLL_MS = 400L

/** 보이지 않는 창이 폰 화면에 대화상자를 띄우지 않게 한다. */
private object Quiet : WebChromeClient() {
    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult): Boolean { result.confirm(); return true }
    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }
    override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult): Boolean { result.confirm(); return true }
}
