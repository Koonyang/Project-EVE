package dev.eve.assistant

import android.app.NotificationManager
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.ride.RideService
import eve.core.ride.RideLeg
import eve.core.ride.RidePlan
import eve.core.ride.RideSave
import eve.core.ride.RideStop
import eve.core.travel.GeoPoint
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class RideServiceTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val nm = app.getSystemService(NotificationManager::class.java)
    private var svc: ServiceController<RideService>? = null
    private var km = 0.0
    private val old = RideService.locate
    private val plan = RidePlan("강남역", GeoPoint(37.09, 127.0),
        listOf(RideLeg("수도권2호선", true, (0..10).map { RideStop(if (it == 10) "강남" else "역$it", GeoPoint(37.0 + it * 0.009, 127.0)) }, 1_200)), 22)

    @Before fun setUp() {
        RideService.locate = { Location("fused").apply { latitude = 37.0 + km * 0.009; longitude = 127.0; accuracy = 50f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() } }
        app.settings.rideSave = RideSave(plan, System.currentTimeMillis())
    }
    @After fun tearDown() { RideService.locate = old; svc?.destroy() }

    private fun start() = Robolectric.buildService(RideService::class.java, Intent(app, RideService::class.java)).create().startCommand(0, 1).also { svc = it; pass(1) }
    private fun pass(sec: Long) = ShadowLooper.idleMainLooper(sec, TimeUnit.SECONDS)
    private fun note(id: Int) = nm.activeNotifications.firstOrNull { it.id == id }?.notification
    private fun title(id: Int) = note(id)?.extras?.getString("android.title")

    @Test fun showsProgressWakesAndCleansUp() {
        val s = start().get()
        assertEquals("강남역까지 10정거장", RideService.progress.value)
        km = 5.0; pass(100)
        assertEquals("강남역까지 5정거장", title(RideService.ID))
        assertNull(note(RideService.ALERT_ID))
        km = 9.1; pass(100)
        assertEquals("곧 강남이에요. 내릴 준비 하세요.", title(RideService.ALERT_ID))
        assertFalse("강남" in note(RideService.ALERT_ID)!!.publicVersion.extras.getString("android.title")!!)
        km = 9.9; pass(20)
        assertEquals("강남이에요. 지금 내리세요!", title(RideService.ALERT_ID))
        s.onStartCommand(shadowOf(note(RideService.ALERT_ID)!!.actions.single().actionIntent).savedIntent, 0, 2)
        assertTrue(shadowOf(s).isStoppedBySelf)
        svc!!.destroy(); svc = null
        assertNull(app.settings.rideSave)
        assertNull(RideService.progress.value)
        assertEquals("0,10", app.settings.rideCount)
    }

    @Test fun nothingToResumeJustStops() {
        app.settings.rideSave = null
        assertTrue(shadowOf(start().get()).isStoppedBySelf)
    }

    @Test fun oldRidesAreForgotten() {
        app.rides.forgetOld()
        assertNotNull(app.settings.rideSave)
        app.settings.rideSave = RideSave(plan, System.currentTimeMillis() - 7 * 3_600_000L)
        app.rides.forgetOld()
        assertNull(app.settings.rideSave)
    }
}
