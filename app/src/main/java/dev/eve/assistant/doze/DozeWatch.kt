package dev.eve.assistant.doze

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.aware.EveNotificationListener
import dev.eve.assistant.card.Card
import dev.eve.assistant.card.CardButton
import dev.eve.assistant.card.VilleCards
import eve.core.card.CardKind
import eve.core.doze.Doze
import eve.core.doze.DozeMove
import eve.core.doze.DozeRecord
import eve.core.doze.StillMeter
import eve.core.doze.Watched
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 밤에 영상을 보다 잠들면 소리를 줄이고 끈다. 언제인지는 [Doze]가 정한다. 화면이 켜진 동안만 돈다. 메인에서만 쓴다. */
class DozeWatch(
    private val svc: EveAccessibilityService,
    private val hour: () -> Int = { LocalTime.now().hour },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val lock: () -> Unit = { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) },
) {
    private val s = (svc.applicationContext as EveApp).settings
    private val audio = svc.getSystemService(AudioManager::class.java)
    private val power = svc.getSystemService(PowerManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var doze = Doze()
    private val still = StillMeter()

    /** 줄이기 시작한 때와 그때 볼륨, 마지막으로 맞춘 볼륨. */
    private var fadeAt = 0L
    private var fadeFrom = -1
    private var volume = -1
    private var awake: Watched? = null
    private var awakeAt = -1L

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) { restoreVolume(); begin() } else end()
        }
    }

    init {
        svc.registerReceiver(screen, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) })
        if (power.isInteractive) { restoreVolume(); begin() } // 줄이다가 앱이 죽었으면 되돌린다
    }

    fun stop() { end(); runCatching { svc.unregisterReceiver(screen) }; scope.cancel() }

    private fun begin() {
        job?.cancel()
        doze = Doze(); awakeAt = -1
        job = scope.launch { while (true) { look(); delay(if (fadeFrom >= 0) FADE_STEP_MS else LOOK_MS) } }
    }

    private fun end() {
        job?.cancel(); job = null
        if (fadeFrom >= 0) back()
        listen(false)
    }

    private suspend fun look() {
        val watching = s.dozeEnabled && Doze.night(hour()) && power.isInteractive && audio.isMusicActive &&
            audio.mode == AudioManager.MODE_NORMAL && !playingGame()
        listen(watching)
        val now = clock()
        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (watching && volume >= 0 && level != volume) { volume = level; touched(userVolume = true) }
        when (doze.tick(now, watching)) {
            DozeMove.FADE -> startFade(now, level)
            DozeMove.BACK -> back()
            DozeMove.STOP -> { turnOff(); return }
            DozeMove.NONE -> if (fadeFrom >= 0) setVolume(Doze.volume(fadeFrom, now - fadeAt))
        }
        if (fadeFrom < 0) volume = if (watching) level else -1
        if (watching && doze.lastActive != awakeAt) { awakeAt = doze.lastActive; awake = media().first }
    }

    private fun touched(userVolume: Boolean = false) {
        if (doze.touched(clock()) == DozeMove.BACK) back(keep = userVolume)
    }

    private fun startFade(now: Long, level: Int) {
        fadeAt = now; fadeFrom = level; s.dozeVolume = level
        VilleCards.post(Card(CARD, CardKind.ASK, "잠들면 끄기", "잠들었으면 곧 끌게요", "계속 보려면 화면을 건드리세요.",
            listOf(CardButton("보고 있어요") { touched() }), onTap = { touched() }))
    }

    /** @param keep 사용자가 볼륨을 직접 바꿨으면 그대로 둔다. */
    private fun back(keep: Boolean = false) {
        fadeFrom = -1
        VilleCards.remove(CARD)
        if (keep) s.dozeVolume = -1 else restoreVolume()
    }

    private suspend fun turnOff() {
        val (stopped, player) = media()
        s.dozeRecord = DozeRecord(System.currentTimeMillis(), System.currentTimeMillis() - (clock() - doze.lastActive), stopped, awake)
        fadeFrom = -1; volume = -1
        VilleCards.remove(CARD)
        listen(false)
        if (player != null) player.transportControls.pause()
        else listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { audio.dispatchMediaKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_MEDIA_PAUSE)) }
        // 화면이 꺼지면 이 작업은 취소되므로 볼륨은 다른 작업에서 되돌린다.
        scope.launch {
            delay(SETTLE_MS)
            if (!audio.isMusicActive) restoreVolume() // 아직 나오면 자는 사람을 깨우지 않게 다음에 화면을 켤 때
        }
        lock()
    }

    private fun setVolume(v: Int) {
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != v) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
        volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) // 안전 볼륨 때문에 그대로 안 될 수 있다
    }

    private fun restoreVolume() {
        val v = s.dozeVolume
        if (v < 0) return
        setVolume(v)
        s.dozeVolume = -1
    }

    // ---- 만졌는지 ----

    private var listening = false
    private var corner: View? = null

    private val motion = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (still.add(e.timestamp / 1_000_000, e.values[0], e.values[1], e.values[2])) touched()
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun listen(on: Boolean) {
        if (on == listening) return
        listening = on
        val sm = svc.getSystemService(SensorManager::class.java)
        if (on) {
            sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(motion, it, SensorManager.SENSOR_DELAY_UI) }
            watchTouch()
        } else {
            sm?.unregisterListener(motion)
            corner?.let { v -> runCatching { svc.getSystemService(WindowManager::class.java).removeView(v) } }
            corner = null
        }
    }

    /** 구석의 1픽셀 창. 다른 곳을 건드리면 '바깥을 눌렀다'는 신호만 오고 어디인지는 알 수 없다. */
    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun watchTouch() {
        val v = View(svc)
        v.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE || e.action == MotionEvent.ACTION_DOWN) touched(); false }
        val p = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT }
        runCatching { svc.getSystemService(WindowManager::class.java).addView(v, p) }.onSuccess { corner = v }
    }

    // ---- 무엇을 보는지 ----

    private fun front(): ApplicationInfo? = svc.rootInActiveWindow?.packageName?.toString()
        ?.let { p -> runCatching { svc.packageManager.getApplicationInfo(p, 0) }.getOrNull() }

    private fun playingGame() = front()?.category == ApplicationInfo.CATEGORY_GAME

    private fun label(pkg: String) = runCatching { svc.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault("알 수 없는 앱")

    /** 재생 중인 것. 알림 접근이 없으면 앱 이름만 안다. */
    private fun media(): Pair<Watched, MediaController?> {
        val playing = if (!EveNotificationListener.isEnabled(svc)) null else runCatching {
            svc.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(svc, EveNotificationListener::class.java)).firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        }.getOrNull()
        val c = playing ?: return Watched(front()?.packageName?.let(::label) ?: "알 수 없는 앱") to null
        val st = c.playbackState
        val at = st?.takeIf { it.position >= 0 }?.let { it.position + ((SystemClock.elapsedRealtime() - it.lastPositionUpdateTime).coerceAtLeast(0) * it.playbackSpeed).toLong() }
        return Watched(label(c.packageName), c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }, at) to c
    }

    private companion object {
        const val CARD = "doze"
        const val LOOK_MS = 30_000L
        const val FADE_STEP_MS = 1_000L
        const val SETTLE_MS = 2_000L
    }
}
