package eve.core.web

import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** 안드로이드 메인 스레드에서 불려도 본문 읽기(소켓)는 다른 스레드에서 해야 한다. */
class OffCallerThreadTest {
    private val readers = Collections.synchronizedList(mutableListOf<String>())
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.proceed(chain.request())
        val body = r.body!!
        val src = object : ForwardingSource(body.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long { readers += Thread.currentThread().name; return super.read(sink, byteCount) }
        }.buffer()
        r.newBuilder().body(src.asResponseBody(body.contentType(), body.contentLength())).build()
    }.build()

    private fun onCaller(block: suspend () -> Unit) {
        val ex = Executors.newSingleThreadExecutor { Thread(it, "caller-main") }
        try { runBlocking(ex.asCoroutineDispatcher()) { block() } } finally { ex.shutdown() }
    }

    @Test fun pageReadOffCaller() {
        val server = MockWebServer().apply { start(); enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<p>hi</p>")) }
        onCaller { PageReader(http, isAllowed = { true }).read(server.url("/").toString()) }
        server.shutdown()
        assertTrue(readers.isNotEmpty() && readers.none { it.startsWith("caller-main") }, readers.toString())
    }

    @Test fun naverReadOffCaller() {
        val server = MockWebServer().apply { start(); enqueue(MockResponse().setBody("""{"items":[]}""")) }
        onCaller { NaverSearch(http, "a", "b", server.url("/v1/search").toString().trimEnd('/')).search("q", SearchKind.WEB) }
        server.shutdown()
        assertTrue(readers.isNotEmpty() && readers.none { it.startsWith("caller-main") }, readers.toString())
    }
}
