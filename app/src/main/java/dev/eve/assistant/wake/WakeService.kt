package dev.eve.assistant.wake

import android.Manifest
import android.app.AlarmManager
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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import dev.eve.assistant.EveApp
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.ModelStore
import dev.eve.assistant.voice.OfflineAsr
import dev.eve.assistant.voice.SAMPLE_RATE
import dev.eve.assistant.voice.Speaker
import dev.eve.assistant.voice.SpeakerEngine
import dev.eve.assistant.voice.SpeechInput
import dev.eve.assistant.voice.ReplyReader
import dev.eve.assistant.voice.speakAndWait
import dev.eve.assistant.voice.WakeEngine
import dev.eve.assistant.voice.attachEchoCanceler
import dev.eve.assistant.voice.newAudioRecord
import dev.eve.assistant.voice.toUnitFloats
import eve.core.DeviceState
import eve.core.DropDetector
import eve.core.ListenReason
import eve.core.ScreenTimeline
import eve.core.SecurityContext
import eve.core.listenReasons
import eve.core.parseYesNo
import eve.core.ConfirmRequest
import eve.core.nextListenCheck
import eve.core.WakeStatusInput
import eve.core.stripWakeName
import eve.core.wakeStatusText
import eve.core.voice.SpeakerVerifier
import eve.core.voice.VoiceGate
import eve.core.voice.WakeMatcher
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow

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
    private var screenOn = true
    private var paused = false
    private var micError = false
    private var charging = false
    private var headset = false
    private var lastDropAt: Long? = null
    private lateinit var timeline: ScreenTimeline
    private val dropDetector = DropDetector()
    private var dropSensorOn = false
    private val app get() = application as EveApp

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            timeline.update(screenOn, SystemClock.elapsedRealtime())
            reevaluate()
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            charging = intent.action == Intent.ACTION_POWER_CONNECTED
            reevaluate()
        }
    }

    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refreshHeadset()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refreshHeadset()
    }

    private val dropListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (dropDetector.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000)) {
                Log.i(TAG, "drop detected")
                lastDropAt = SystemClock.elapsedRealtime()
                reevaluate()
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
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
            // 마이크 유형은 API 30부터. 29에선 유형 없이 시작한다(29엔 마이크 백그라운드 제한이 없음).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIF_ID, statusNotification("준비 중"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, statusNotification("준비 중"))
            }
        } catch (e: Exception) {
            Log.w(TAG, "foreground start failed", e)
            stopSelf()
            return
        }
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        timeline = ScreenTimeline(screenOn, SystemClock.elapsedRealtime())
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        charging = getSystemService(BatteryManager::class.java).isCharging
        registerReceiver(powerReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        })
        scope.launch {
            micHolders.collect { holders ->
                reevaluate()
                // 이름을 불러 통역을 열었으면, 답이 정해진 뒤 호출 대화를 끝내 마이크를 넘긴다.
                if (HOLD_INTERPRET in holders && session != null) {
                    app.controller.busy.first { !it }
                    session?.cancel()
                }
            }
        }
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(audioCallback, null)
        refreshHeadset(evaluate = false)
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), netCallback,
        )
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
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(powerReceiver) }
        runCatching { getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(audioCallback) }
        setDropSensor(false)
        runCatching { getSystemService(AlarmManager::class.java).cancel(tickIntent()) }
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        scope.cancel()
        super.onDestroy()
    }

    private fun reevaluate() {
        if (!::timeline.isInitialized) return
        val s = app.settings
        val rules = s.listenRules
        val home = s.homeSsid
        val ssid = currentSsid(this)
        val state = DeviceState(
            now = SystemClock.elapsedRealtime(),
            screenOn = screenOn,
            ssid = ssid,
            wifiConnected = wifiConnected(),
            charging = charging,
            headset = headset,
            lastDropAt = lastDropAt,
        )
        setDropSensor(s.wakeEnabled && rules.drop)
        scheduleTick(if (s.wakeEnabled) nextListenCheck(rules, state, timeline) else null)
        val reasons: Set<ListenReason> = if (s.wakeEnabled) listenReasons(rules, home, state, timeline) else emptySet()
        val ready = Enrollment.isComplete(this) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // 앱 화면이나 어시스턴트 창을 보고 있을 땐 음성입력과 마이크가 겹치지 않게 쉰다.
        val inFront = appInFront || micHolders.value.isNotEmpty()
        val listen = ready && !paused && !inFront && session == null && reasons.isNotEmpty()
        if (listen && listenJob == null) startListening()
        if (!listen) stopListening()
        val text = wakeStatusText(
            WakeStatusInput(
                ready = ready, paused = paused, micError = micError, listening = listen, appInFront = inFront,
                assistantName = s.assistantName, reasons = reasons, awayRule = rules.away, homeSsid = home,
                ssid = ssid, wifiConnected = wifiConnected(), screenOn = screenOn,
            )
        )
        if (text != lastStatus) {
            lastStatus = text
            getSystemService(NotificationManager::class.java)
                .notify(NOTIF_ID, statusNotification(text, working = listen || paused))
        }
    }

    private fun refreshHeadset(evaluate: Boolean = true) {
        val types = buildSet {
            addAll(listOf(
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_USB_HEADSET,
            ))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        headset = getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
        if (evaluate) reevaluate()
    }

    /** 낙하 감지가 켜져 있을 때만 가속도 센서를 쓴다(배터리). */
    private fun setDropSensor(on: Boolean) {
        if (on == dropSensorOn) return
        val sm = getSystemService(SensorManager::class.java) ?: return
        if (on) {
            // 값은 센서 쪽에 모았다가 몇 초마다 한꺼번에 받는다. 매번 받으면 초당 50번 깨어나 폰이 잠들지 못한다.
            // 화면이 꺼져도 깨워서 받는 센서가 있으면 그걸 쓴다.
            val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
                ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            dropSensorOn = sm.registerListener(
                dropListener, sensor, SensorManager.SENSOR_DELAY_GAME, DROP_REPORT_LATENCY_US,
            )
        } else {
            sm.unregisterListener(dropListener)
            dropSensorOn = false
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
                val hit = withContext(Dispatchers.IO) { listenForWake(templates, threshold) { opened = it } }
                listenJob = null
                if (hit != null) {
                    micError = false
                    // 이불 소리·영상 소리 등에 반응하지 않게: 목소리를 등록했으면 항상 내 목소리일 때만 받는다.
                    // 등록 안 했으면 영상·음악이 나오는 중일 때만 거른다(그땐 확인할 방법이 없어 무조건 거름).
                    val mustVerify = Enrollment.loadSpeaker(this@WakeService) != null || playbackActive()
                    if (mustVerify && !withContext(Dispatchers.Default) { verifyVoice(hit.clip) }) {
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

    /** 호출 순간 최근 1.5초 오디오. 이어 말하기를 받을 수 있으면 녹음기를 닫지 않고 넘긴다. */
    private class Hit(val clip: ShortArray, val mic: WakeMic?, val gate: VoiceGate)

    /** 호출어가 들리면 [Hit]을, 녹음 실패면 null을 돌려준다. 숨소리 등 말소리가 아닌 소리는 [VoiceGate]가 거른다. */
    private suspend fun listenForWake(templates: List<FloatArray>, threshold: Float, onOpen: (WakeMic) -> Unit): Hit? {
        val ring = ShortArray(SAMPLE_RATE * 2)
        var ringPos = 0
        val rec = newAudioRecord()
        val aec = attachEchoCanceler(rec)
        val gate = VoiceGate()
        var keep = false
        val mic = WakeMic(rec).also(onOpen)
        try {
            WakeEngine(this, WakeMatcher(templates, threshold)).use { engine ->
                rec.startRecording()
                val chunk = ShortArray(WakeEngine.CHUNK)
                while (kotlin.coroutines.coroutineContext.isActive) {
                    // 조용할 땐 CPU를 재워 두고 0.24초 치를 몰아서 읽는다(녹음 버퍼는 0.5초 이상).
                    // 쉬는 시간이 읽는 양보다 짧아서 밀리지 않는다.
                    val calm = gate.calm
                    if (calm) delay(CALM_SLEEP_MS)
                    var hit = false
                    repeat(if (calm) CALM_BATCH else 1) {
                        if (!readChunk(rec, chunk)) return null
                        for (v in chunk) { ring[ringPos] = v; ringPos = (ringPos + 1) % ring.size }
                        val voiced = gate.feed(chunk)
                        // 호출 뒤에 같이 읽힌 소리도 clip에 들어가도록 묶음은 끝까지 읽는다.
                        if (!hit) hit = engine.process(chunk, voiced)
                    }
                    if (hit) {
                        val len = SAMPLE_RATE * 3 / 2
                        val clip = ShortArray(len) { ring[(ringPos - len + it + ring.size) % ring.size] }
                        // 녹음 넘겨받기(EXTRA_AUDIO_SOURCE)는 안드로이드 13부터.
                        keep = Build.VERSION.SDK_INT >= 33
                        return Hit(clip, if (keep) mic else null, gate)
                    }
                }
            }
        } finally {
            runCatching { aec?.release() }
            if (!keep) mic.release()
        }
        return null
    }

    /**
     * 말 한마디를 받는다. [waitChunks](80ms 단위) 안에 말이 시작되지 않으면 null,
     * 말이 끝나면(1초 조용) 녹음을 돌려준다.
     */
    private suspend fun captureUtterance(mic: LiveMic, gate: VoiceGate, waitChunks: Int): ShortArray? {
        val out = ArrayList<ShortArray>()
        var total = 0
        var loudCount = 0
        var quiet = 0
        while (kotlin.coroutines.coroutineContext.isActive) {
            val chunk = mic.read() ?: break
            total++
            out += chunk
            if (gate.isLoud(chunk)) { loudCount++; quiet = 0 } else quiet++
            // 호출어 끝자락만 들린 경우는 무시: 말소리가 0.3초 이상이어야 말한 걸로 본다.
            val speaking = loudCount >= 4
            if (!speaking && total >= waitChunks) return null
            // 말 사이 쉼에 끊기지 않게 1초 조용해야 끝으로 본다.
            if (speaking && quiet >= 12) break
            if (total >= 190) break
        }
        if (loudCount < 4) return null
        val pcm = ShortArray(out.sumOf { it.size })
        var p = 0
        for (c in out) { c.copyInto(pcm, p); p += c.size }
        return pcm
    }

    /** 폰 스피커/이어폰으로 소리가 나오는 중인지(다른 앱 포함). */
    private fun playbackActive(): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        return am.isMusicActive || runCatching { am.activePlaybackConfigurations.isNotEmpty() }.getOrDefault(false)
    }

    private fun verifyVoice(clip: ShortArray): Boolean {
        val enrolled = Enrollment.loadSpeaker(this) ?: return false
        return runCatching {
            SpeakerEngine(ModelStore.speakerModel(this)).use { eng ->
                eng.embed(clip.toUnitFloats())?.let { SpeakerVerifier(enrolled, app.settings.speakerThreshold).verify(it) } ?: false
            }
        }.getOrDefault(false)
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
                val ok = withContext(Dispatchers.Default) { verifyVoice(hit.clip) }
                app.controller.security = SecurityContext(locked = locked, voiceVerified = ok, rulesEnabled = s.lockRulesEnabled)
                showHandsFree()
            }
            reevaluate()
            return
        }
        // 바로 시작해야 그 사이 취소돼도 runSession이 마이크와 상태를 정리한다.
        session = scope.launch(start = CoroutineStart.UNDISPATCHED) { runSession(hit, mic, locked) }.takeIf { it.isActive }
        reevaluate()
    }

    /**
     * 화면을 띄우지 않고 목소리로만 대화한다. 호출되면 진동만 하고 바로 듣는다("빌레, 불 켜줘"도, "빌레" … "불 켜줘"도 됨).
     * 답변 뒤 4초 안에 더 말하면 이어서 대화.
     */
    private suspend fun runSession(hit: Hit, wakeMic: WakeMic, locked: Boolean) = coroutineScope {
        val s = app.settings
        val c = app.controller
        val speaker = Speaker(this@WakeService, s)
        val input = SpeechInput(this@WakeService)
        val bubble = WakeBubble { session?.cancel() }
        // 호출 때 연 마이크를 대화 내내 열어 둔다. 마이크를 새로 여는 동안 한 첫마디가 잘리지 않게.
        val mic = LiveMic(wakeMic)
        // 녹음을 넘겨 인식할 수 있는지 미리 알아 둔다(시스템 인식기 확인은 최대 2초라 나중에 하면 늦다).
        val pcmCapable = async { OfflineAsr.isInstalled(this@WakeService) || input.canRecognizeOnDevice() }
        val savedReply = c.onReply
        c.onReply = null
        val savedDraft = c.onDraft
        val reader = ReplyReader(speaker, force = true)
        c.onDraft = reader::draft
        c.handsFreeActive = true
        app.gate.setUiVisible(true)
        // 문자·전화 같은 확인은 목소리로 묻고 답을 듣는다.
        val confirmJob = launch {
            c.gate.pending.collect { req -> if (req != null) confirmByVoice(req, speaker, input, bubble, hit.gate, mic, pcmCapable.await()) }
        }
        try {
            bubble.show("${s.assistantName} 듣는 중…")
            val verified = async(Dispatchers.Default) { verifyVoice(hit.clip) }
            // 인식 모델은 호출될 때만 올린다. 불러오는 데 시간이 걸리니 녹음하는 동안 미리.
            launch { OfflineAsr.warmUp(this@WakeService) }
            // 호출은 진동(onWake)으로만 알린다. 이름에 이어 말하든 잠깐 쉬고 말하든 열어 둔 마이크로 한 번에 받는다
            // (약 5.8초 안에 말을 시작해야 함). 호출어가 잡히기까지 시간차 동안 말한 앞부분은 hit.clip에 있으니
            // 이어 붙인다(앞에 붙은 이름은 stripWakeName이 뗀다).
            val pcm = captureUtterance(mic, hit.gate, waitChunks = 72)
            var text = pcm?.let { recognizePcm(input, hit.clip + it) }?.let { stripWakeName(it, s.assistantName) }
            if (pcm != null && (text == null || text.length < 2)) {
                // 말은 했는데 못 알아들은 경우: 한 번 더 듣는다.
                speaker.speakAndWait("다시 말씀해 주세요.")
                bubble.show("${s.assistantName} 듣는 중…")
                text = hear(input, hit.gate, waitChunks = 62, speaker, mic, pcmCapable.await())?.let { stripWakeName(it, s.assistantName) }
            }
            c.security = SecurityContext(locked = locked, voiceVerified = verified.await(), rulesEnabled = s.lockRulesEnabled)
            var first = true
            for (turn in 0 until MAX_TURNS) {
                if (text == null || text.length < 2) {
                    if (first) speaker.speakAndWait("잘 못 알아들었어요.")
                    break
                }
                first = false
                bubble.show("“$text”")
                val before = c.messages.value.size
                c.send(text)
                c.busy.first { !it }
                val reply = c.messages.value.drop(before).lastOrNull { !it.fromUser }?.text ?: break
                bubble.show(reply)
                reader.finishAndWait(reply)
                bubble.show("더 말씀하세요…")
                text = hear(input, hit.gate, waitChunks = 50, speaker, mic, pcmCapable.await())?.let { stripWakeName(it, s.assistantName) }
            }
        } finally {
            confirmJob.cancel()
            pcmCapable.cancel()
            mic.close()
            bubble.hide()
            input.stop()
            speaker.shutdown()
            if (c.busy.value) c.cancelCurrent()
            app.gate.setUiVisible(false)
            c.onDraft = savedDraft
            if (c.onReply == null) c.onReply = savedReply
            c.handsFreeActive = false
            c.security = SecurityContext()
            // 인식 모델(약 240MB)은 대화가 끝나면 내린다. 로딩 중일 수 있어 메인 스레드 밖에서.
            scope.launch(Dispatchers.Default) { OfflineAsr.release() }
            session = null
            paused = false
            reevaluate()
        }
    }

    private suspend fun confirmByVoice(
        req: ConfirmRequest, speaker: Speaker, input: SpeechInput, bubble: WakeBubble, gate: VoiceGate,
        mic: LiveMic, pcmCapable: Boolean,
    ) {
        repeat(2) {
            bubble.show("${req.title}? (네/아니요)")
            speaker.speakAndWait("${req.title}. ${req.detail.replace('\n', ' ')}. 실행할까?")
            val yn = hear(input, gate, waitChunks = 62, speaker, mic, pcmCapable)?.let(::parseYesNo)
            if (stillAsking(req) && yn != null) { app.controller.gate.answer(yn); return }
            if (!stillAsking(req)) return
        }
        app.controller.gate.answer(false)
    }

    /**
     * 못 알아들었을 때·답변 뒤 다음 한 마디를 듣는다. 녹음을 넘겨 인식할 수 있으면 열어 둔 마이크로 말이 끝나자마자
     * 받는다(마이크를 새로 열지 않아 첫마디가 안 잘린다). 안 되면 인식기가 직접 듣고, 준비되면 짧게 진동한다.
     */
    private suspend fun hear(
        input: SpeechInput, gate: VoiceGate, waitChunks: Int, speaker: Speaker, mic: LiveMic, pcmCapable: Boolean,
    ): String? {
        if (pcmCapable && !mic.closed) {
            repeat(2) { attempt ->
                // 말하는 동안 들어온 소리(우리 목소리)는 버리고, 스피커 끝자락 80ms도 건너뛴다.
                mic.drain()
                mic.read() ?: return null
                val pcm = captureUtterance(mic, gate, waitChunks) ?: return null
                recognizePcm(input, pcm)?.let { return it }
                // 말은 했는데 못 알아들은 경우: 한 번 더 묻는다.
                if (attempt == 0) speaker.speakAndWait("다시 말씀해 주세요.")
            }
            return null
        }
        // 인식기가 직접 마이크를 열어야 하니 우리 마이크는 닫는다.
        mic.close()
        return input.listenOnce(onReady = {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
        })
    }

    /** 이미 녹음한 말을 인식: 받아 둔 기기 내 인식기가 있으면 그걸로, 없으면 시스템 인식기에 넘긴다. */
    private suspend fun recognizePcm(input: SpeechInput, pcm: ShortArray): String? =
        if (OfflineAsr.isInstalled(this)) OfflineAsr.recognize(this, pcm) else input.recognize(pcm)

    private fun stillAsking(req: ConfirmRequest) = app.controller.gate.pending.value == req

    /** 안드로이드 12 이하용: 전체 화면 알림으로 핸즈프리 화면을 띄운다. */
    private fun showHandsFree() {
        val intent = Intent(this, HandsFreeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val alert = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_working)
            .setColor(ACCENT)
            .setContentTitle(app.settings.assistantName)
            .setContentText("듣고 있어요")
            .setCategory(Notification.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(ALERT_ID, alert)
        // 핸즈프리 화면이 끝내 안 뜨면 상태를 되돌리고 대기 재개
        scope.launch {
            delay(10_000)
            if (paused && session == null && !app.controller.handsFreeActive) {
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

    /** 상태 알림. 듣는 중·대화 중이면 깨어 있는 빌레, 그 밖엔 자는 빌레 아이콘. */
    private fun statusNotification(text: String, working: Boolean = true): Notification =
        Notification.Builder(this, CH_STATUS)
            .setSmallIcon(if (working) R.drawable.ic_stat_working else R.drawable.ic_stat_resting)
            .setColor(ACCENT)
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
        runCatching { nm.deleteNotificationChannel("wake_status_min") }
        // NONE: 포그라운드 서비스는 유지하되 알림창에도 안 보이게 숨긴다.
        // 다시 보려면 설정 → 알림 → 빌레 → '이름 호출 대기'를 켜면 된다.
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "이름 호출 대기", NotificationManager.IMPORTANCE_NONE))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "호출됨", NotificationManager.IMPORTANCE_HIGH))
    }

    companion object {
        private const val TAG = "WakeService"
        const val CH_STATUS = "wake_status_hidden"
        private const val CH_ALERT = "wake_alert"
        private const val NOTIF_ID = 10
        /** 빌레 금색(부상 장치 테). 알림 아이콘 배지 색. */
        private const val ACCENT = 0xFFC9A24A.toInt()
        const val ALERT_ID = 11
        private const val MAX_TURNS = 5
        private const val CALM_BATCH = 3
        private const val CALM_SLEEP_MS = 200L
        private const val DROP_REPORT_LATENCY_US = 5_000_000
        private const val ACTION_RESUME = "dev.eve.assistant.RESUME_WAKE"
        private const val ACTION_TICK = "dev.eve.assistant.WAKE_TICK"

        @Volatile private var appInFront = false

        const val HOLD_INTERPRET = "interpret"

        /** 마이크를 써야 해서 이름 호출 대기를 쉬게 하는 화면들(어시스턴트 창, 통역). */
        private val micHolders = MutableStateFlow<Set<String>>(emptySet())
        /** 이름 호출(대기·대화)이 열어 둔 마이크 수. [WakeMic]만 바꾼다. */
        internal val micUsers = MutableStateFlow(0)

        fun holdMic(who: String, on: Boolean) = micHolders.update { if (on) it + who else it - who }

        /** 이름 호출이 마이크를 놓을 때까지 기다린다(보통 0.3초 안, 길어도 1초). */
        suspend fun awaitMicFree() { withTimeoutOrNull(1_000) { micUsers.first { it <= 0 } } }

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

/** 이름 호출이 연 녹음기. [release]는 여러 번 불러도 한 번만 닫는다. */
private class WakeMic(val rec: AudioRecord) {
    private val released = AtomicBoolean()
    init { WakeService.micUsers.update { it + 1 } }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching { rec.stop() }
        rec.release()
        WakeService.micUsers.update { it - 1 }
    }
}

private fun readChunk(rec: AudioRecord, chunk: ShortArray): Boolean {
    var n = 0
    while (n < chunk.size) {
        val r = rec.read(chunk, n, chunk.size - n)
        if (r <= 0) return false
        n += r
    }
    return true
}

/**
 * 대화 동안 열어 두는 마이크. 별도 스레드가 80ms씩 계속 읽어 쌓아 두고(최근 약 20초) [read]로 꺼내 쓴다.
 * [close]하면 읽기를 멈추고 녹음기를 닫는다.
 */
private class LiveMic(private val mic: WakeMic) {
    private val rec = mic.rec
    private val ch = Channel<ShortArray>(256, BufferOverflow.DROP_OLDEST)
    @Volatile var closed = false
        private set

    init {
        Thread({
            try {
                val c = ShortArray(WakeEngine.CHUNK)
                while (!closed && readChunk(rec, c)) ch.trySend(c.copyOf())
            } finally {
                ch.close()
                mic.release()
            }
        }, "eve-live-mic").apply { isDaemon = true }.start()
    }

    /** 다음 80ms. 마이크가 닫혔으면 null. */
    suspend fun read(): ShortArray? = ch.receiveCatching().getOrNull()

    /** 쌓여 있던 소리를 버린다. */
    fun drain() { while (ch.tryReceive().isSuccess) Unit }

    fun close() {
        if (closed) return
        closed = true
        // 읽기 대기에서 빠져나오게 멈춘다. 해제는 읽는 스레드가 한다.
        runCatching { rec.stop() }
    }
}
