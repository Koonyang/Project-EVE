package dev.eve.assistant.ride

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import dev.eve.assistant.travel.DepartureNotices
import dev.eve.assistant.travel.currentFix
import dev.eve.assistant.voice.Speaker
import dev.eve.assistant.voice.speakAndWait
import eve.core.ride.RideAlert
import eve.core.ride.RideFix
import eve.core.ride.RidePlan
import eve.core.ride.RideSave
import eve.core.ride.RideText
import eve.core.ride.RideTracker
import eve.core.ride.StationCounter
import eve.core.travel.GeoPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "Ride"

/** 타고 가는 동안 위치와 흔들림을 보다가 내릴 곳에서 깨운다. 언제인지는 [RideTracker]가 정한다. 위치는 남기지 않는다. */
class RideService : Service() {
    private val app get() = applicationContext as EveApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var ring: Job? = null
    private var tracker: RideTracker? = null
    private var counter = StationCounter()
    private var wake: PowerManager.WakeLock? = null
    private var speaker: Speaker? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == AWAKE) {
            awake()
            if (job != null) return START_STICKY
            stopSelf()
            return START_NOT_STICKY
        }
        val save = app.settings.rideSave ?: run { stopSelf(); return START_NOT_STICKY }
        try {
            startForeground(ID, ongoing(save.plan, RideText.progress(save.plan, save.plan.stops.takeIf { it > 0 }, false)), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: RuntimeException) { // 위치 권한이 없거나 뒤에서 켤 수 없는 때
            Log.w(TAG, "foreground: ${e.javaClass.simpleName}")
            val asked = starting
            if (asked != null) asked.complete(false) else gaveUp(save.plan, "앱이 꺼졌다가 다시 지켜보지 못했어요. 한 번 더 시켜 주세요.")
            stopSelf()
            return START_NOT_STICKY
        }
        begin(save)
        starting?.complete(true); starting = null
        return START_STICKY
    }

    private fun begin(save: RideSave) {
        job?.cancel(); quiet()
        VilleNotices.cancel(this, null, ALERT_ID)
        val t = RideTracker(save.plan, SystemClock.elapsedRealtime() - (System.currentTimeMillis() - save.startedAt).coerceAtLeast(0), save.leg)
        tracker = t
        counter = StationCounter()
        if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ville:ride").apply { acquire(WAKE_MS) }
        listen(save.plan.rail)
        show(t)
        job = scope.launch {
            var leg = t.leg
            while (!t.done) {
                val now = SystemClock.elapsedRealtime()
                if (t.expired(now)) { gaveUp(t.plan, "너무 오래 걸려서 그만 지켜볼게요."); break }
                val fix = locate(this@RideService)?.let {
                    RideFix(GeoPoint(it.latitude, it.longitude), if (it.hasAccuracy()) it.accuracy.toDouble() else 1_000.0, it.elapsedRealtimeNanos / 1_000_000)
                }
                t.update(SystemClock.elapsedRealtime(), fix, counter.count)?.let { alert(t, it) }
                if (t.leg != leg) { leg = t.leg; app.settings.rideSave = save.copy(leg = leg) }
                show(t)
                if (!t.done) delay(t.nextMs)
            }
            ring?.join()
            stopSelf()
        }
    }

    /** 일어났다고 눌렀다. */
    private fun awake() {
        quiet()
        VilleNotices.cancel(this, null, ALERT_ID)
        val t = tracker ?: return
        t.awake(SystemClock.elapsedRealtime())
        if (t.done) stopSelf() else show(t)
    }

    private fun show(t: RideTracker) {
        val text = RideText.progress(t.plan, t.left, t.blind)
        if (text == progress.value) return
        _progress.value = text
        getSystemService(NotificationManager::class.java).notify(ID, ongoing(t.plan, text))
    }

    private fun ongoing(p: RidePlan, text: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "내릴 곳까지 가는 중", NotificationManager.IMPORTANCE_LOW).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
        val off = Notification.Action.Builder(null, "끄기", PendingIntent.getBroadcast(this, 0, Intent(this, RideStopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        fun b(title: String) = VilleNotices.base(this, CHANNEL).setContentTitle(title).setOngoing(true).addAction(off).setOnlyAlertOnce(true)
        return b(text).setContentText(if (p.legs.isEmpty()) "가까워지면 깨울게요" else "한 정거장 전에 깨울게요").setContentIntent(VilleNotices.openApp(this))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(b("내릴 곳까지 지켜보는 중").build()).build()
    }

    // ---- 깨우기 ----

    private fun alert(t: RideTracker, a: RideAlert) {
        val title = RideText.alert(a)
        val text = RideText.detail(a)
        val up = PendingIntent.getService(this, 1, Intent(this, RideService::class.java).setAction(AWAKE), PendingIntent.FLAG_IMMUTABLE)
        fun upAction() = Notification.Action.Builder(null, "일어났어요", up).build()
        val b = VilleNotices.builder(this, VilleChannel.RIDE, title, text, "내릴 곳 알림").setCategory(Notification.CATEGORY_ALARM).setContentIntent(up).addAction(upAction())
            .setPublicVersion(VilleNotices.base(this, VilleChannel.RIDE.id).setContentTitle("내릴 곳 알림").addAction(upAction()).build())
        val buttons = mutableListOf(VilleNotices.press("일어났어요", null, ALERT_ID, up))
        if (a.kind == RideAlert.Kind.PASSED) {
            val back = DepartureNotices.directionsTo(this, t.plan.goal, t.plan.to)
            b.addAction(Notification.Action.Builder(null, "돌아가는 길", back).build())
            buttons.add(0, VilleNotices.press("돌아가는 길", null, ALERT_ID, back, ::awake))
        }
        // 소리는 지하철에서 울리면 곤란하니 알림 쪽은 조용히 넣고 진동과 이어폰으로만 깨운다.
        VilleNotices.post(this, VilleChannel.RIDE, null, ALERT_ID, b, title, text, buttons, quiet = true)
        quiet()
        ring = scope.launch {
            val once = a.kind == RideAlert.Kind.SOON
            vibrate(once)
            withTimeoutOrNull(if (once) SOON_MS else RING_MS) {
                while (true) {
                    if (headset()) { (speaker ?: Speaker(this@RideService, app.settings).also { speaker = it }).speakAndWait(title) }
                    delay(if (once) SOON_MS else SAY_AGAIN_MS)
                }
            }
            vibrator()?.cancel()
        }
    }

    private fun quiet() { ring?.cancel(); ring = null; vibrator()?.cancel() }

    private fun vibrator() = getSystemService(Vibrator::class.java)

    @Suppress("DEPRECATION")
    private fun vibrate(soft: Boolean) {
        val wave = if (soft) VibrationEffect.createWaveform(longArrayOf(0, 500, 400, 500, 400, 500, 1_200), 0)
        else VibrationEffect.createWaveform(longArrayOf(0, 900, 200), 0)
        runCatching { vibrator()?.vibrate(wave, ALARM) }
    }

    private fun headset(): Boolean = getSystemService(AudioManager::class.java).let { am ->
        am.mode == AudioManager.MODE_NORMAL && am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADSETS }
    }

    /** 더는 못 지켜보게 됐을 때. 말없이 멈추면 믿고 자다가 지나친다. */
    private fun gaveUp(p: RidePlan, why: String) {
        val title = "${p.to} 내릴 역 알림이 꺼졌어요"
        VilleNotices.post(this, VilleChannel.RIDE, null, ALERT_ID, VilleNotices.builder(this, VilleChannel.RIDE, title, why, "내릴 역 알림이 꺼졌어요"),
            title, why, listOf(VilleNotices.close(null, ALERT_ID)), quiet = true)
        runCatching { @Suppress("DEPRECATION") vibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 200, 900, 200, 900), -1), ALARM) }
    }

    // ---- 흔들림 ----

    private val shake = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) = counter.add(e.timestamp / 1_000_000, e.values[0], e.values[1], e.values[2])
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun listen(on: Boolean) {
        val sm = getSystemService(SensorManager::class.java) ?: return
        sm.unregisterListener(shake)
        if (on) sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(shake, it, SensorManager.SENSOR_DELAY_GAME, BATCH_US) }
    }

    override fun onDestroy() {
        tracker?.let { if (it.plan.rail) app.settings.rideCount = "${counter.count},${it.passed}" }
        scope.cancel()
        quiet()
        listen(false)
        speaker?.shutdown()
        wake?.let { if (it.isHeld) it.release() }
        app.settings.rideSave = null
        _progress.value = null
        super.onDestroy()
    }

    companion object {
        private const val AWAKE = "dev.eve.assistant.RIDE_AWAKE"
        private const val CHANNEL = "ride_progress"
        const val ID = 7401
        const val ALERT_ID = 7402
        private const val WAKE_MS = 5 * 3_600_000L
        private const val SOON_MS = 12_000L
        private const val RING_MS = 120_000L
        private const val SAY_AGAIN_MS = 6_000L
        private const val FRESH_MS = 10_000L
        private const val BATCH_US = 5_000_000
        private val ALARM = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        private val HEADSETS = buildSet {
            addAll(listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET))
            if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        /** 켜 달라고 한 쪽이 기다리는 답. */
        internal var starting: CompletableDeferred<Boolean>? = null
        /** 테스트에서 바꾼다. */
        internal var locate: suspend (Context) -> Location? = { currentFix(it, FRESH_MS) }

        private val _progress = MutableStateFlow<String?>(null)
        /** "강남역까지 4정거장". 지켜보지 않으면 null. */
        val progress: StateFlow<String?> = _progress.asStateFlow()
    }
}

class RideStopReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Rides.stop(context)
}
