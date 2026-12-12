package dev.eve.assistant.wake

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import dev.eve.assistant.EveApp
import dev.eve.assistant.MainActivity
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.ModelStore
import dev.eve.assistant.voice.SAMPLE_RATE
import dev.eve.assistant.voice.SpeakerEngine
import dev.eve.assistant.voice.WakeEngine
import dev.eve.assistant.voice.newAudioRecord
import dev.eve.assistant.voice.toUnitFloats
import eve.core.SecurityContext
import eve.core.shouldListen
import eve.core.voice.SpeakerVerifier
import eve.core.voice.WakeMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 이름 호출 대기 서비스. 조건(화면 꺼짐 + 집 와이파이 아님)일 때만 녹음해 호출어를 찾는다.
 * 호출되면 녹음을 멈추고 목소리 인증 후 잠금화면 위 핸즈프리 화면을 띄운다.
 */
class WakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listenJob: Job? = null
    private var screenOn = true
    private var paused = false
    private var micError = false
    private val app get() = application as EveApp

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            reevaluate()
        }
    }

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = post()
        override fun onLost(network: Network) = post()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = post()
        private fun post() { scope.launch { reevaluate() } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        try {
            startForeground(NOTIF_ID, statusNotification("준비 중"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            Log.w(TAG, "foreground start failed", e)
            stopSelf()
            return
        }
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), netCallback,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RESUME || !app.controller.handsFreeActive) paused = false
        reevaluate()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        scope.cancel()
        super.onDestroy()
    }

    private fun reevaluate() {
        val s = app.settings
        val home = s.homeSsid
        val ssid = currentSsid(this)
        val ready = Enrollment.isComplete(this) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val listen = ready && !paused && shouldListen(s.wakeEnabled, screenOn, ssid, home, wifiConnected())
        if (listen && listenJob == null) startListening()
        if (!listen) stopListening()
        val text = when {
            !ready -> "목소리 등록이 필요해요"
            paused -> "대화 중"
            micError && listen -> "마이크를 쓸 수 없어 잠시 후 다시 시도"
            listen -> "\"${s.assistantName}\" 듣는 중"
            home != null && (ssid == home || (ssid == null && wifiConnected())) -> "집이라 쉬는 중"
            screenOn -> "화면이 켜져 있어 쉬는 중"
            else -> "대기 중"
        }
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, statusNotification(text))
    }

    private fun startListening() {
        val templates = Enrollment.loadWake(this)
        if (templates.isEmpty()) return
        val threshold = app.settings.wakeThreshold
        listenJob = scope.launch {
            val clip = withContext(Dispatchers.IO) { listenForWake(templates, threshold) }
            listenJob = null
            if (clip != null) {
                micError = false
                onWake(clip)
            } else {
                // 취소가 아니라 녹음 실패(다른 앱이 마이크 사용 등): 잠시 후 재시도
                micError = true
                reevaluate()
                delay(5_000)
                reevaluate()
            }
        }
    }

    private fun stopListening() {
        listenJob?.cancel()
        listenJob = null
    }

    /** 호출어가 들리면 최근 1.5초 오디오를, 취소되면 null을 돌려준다. */
    private suspend fun listenForWake(templates: List<FloatArray>, threshold: Float): ShortArray? {
        val ring = ShortArray(SAMPLE_RATE * 2)
        var ringPos = 0
        val rec = newAudioRecord()
        WakeEngine(this, WakeMatcher(templates, threshold)).use { engine ->
            try {
                rec.startRecording()
                val chunk = ShortArray(WakeEngine.CHUNK)
                while (kotlin.coroutines.coroutineContext.isActive) {
                    var n = 0
                    while (n < chunk.size) {
                        val r = rec.read(chunk, n, chunk.size - n)
                        if (r <= 0) return null
                        n += r
                    }
                    for (v in chunk) { ring[ringPos] = v; ringPos = (ringPos + 1) % ring.size }
                    if (engine.process(chunk)) {
                        val len = SAMPLE_RATE * 3 / 2
                        return ShortArray(len) { ring[(ringPos - len + it + ring.size) % ring.size] }
                    }
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }
        return null
    }

    private suspend fun onWake(clip: ShortArray) {
        paused = true
        reevaluate()
        val s = app.settings
        val voiceOk = withContext(Dispatchers.Default) {
            val enrolled = Enrollment.loadSpeaker(this@WakeService) ?: return@withContext false
            runCatching {
                SpeakerEngine(ModelStore.speakerModel(this@WakeService)).use { eng ->
                    eng.embed(clip.toUnitFloats())?.let { SpeakerVerifier(enrolled, s.speakerThreshold).verify(it) } ?: false
                }
            }.getOrDefault(false)
        }
        app.controller.security = SecurityContext(
            locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked,
            voiceVerified = voiceOk,
            rulesEnabled = s.lockRulesEnabled,
        )
        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        val pi = PendingIntent.getActivity(
            this, 1, Intent(this, HandsFreeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val alert = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(s.assistantName)
            .setContentText("듣고 있어요")
            .setCategory(Notification.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(ALERT_ID, alert)
        // 핸즈프리 화면이 끝내 안 뜨면(전체 화면 알림 거부 등) 상태를 되돌리고 대기 재개
        scope.launch {
            delay(10_000)
            if (paused && !app.controller.handsFreeActive) {
                paused = false
                app.controller.security = SecurityContext()
                getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
                reevaluate()
            }
        }
    }

    private fun wifiConnected(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun statusNotification(text: String): Notification =
        Notification.Builder(this, CH_STATUS)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("${app.settings.assistantName} 이름 호출")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        // 예전 LOW 채널은 지운다(중요도 변경은 기존 채널에 반영되지 않으므로 새 ID 사용).
        runCatching { nm.deleteNotificationChannel("wake_status") }
        // MIN: 포그라운드 서비스는 유지하되 상태바 아이콘을 숨긴다.
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "이름 호출 대기", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "호출됨", NotificationManager.IMPORTANCE_HIGH))
    }

    companion object {
        private const val TAG = "WakeService"
        private const val CH_STATUS = "wake_status_min"
        private const val CH_ALERT = "wake_alert"
        private const val NOTIF_ID = 10
        const val ALERT_ID = 11
        private const val ACTION_RESUME = "dev.eve.assistant.RESUME_WAKE"

        /** 앱이 화면에 있을 때 호출(안드로이드 14+ 마이크 서비스 시작 제약). */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, WakeService::class.java)) }
                .onFailure { Log.w(TAG, "start failed", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeService::class.java))
        }

        /** 핸즈프리 대화가 끝난 뒤 대기 재개. 서비스가 떠 있을 때만 의미 있음. */
        fun resume(context: Context) {
            runCatching {
                context.startService(Intent(context, WakeService::class.java).setAction(ACTION_RESUME))
            }.onFailure { Log.w(TAG, "resume failed", it) }
        }
    }
}
