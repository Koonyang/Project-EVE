package dev.eve.assistant

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.game.Silver
import dev.eve.assistant.game.SilverWatch
import eve.core.game.SilverGauge
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/** 실버 팰리스를 하는 동안만 찍고, 다 쓰면 멈추고, 사진을 남기지 않는지. */
@RunWith(RobolectricTestRunner::class)
class SilverWatchTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private val silver = Silver(app)
    private val shots = mutableListOf<Bitmap>()
    private var screen = listOf("96/240")
    private val watch = SilverWatch(svc, silver,
        shoot = { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).also { shots += it } }, read = { screen })
    private val game = "com.example.silver"

    @Before fun setUp() {
        install(game, "실버 팰리스"); install("com.example.other", "다른 게임")
        app.settings.run { silverWatchEnabled = true; silverEnergy = null; silverFree = null; silverPackage = null }
    }
    @After fun tearDown() { watch.stop(); app.settings.run { silverWatchEnabled = false; silverEnergy = null; silverFree = null } }

    private fun install(pkg: String, label: String) = shadowOf(app.packageManager).installPackage(PackageInfo().apply {
        packageName = pkg
        applicationInfo = ApplicationInfo().apply { packageName = pkg; name = label; nonLocalizedLabel = label }
    })
    private fun pass(sec: Long) = ShadowLooper.idleMainLooper(sec, TimeUnit.SECONDS)

    @Test fun readsWhilePlayingAndStopsWhenSpent() {
        watch.onWindow(game)
        pass(11)
        assertEquals(96, silver.state.value[SilverGauge.ENERGY]?.amount)
        assertEquals(game, app.settings.silverPackage)
        assertTrue(shots.single().isRecycled)
        pass(5)
        assertEquals(2, shots.size)
        screen = listOf("12/240")
        pass(600)
        assertTrue(shots.size > 100, "자유 일정표가 남아 계속 본다")
        assertEquals(12, silver.state.value[SilverGauge.ENERGY]?.amount)
        screen = emptyList(); pass(10)
        assertTrue("12/240" in silver.log.value!!, "읽은 기록을 안 보임으로 덮지 않는다")
        val before = shots.size
        screen = listOf("20/300"); pass(7)
        assertEquals(before + 2, shots.size, "낮으면 1초 뒤 확인하고 멈춘다")
        assertEquals(20, silver.state.value[SilverGauge.FREE]?.amount)
        watch.onWindow(game); pass(60)
        assertEquals(before + 2, shots.size, "같은 판에서는 다시 찍지 않는다")
        watch.onWindow("com.example.other"); watch.onWindow(game); pass(10)
        assertEquals(before + 3, shots.size)
    }

    @Test fun neverShootsOtherAppsOrWhenOff() {
        watch.onWindow("com.example.other"); pass(120)
        app.settings.silverWatchEnabled = false
        watch.onWindow(game); pass(120)
        assertTrue(shots.isEmpty())
        app.settings.silverWatchEnabled = true
        watch.onWindow(game); pass(11)
        watch.onWindow("com.example.other"); pass(300)
        assertEquals(1, shots.size)
    }

    @Test fun notificationShadeKeepsSessionAndDarkScreenSkips() {
        watch.onWindow(game)
        watch.onWindow("com.android.systemui")
        pass(11)
        assertEquals(1, shots.size)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        pass(120)
        assertEquals(1, shots.size)
    }

    @Test fun unreadableScreenKeepsOldValueAndSaysWhy() {
        screen = listOf("3/5")
        watch.onWindow(game); pass(11)
        assertTrue(silver.state.value.isEmpty())
        assertTrue("3/5" in silver.log.value!!)
        assertTrue(silver.fix(20, 150).endsWith("에 꽉 참"))
        assertEquals(20, Silver(app).state.value[SilverGauge.ENERGY]?.amount)
        assertEquals(150, Silver(app).state.value[SilverGauge.FREE]?.amount)
    }
}
