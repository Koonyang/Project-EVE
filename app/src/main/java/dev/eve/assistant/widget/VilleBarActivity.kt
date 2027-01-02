package dev.eve.assistant.widget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.eve.assistant.EveApp
import dev.eve.assistant.MainActivity
import dev.eve.assistant.perk.BarcodeActivity
import dev.eve.assistant.ui.ChatController
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.voice.VoiceHelper
import dev.eve.assistant.wake.MicShare
import eve.core.card.BarCard
import eve.core.perk.Perk
import eve.core.widget.Box
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 홈 위젯에서 늘어나는 말하기 바. 위성 자리에 투명한 창을 겹쳐 놓고, 거기서 튀어나오는 빌레를 그린다.
 * 대화는 앱·어시스턴트 창과 같은 것을 이어 쓴다.
 * 위젯을 톡톡 두 번 누르면 앱을 연다. 첫 번은 기다리지 않고 바로 바를 띄우고, 두 번째는 이 창이나 위젯 중 눌린 쪽에서 받는다.
 */
class VilleBarActivity : ComponentActivity() {
    private val app get() = application as EveApp
    private lateinit var voice: VoiceHelper
    private var closing by mutableStateOf(false)
    private var started = false
    private var openedAt = 0L
    private var cell: Box? = null
    private var panel by mutableStateOf<BarPanel?>(null)
    private val stage = object : ChatController.Stage {
        override fun clear() { panel = null }
        override fun card(card: BarCard) { if (!closing) panel = BarPanel.Info(card) }
        override fun barcode(perk: Perk): Boolean {
            val code = perk.code ?: return false
            if (closing) return false
            panel = BarPanel.Code(perk.id, perk.name, code)
            return true
        }
    }
    /** 거절하면 듣기를 시작하며 허용하는 방법을 알려 준다. */
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { listen() }
    private val widgetId get() = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openedAt = SystemClock.uptimeMillis()
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        app.controller.stopScreen()
        voice = VoiceHelper(this, app.controller)
        lifecycleScope.launch { app.controller.launched.collect { finish() } }
        // 듣기를 시작하기 전에 잡아 둬야 마이크 권한 안내 같은 첫 말을 놓치지 않는다.
        val before = app.controller.messages.value.lastOrNull()
        cell = intent.sourceBounds?.let { Box(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        VilleWidget.showSatellite(this, widgetId, false)
        setContent {
            EveTheme {
                BackHandler { close() }
                VilleBar(
                    app, voice, cell, before, panel, closing,
                    onClose = ::close,
                    onClosed = ::finish,
                    onOpenApp = ::openApp,
                    onBarcode = ::bright,
                    onBigBarcode = { startActivity(BarcodeActivity.intent(this, it)); finish() },
                )
            }
        }
    }

    /** 창이 뜨기 전에 두 번째로 눌러 위젯이 또 눌린 경우. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!closing) openApp()
    }

    /** 창이 위젯을 덮은 뒤에 두 번째로 누른 경우. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!closing && ev.actionMasked == MotionEvent.ACTION_DOWN && ev.eventTime - openedAt < DOUBLE_TAP_MS &&
            cell?.let { ev.rawX in it.left..it.right && ev.rawY in it.top..it.bottom } != false) {
            openApp()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    /** 홈 화면의 앱 아이콘처럼 연다. 이미 떠 있으면 보던 화면 그대로 앞으로 온다. */
    private fun openApp() {
        close()
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClass(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /** 계산대에서 찍히게 가장 밝게 하고, 번호가 화면 캡처에 남지 않게 한다. */
    private fun bright(on: Boolean) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (on) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** 듣기와 읽기를 멈추고 줄어든다. 하던 일은 이어서 한다(어시스턴트 창을 닫을 때와 같다). */
    private fun close() {
        if (closing) return
        closing = true // 위젯은 빌레가 다 사라진 뒤 finish에서 되돌린다. 먼저 되돌리면 얼굴이 둘로 보인다.
        voice.detach()
    }

    override fun finish() {
        VilleWidget.showSatellite(this, widgetId, true)
        super.finish()
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) overridePendingTransition(0, 0)
    }

    override fun onStart() {
        super.onStart()
        MicShare.hold(MicShare.WIDGET, true)
        app.gate.setUiVisible(true)
        voice.attach()
        app.controller.stage = stage
        if (!started) {
            started = true
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
            else askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** 위젯을 누른 것이 곧 말하겠다는 뜻이다. 앞서 시킨 일이 아직 안 끝났으면 끝나는 대로 듣는다. */
    private fun listen() {
        lifecycleScope.launch {
            app.controller.busy.first { !it }
            voice.speaking.first { !it }
            if (!closing) voice.startListening()
        }
    }

    override fun onStop() {
        voice.detach()
        if (app.controller.stage === stage) app.controller.stage = null
        app.gate.setUiVisible(false)
        MicShare.hold(MicShare.WIDGET, false)
        super.onStop()
        finish()
    }

    override fun onDestroy() {
        voice.shutdown()
        super.onDestroy()
    }

    companion object {
        /** 첫 번째 누름은 홈 화면이 받아 때를 모르므로, 창이 뜬 때부터 잰다. */
        private const val DOUBLE_TAP_MS = 500L

        fun intent(context: Context, widgetId: Int): Intent = Intent(context, VilleBarActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
    }
}
