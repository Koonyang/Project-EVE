package dev.eve.assistant

import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import dev.eve.assistant.compare.CompareReports
import dev.eve.assistant.data.CompareStore
import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.ToolSpec
import eve.core.compare.CompareAsk
import eve.core.compare.CompareReport
import eve.core.compare.CompareResearch
import eve.core.compare.Side
import eve.core.compare.SitePrice
import eve.core.compare.Source
import eve.core.web.SearchHit
import eve.core.web.SearchKind
import eve.core.web.WebSearch
import eve.core.web.WebSearchException
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

fun compareReport(id: String, a: String = "버즈", b: String = "에어팟") = CompareReport(
    id, 1_700_000_000_000, true, emptyList(), Side(a, listOf(SitePrice(29_900, 1))), Side(b),
    listOf(Source(1, "버즈 가게", "https://a.kr/1")), "$a 쪽이 나아요.", false,
)

@RunWith(RobolectricTestRunner::class)
class CompareReportsTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val file = File(app.filesDir, "compare.enc")
    private val ask = CompareAsk("버즈", "에어팟", listOf("통화", "배터리"))
    private var researched = 0

    @Before fun setUp() {
        FakeKeyStore.install()
        app.settings.tavilyKey = "k"
        app.settings.baseUrl = "http://localhost/v1"; app.settings.apiKey = "k"; app.settings.model = "m"
    }

    private fun reports(search: (String) -> List<SearchHit>) = CompareReports(app, app.settings).also {
        it.research = {
            researched++
            CompareResearch(
                object : WebSearch { override suspend fun search(query: String, kind: SearchKind) = search(query) },
                { "" },
                object : ChatClient {
                    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
                        val n = if ("[1]" in messages.last().content.orEmpty()) 1 else 2
                        return ChatMessage("assistant", """{"prices":[{"text":"10,000원","source":$n,"quote":"판매가 10,000원"}]}""")
                    }
                },
                write = { r -> r.copy(conclusion = "버즈가 통화에 나아요.") }, now = { 1 }, id = { "r1" },
            )
        }
    }
    private fun good() = reports { q -> val n = q.substringBefore(' '); listOf(SearchHit(n, "판매가 10,000원", "https://${n.length}.kr")) }
    private fun notes() = nm.activeNotifications.filter { it.tag == "compare" }.map { it.notification }
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun queued() = WorkManager.getInstance(app).getWorkInfosForUniqueWork("compare_report").get().filter { !it.state.isFinished }

    @Test fun finishedReportIsSavedAndNotified() {
        val c = good()
        runBlocking { c.work(ask, 0) }
        assertEquals(listOf("r1"), c.store.book.value.reports.map { it.id })
        val n = notes().single()
        assertEquals("버즈 vs 에어팟" to "버즈가 통화에 나아요.", n.title() to n.text())
        assertEquals("비교 레포트가 나왔어요", n.publicVersion.title())
        assertNull(n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    @Test fun reportSurvivesRestartAndIsEncrypted() {
        CompareStore(app, app.settings).add(compareReport("x"))
        assertEquals(compareReport("x"), CompareStore(app, app.settings).get("x"))
        assertFalse("버즈" in file.readText())
    }

    /** 깨진 파일 때문에 영영 못 쓰게 되지 않는다. 깨진 것은 옆에 남긴다. */
    @Test fun brokenFileIsSetAside() {
        file.writeText("깨짐")
        val c = good()
        assertTrue(c.store.book.value.reports.isEmpty())
        runBlocking { c.work(ask, 0) }
        assertEquals(listOf("r1"), good().store.book.value.reports.map { it.id })
        val bad = java.io.File(file.parentFile, "compare.bad")
        assertEquals("깨짐", bad.readText())
        assertTrue(good().store.lost.value, "새로 만든 뒤에도 치워 둔 파일이 있다고 안다")
        val again = good().store
        again.replace(eve.core.compare.ReportBook(listOf(compareReport("back"))))
        assertEquals(false, again.lost.value)
        assertEquals(false, bad.exists())
    }

    @Test fun failureTellsWhy() {
        val c = reports { throw WebSearchException("이번 달 검색 한도를 다 썼어요") }
        runBlocking { c.work(ask, 0) }
        assertEquals("이번 달 검색 한도를 다 썼어요", notes().single().text())
        assertTrue(c.store.book.value.reports.isEmpty())
    }

    @Test fun unexpectedErrorIsToldToo() {
        runBlocking { reports { error("x") }.work(ask, 0) }
        assertEquals("비교를 못 끝냈어요", notes().single().title())
    }

    @Test fun cancelledWorkStaysQuiet() {
        assertFailsWith<CancellationException> { runBlocking { reports { throw CancellationException("멈춤") }.work(ask, 0) } }
        assertTrue(notes().isEmpty())
    }

    @Test fun noKeyDoesNotStart() {
        app.settings.tavilyKey = ""
        assertTrue(runBlocking { good().start(ask) }.startsWith("오류: 검색 키가 없음"))
        assertTrue(queued().isEmpty())
    }

    @Test fun secondRequestIsRefusedWhileRunning() {
        val c = good()
        assertEquals("버즈, 에어팟 비교를 시작했어요. 찾아보고 알려줄게요.", runBlocking { c.start(ask) })
        val first = queued().single().id
        assertTrue("아직 하는 중" in runBlocking { c.start(CompareAsk("다이슨", "샤오미")) })
        assertEquals(first, queued().single().id)
    }

    @Test fun givesUpAfterOneRestart() {
        runBlocking { good().work(ask, 2) }
        assertEquals(0, researched)
        assertEquals("비교를 못 끝냈어요", notes().single().title())
    }
}
