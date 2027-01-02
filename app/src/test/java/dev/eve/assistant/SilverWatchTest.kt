package dev.eve.assistant

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.game.Silver
import dev.eve.assistant.game.SilverWatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
        app.settings.run { silverWatchEnabled = true; silverEnergy = null; silverPackage = null }
    }
    @After fun tearDown() { watch.stop(); app.settings.run { silverWatchEnabled = false; silverEnergy = null } }

    private fun install(pkg: String, label: String) = shadowOf(app.packageManager).installPackage(PackageInfo().apply {
        packageName = pkg
        applicationInfo = ApplicationInfo().apply { packageName = pkg; name = label; nonLocalizedLabel = label }
    })
    private fun pass(sec: Long) = ShadowLooper.idleMainLooper(sec, TimeUnit.SECONDS)

    @Test fun readsWhilePlayingAndStopsWhenSpent() {
        watch.onWindow(game)
        pass(11)
        assertEquals(96, silver.state.value?.energy)
        assertEquals(game, app.settings.silverPackage)
        assertTrue(shots.single().isRecycled)
        pass(5)
        assertEquals(2, shots.size)
        screen = emptyList(); pass(5)
        assertEquals(3, shots.size)
        assertTrue("96/240" in silver.log.value!!, "읽은 기록을 안 보임으로 덮지 않는다")
        screen = listOf("59/240"); pass(7)
        assertEquals(5, shots.size, "낮으면 1초 뒤 확인하고 멈춘다")
        assertEquals(59, silver.state.value?.energy)
        watch.onWindow(game); pass(60)
        assertEquals(5, shots.size, "같은 판에서는 다시 찍지 않는다")
        watch.onWindow("com.example.other"); watch.onWindow(game); pass(10)
        assertEquals(6, shots.size)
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
        assertNull(silver.state.value)
        assertTrue("3/5" in silver.log.value!!)
        assertTrue(silver.fix(20).endsWith("에 꽉 참"))
        assertEquals(20, Silver(app).state.value?.energy)
    }
}
