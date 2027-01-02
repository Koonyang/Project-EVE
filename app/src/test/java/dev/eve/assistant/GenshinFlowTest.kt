package dev.eve.assistant

import android.app.AlarmManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.game.Genshin
import eve.core.game.GenshinText
import eve.core.game.HoyoLab
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** HoYoLAB에 연결하고, 정한 때에 확인해 카드로 알리고, 끊으면 다 지우는지. */
@RunWith(RobolectricTestRunner::class)
class GenshinFlowTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private val web = MockWebServer()
    private val day = LocalDate.of(2027, 1, 2)
    private var clock: LocalDateTime = day.atTime(19, 0)
    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private var daily = """{"retcode":0,"data":{"current_resin":96,"max_resin":200,"resin_recovery_time":"49920","finished_task_num":2,"total_task_num":4,"is_extra_task_reward_received":false}}"""
    private lateinit var g: Genshin
    private val cookies = "cookie_token_v2=SECRETTOKEN; ltoken_v2=LTOKENVALUE; ltuid_v2=77; ltmid_v2=M"

    @Before fun setUp() {
        FakeKeyStore.install()
        VilleCards.attach(svc)
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody(
                if ("getGameRecordCard" in request.path!!) """{"retcode":0,"data":{"list":[{"game_id":2,"game_role_id":"812345678","region":"os_asia","level":60}]}}""" else daily)
        }
        web.start()
        val base = web.url("").toString().trimEnd('/')
        app.settings.run { genshin = null; genshinDaily = true; genshinDailyHour = 21; genshinTransformer = true }
        g = Genshin(app, { ms(clock) }, HoyoLab(OkHttpClient(), base, base) { ms(clock) })
    }

    @After fun tearDown() { app.settings.genshin = null; VilleCards.detach(svc); web.shutdown() }

    /** 메인 스레드를 막지 않고 끝까지 돌린다. */
    private fun <T> run(block: suspend () -> T): T {
        var out: Result<T>? = null
        Thread { out = runCatching { runBlocking { block() } } }.start()
        waitUntil("끝남") { out != null }
        return out!!.getOrThrow()
    }
    private fun alarm() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .filter { shadowOf(it.operation).savedIntent.component?.className?.endsWith("GenshinReceiver") == true }.map { it.triggerAtMs }

    @Test fun connectsAndTellsUnfinishedDailyOnce() {
        assertNull(run { g.connect(cookies) })
        assertEquals(listOf(ms(day.atTime(21, 0))), alarm())
        val asked = web.requestCount
        run { g.tick() }
        assertEquals(asked, web.requestCount, "때가 아니면 묻지 않는다")
        clock = day.atTime(21, 0)
        run { g.tick() }
        waitUntil("카드") { cardTexts(svc).any { "일퀘 2/4" in it } }
        assertEquals(listOf(ms(day.plusDays(1).atTime(21, 0))), alarm())
        run { g.tick() }
        assertEquals(asked + 1, web.requestCount)
    }

    @Test fun onlyNeededLoginIsKeptAndEncrypted() {
        run { g.connect(cookies) }
        assertTrue("SECRETTOKEN" !in assertNotNull(app.settings.genshin))
        val dir = java.io.File(app.applicationInfo.dataDir, "shared_prefs")
        waitUntil("저장") { dir.listFiles().orEmpty().any { "\"genshin\"" in it.readText() } }
        assertTrue(dir.listFiles().orEmpty().none { "LTOKENVALUE" in it.readText() })
        assertTrue("LTOKENVALUE" !in run { g.answer() })
        run { g.disconnect() }
        assertNull(app.settings.genshin)
        assertTrue(alarm().isEmpty())
        assertEquals(GenshinText.OFF, run { g.answer() })
    }

    @Test fun lostLoginKeepsLastValueAndAsksOnce() {
        run { g.connect(cookies) }
        daily = """{"data":null,"message":"Please login","retcode":10001}"""
        clock = day.atTime(21, 0)
        run { g.tick() }
        waitUntil("카드") { cardTexts(svc).any { "다시 로그인" in it } }
        assertTrue(alarm().isEmpty())
        val said = run { g.answer() }
        assertTrue(said.startsWith("레진 111/200") && GenshinText.LOST in said, said)
    }

    @Test fun failedConnectSavesNothing() {
        daily = """{"data":null,"message":"","retcode":10102}"""
        assertTrue("실시간 메모" in assertNotNull(run { g.connect(cookies) }))
        assertNull(app.settings.genshin)
        assertTrue("로그인" in assertNotNull(run { g.connect("mi18nLang=ko-kr") }))
    }

    @Test fun alarmReachesReceiver() {
        // 매니페스트에 적혀 있는지
        val i = Intent(app, dev.eve.assistant.game.GenshinReceiver::class.java)
        assertEquals(1, app.packageManager.queryBroadcastReceivers(i, 0).size)
    }
}
