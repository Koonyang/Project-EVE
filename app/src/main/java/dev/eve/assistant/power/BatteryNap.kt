package dev.eve.assistant.power

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.power.Nap
import eve.core.power.NapMove
import eve.core.power.NapPhase
import eve.core.power.PowerNow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 배터리가 얼마 없으면 절전을 물어 켜고, 절전인 동안 빌레도 잔다(이름 호출·화면과 알림 읽기를 쉼). 언제 할지는 [Nap]이 정한다.
 * 앱이 떠 있는 동안만 배터리를 본다(접근성이나 이름 호출이 켜져 있으면 늘 떠 있다). 메인 스레드에서만 쓴다.
 */
class BatteryNap(private val app: EveApp) {
    private val s get() = app.settings
    private var percent = 100
    private var charging = false
    private var job: Job? = null
    private val _asleep by lazy { MutableStateFlow(s.napPhase == NapPhase.ASLEEP) }

    /** 자는 중인지. 스스로 듣거나 읽는 기능은 이때 쉰다. */
    val asleep: StateFlow<Boolean> get() = _asleep.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level < 0 || scale <= 0) return // 못 읽은 값을 0%로 치지 않는다
                percent = level * 100 / scale
                charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
            check()
        }
    }

    fun start() {
        app.registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        })
    }

    fun setEnabled(on: Boolean) { s.batteryNapEnabled = on; check() }

    /** adb로 권한을 받았는지. 없으면 절전 설정 화면을 열어 사람이 켠다. */
    fun canSwitch(): Boolean = app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun saving() = app.getSystemService(PowerManager::class.java).isPowerSaveMode

    private fun check() {
        val (phase, move) = Nap.next(s.napPhase, PowerNow(percent, charging, saving()), s.batteryNapEnabled)
        go(phase)
        when (move) {
            NapMove.NONE -> Unit
            NapMove.ASK -> ask()
            NapMove.WITHDRAW -> { job?.cancel(); cancel() }
            NapMove.SLEEP -> { cancel(); VilleCards.result(app, "절전 모드예요. 저도 잘게요. 충전하면 일어날게요.") }
            NapMove.WAKE -> { cancel(); VilleCards.result(app, "일어났어요.") }
        }
    }

    private fun go(phase: NapPhase) {
        if (phase != s.napPhase) s.napPhase = phase
        _asleep.value = phase == NapPhase.ASLEEP
    }

    /** 승인. 절전이 정말 켜진 걸 본 뒤에 잔다. */
    fun approve() {
        cancel()
        if (s.napPhase != NapPhase.ASKED) return // 그 사이 충전을 시작했거나 두 번 누름
        go(NapPhase.WAITING)
        check() // 물어본 뒤 직접 켰으면 바로 잔다
        if (!canSwitch() || s.napPhase != NapPhase.WAITING) return
        job = app.scope.launch {
            runCatching { Settings.Global.putInt(app.contentResolver, LOW_POWER, 1) }
                .onFailure { Log.w("BatteryNap", "switch failed: ${it.javaClass.simpleName}") }
            repeat(CHECKS) {
                if (s.napPhase != NapPhase.WAITING) return@launch
                delay(CHECK_MS)
                check()
            }
            if (s.napPhase == NapPhase.WAITING) failed()
        }
    }

    /** 다시 묻는 것은 충전한 다음이다. */
    fun decline() = cancel()

    private fun cancel() = VilleNotices.cancel(app, null, ID)

    private fun ask() {
        val title = "배터리 $percent% 남았어요"
        val text = "절전 모드로 바꾸고 저도 잘까요?" + if (canSwitch()) "" else " 절전 설정 화면을 열어 드릴게요."
        // 권한이 있으면 잠금을 풀지 않아도 되게 화면 없이 처리한다. 설정 화면은 알림에서 바로 여는 화면만 열 수 있다.
        val yes = if (canSwitch()) PendingIntent.getBroadcast(app, 1, Intent(app, NapReceiver::class.java).setAction(YES), FLAGS) else settings()
        val no = PendingIntent.getBroadcast(app, 0, Intent(app, NapReceiver::class.java), FLAGS)
        VilleNotices.post(app, VilleChannel.BATTERY, null, ID,
            VilleNotices.builder(app, VilleChannel.BATTERY, title, text, "배터리가 얼마 안 남았어요").setAutoCancel(false)
                .addAction(Notification.Action.Builder(null, "아니요", no).build())
                .addAction(Notification.Action.Builder(null, "네", yes).build()),
            title, text, listOf(VilleNotices.press("아니요", null, ID, no), VilleNotices.press("네", null, ID, yes)))
    }

    private fun failed() {
        val title = "절전 모드를 켜지 못했어요"
        val text = "설정에서 직접 켜 주시면 저도 잘게요."
        VilleNotices.post(app, VilleChannel.BATTERY, null, ID,
            VilleNotices.builder(app, VilleChannel.BATTERY, title, text, "배터리가 얼마 안 남았어요").setContentIntent(settings()),
            title, text, listOf(VilleNotices.close(null, ID), VilleNotices.press("설정 열기", null, ID, settings())))
    }

    private fun settings() = PendingIntent.getActivity(app, 2, Intent(app, NapActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)

    companion object {
        const val ID = 0x5F
        internal const val YES = "yes"
        /** 안드로이드 설정 앱이 절전을 켤 때 쓰는 값. */
        const val LOW_POWER = "low_power"
        const val GRANT = "adb shell pm grant dev.eve.assistant android.permission.WRITE_SECURE_SETTINGS"
        private const val CHECKS = 10
        private const val CHECK_MS = 300L
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

class NapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val nap = (context.applicationContext as EveApp).nap
        if (intent.action == BatteryNap.YES) nap.approve() else nap.decline()
    }
}

/** 승인을 받고 절전 설정 화면을 연다. 거기서 켜면 빌레가 잔다. */
class NapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as EveApp).nap.approve()
        runCatching { startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) }
            .recoverCatching { startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
        finish()
    }
}
