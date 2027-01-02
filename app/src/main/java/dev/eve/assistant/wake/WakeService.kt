package dev.eve.assistant.wake

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import dev.eve.assistant.EveApp
import dev.eve.assistant.R
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.OfflineAsr
import eve.core.ListenReason
import eve.core.SecurityContext
import eve.core.WakeStatusInput
import eve.core.listenReasons
import eve.core.nextListenCheck
import eve.core.wakeStatusText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 이름 호출 대기 서비스. 사용자가 고른 상황(집 밖, 기상 직후, 오래 사용, 낙하, 충전, 이어폰) 중
 * 하나라도 맞을 때만 녹음해 호출어를 찾는다.
 * 호출되면 녹음을 멈추고 목소리 인증 후 잠금화면 위 핸즈프리 화면을 띄운다.
 */
class WakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listenJob: Job? = null
    /** 화면 없이 진행 중인 호출 대화(마이크 사용 중이라 대기 재개 금지). */
    private var session: Job? = null
    private var lastStatus: String? = null
    private var paused = false
    private var micError = false
    private val app get() = application as EveApp
    private var signals: WakeSignals? = null
    private val notices by lazy { WakeNotices(this) { app.settings.assistantName } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notices.createChannels()
        try {
            // 마이크 유형은 API 30부터. 29에선 유형 없이 시작한다(29엔 마이크 백그라운드 제한이 없음).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(WakeNotices.STATUS_ID, notices.status("준비 중"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(WakeNotices.STATUS_ID, notices.status("준비 중"))
            }
        } catch (e: Exception) {
            Log.w(TAG, "foreground start failed", e)
            stopSelf()
            return
        }
        val sig = WakeSignals(this, scope, ::reevaluate).also { signals = it }
        scope.launch {
            MicShare.holders.collect { holders ->
                reevaluate()
                // 이름을 불러 통역을 열었으면, 답이 정해진 뒤 호출 대화를 끝내 마이크를 넘긴다.
                if (MicShare.INTERPRET in holders && session != null) {
                    app.controller.busy.first { !it }
                    session?.cancel()
                }
            }
        }
        sig.start()
        scope.launch { app.nap.asleep.collect { reevaluate() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RESUME || !app.controller.handsFreeActive) {
            if (intent?.action != ACTION_TICK) paused = false
        }
        reevaluate()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        session?.cancel()
        runCatching { getSystemService(AlarmManager::class.java).cancel(tickIntent()) }
        signals?.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun reevaluate() {
        val sig = signals ?: return
        val s = app.settings
        val rules = s.listenRules
        val home = s.homeSsid
        val state = sig.state()
        val asleep = app.nap.asleep.value
        val on = s.wakeEnabled && !asleep
        sig.watchDrop(on && rules.drop)
        scheduleTick(if (on) nextListenCheck(rules, state, sig.timeline) else null)
        val reasons: Set<ListenReason> = if (on) listenReasons(rules, home, state, sig.timeline) else emptySet()
        val ready = Enrollment.isComplete(this) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // 앱 화면이나 어시스턴트 창을 보고 있을 땐 음성입력과 마이크가 겹치지 않게 쉰다.
        val inFront = appInFront || MicShare.holders.value.isNotEmpty()
        val listen = ready && !paused && !inFront && session == null && reasons.isNotEmpty()
        if (listen && listenJob == null) startListening()
        if (!listen) stopListening()
        val text = wakeStatusText(
            WakeStatusInput(
                ready = ready, paused = paused, micError = micError, listening = listen, appInFront = inFront,
                assistantName = s.assistantName, reasons = reasons, awayRule = rules.away, homeSsid = home,
                ssid = state.ssid, wifiConnected = state.wifiConnected, screenOn = state.screenOn,
                asleep = asleep,
            )
        )
        if (text != lastStatus) {
            lastStatus = text
            notices.showStatus(text, working = listen || paused)
        }
    }

    private fun tickIntent(): PendingIntent = PendingIntent.getService(
        this, 2, Intent(this, WakeService::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** "N시간 지남" 같은 시간 조건이 바뀌는 때에 다시 판단하도록 깨운다(절전 중에도). */
    private fun scheduleTick(at: Long?) {
        val am = getSystemService(AlarmManager::class.java) ?: return
        if (at == null) { am.cancel(tickIntent()); return }
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at + 1_000, tickIntent())
    }

    private fun startListening() {
        val templates = Enrollment.loadWake(this)
        if (templates.isEmpty()) return
        val threshold = app.settings.wakeThreshold
        listenJob = scope.launch {
            // 넘겨주기 전에 취소되면(호출 순간 화면을 여는 등) 마이크가 열린 채 남지 않게 여기서 닫는다.
            var opened: WakeMic? = null
            var handedOver = false
            try {
                val hit = withContext(Dispatchers.IO) { WakeListener(this@WakeService).listen(templates, threshold) { opened = it } }
                listenJob = null
                if (hit != null) {
                    micError = false
                    // 이불 소리·영상 소리 등에 반응하지 않게: 목소리를 등록했으면 항상 내 목소리일 때만 받는다.
                    // 등록 안 했으면 영상·음악이 나오는 중일 때만 거른다(그땐 확인할 방법이 없어 무조건 거름).
                    val mustVerify = Enrollment.loadSpeaker(this@WakeService) != null || playbackActive()
                    if (mustVerify && !withContext(Dispatchers.Default) { OwnerVoice.matches(this@WakeService, hit.clip, app.settings.speakerThreshold) }) {
                        Log.i(TAG, "wake ignored: not owner's voice")
                        opened?.release()
                        reevaluate()
                        return@launch
                    }
                    handedOver = true
                    onWake(hit)
                } else {
                    // 취소가 아니라 녹음 실패(다른 앱이 마이크 사용 등): 잠시 후 재시도
                    micError = true
                    reevaluate()
                    delay(5_000)
                    reevaluate()
                }
            } finally {
                if (!handedOver) opened?.release()
            }
        }
    }

    private fun stopListening() {
        listenJob?.cancel()
        listenJob = null
    }

    /** 폰 스피커/이어폰으로 소리가 나오는 중인지(다른 앱 포함). */
    private fun playbackActive(): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        return am.isMusicActive || runCatching { am.activePlaybackConfigurations.isNotEmpty() }.getOrDefault(false)
    }

    private fun onWake(hit: Hit) {
        paused = true
        val s = app.settings
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        // 목소리 인증이 끝나기 전엔 인증 안 된 상태.
        app.controller.security = SecurityContext(locked = locked, voiceVerified = false, rulesEnabled = s.lockRulesEnabled)
        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        val mic = hit.mic
        if (mic == null) {
            // 안드로이드 12 이하: 녹음을 인식기에 넘길 수 없어 예전처럼 핸즈프리 화면으로.
            scope.launch {
                val ok = withContext(Dispatchers.Default) { OwnerVoice.matches(this@WakeService, hit.clip, app.settings.speakerThreshold) }
                app.controller.security = SecurityContext(locked = locked, voiceVerified = ok, rulesEnabled = s.lockRulesEnabled)
                showHandsFree()
            }
            reevaluate()
            return
        }
        // 바로 시작해야 그 사이 취소돼도 대화가 마이크와 상태를 정리한다.
        session = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                WakeConversation(this@WakeService, onStop = { session?.cancel() }).run(hit, mic, locked)
            } finally {
                // 인식 모델(약 240MB)은 대화가 끝나면 내린다. 로딩 중일 수 있어 메인 스레드 밖에서.
                scope.launch(Dispatchers.Default) { OfflineAsr.release() }
                session = null
                paused = false
                reevaluate()
            }
        }.takeIf { it.isActive }
        reevaluate()
    }

    /** 안드로이드 12 이하용: 전체 화면 알림으로 핸즈프리 화면을 띄운다. */
    private fun showHandsFree() {
        notices.showHandsFree()
        // 핸즈프리 화면이 끝내 안 뜨면 상태를 되돌리고 대기 재개
        scope.launch {
            delay(10_000)
            if (paused && session == null && !app.controller.handsFreeActive) {
                paused = false
                app.controller.security = SecurityContext()
                getSystemService(NotificationManager::class.java).cancel(WakeNotices.ALERT_ID)
                reevaluate()
            }
        }
    }

    companion object {
        private const val TAG = "WakeService"
        private const val ACTION_RESUME = "dev.eve.assistant.RESUME_WAKE"
        private const val ACTION_TICK = "dev.eve.assistant.WAKE_TICK"

        @Volatile private var appInFront = false

        /** 앱 메인 화면이 보이는지 알려 준다. 서비스가 떠 있으면 바로 다시 판단. */
        fun setAppInFront(context: Context, visible: Boolean) {
            appInFront = visible
            if (!(context.applicationContext as EveApp).settings.wakeEnabled) return
            runCatching { context.startService(Intent(context, WakeService::class.java).setAction(ACTION_TICK)) }
        }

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
