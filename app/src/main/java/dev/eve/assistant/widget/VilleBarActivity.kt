package dev.eve.assistant.widget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 홈 위젯에서 늘어나는 말하기 바. 위젯은 스스로 커질 수 없어서, 투명한 창을 위젯 자리에 겹쳐 놓고 여기서 그린다.
 * 대화는 앱·어시스턴트 창과 같은 것을 이어 쓴다.
 */
class VilleBarActivity : ComponentActivity() {
    private val app get() = application as EveApp
    private lateinit var voice: VoiceHelper
    private var closing by mutableStateOf(false)
    private var started = false
    /** 위젯 얼굴의 자리를 정확히 아는지. */
    private var exact = false
    private var leaving = false
    /**
     * 창이 다 열렸는지. 전환을 꺼도 삼성 홈은 창을 작게 줄였다 키우며 열어서, 그 전에 그리면
     * 위젯 얼굴 옆에 작은 빌레가 하나 더 보인다. 그동안은 비워 둔다.
     */
    private val opened = CompletableDeferred<Unit>()
    /** 바를 그리는지. 안 그리는 동안에도 누르는 것은 받는다. */
    private var shown by mutableStateOf(false)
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
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        app.controller.stopScreen()
        voice = VoiceHelper(this, app.controller)
        lifecycleScope.launch { app.controller.launched.collect { finish() } }
        // 듣기를 시작하기 전에 잡아 둬야 마이크 권한 안내 같은 첫 말을 놓치지 않는다.
        val before = app.controller.messages.value.lastOrNull()
        val cell = intent.sourceBounds?.let { Box(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
        val scale = cell?.let { VilleWidget.scale(this, it) }
        exact = scale != null
        // 창이 흐려지며 바뀌면 그동안 얼굴이 둘로 보인다.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        lifecycleScope.launch {
            withTimeoutOrNull(OPEN_MS) { opened.await() }
            if (closing) return@launch
            // 자리를 정확히 알면 겹쳐 그린 뒤에 위젯 얼굴을 끈다([coverFace]). 모르면 위젯 얼굴이 사라진 뒤에 그린다.
            if (!exact) {
                VilleWidget.showFace(this@VilleBarActivity, widgetId, false)
                delay(SWAP_MS)
            }
            if (!closing) shown = true
        }
        setContent {
            EveTheme {
                BackHandler { close() }
                VilleBar(
                    app, voice, cell, scale ?: 1f, shown, before, panel, closing,
                    onDrawn = ::coverFace,
                    onClose = ::close,
                    onClosed = ::handBack,
                    onOpenApp = { startActivity(Intent(this, MainActivity::class.java)); finish() },
                    onBarcode = ::bright,
                    onBigBarcode = { startActivity(BarcodeActivity.intent(this, it)); finish() },
                )
            }
        }
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        opened.complete(Unit)
    }

    /** 바가 위젯 얼굴을 덮었으니 이제 끈다. 먼저 끄면 창이 그려지기 전까지 얼굴이 사라졌다 튀어나온다. */
    private suspend fun coverFace() {
        if (!exact) return
        VilleWidget.showFace(this, widgetId, false)
        delay(SWAP_MS)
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
        closing = true
        voice.detach()
    }

    /** 다 줄어들었다. 위젯 얼굴에 자리를 넘기고 사라진다. */
    private fun handBack() {
        if (leaving) return
        leaving = true
        lifecycleScope.launch {
            if (exact) {
                // 같은 자리에 겹쳐 있으니 위젯 얼굴이 켜진 뒤 사라지면 깜빡이지 않는다.
                VilleWidget.showFace(this@VilleBarActivity, widgetId, true)
                delay(SWAP_MS)
            }
            // 창이 줄어들며 닫혀도 작은 빌레가 보이지 않게 비우고 사라진다.
            shown = false
            delay(FRAME_MS)
            finish()
        }
    }

    override fun finish() {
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
        VilleWidget.showFace(this, widgetId, true)
        voice.shutdown()
        super.onDestroy()
    }

    companion object {
        /** 위젯 얼굴을 켜고 끄는 것이 홈 화면에 나타나기까지. */
        private const val SWAP_MS = 120L
        /** 창이 다 열렸다는 알림을 기다리는 가장 긴 시간. 안 오면 그냥 그린다. */
        private const val OPEN_MS = 900L
        /** 빈 화면이 한 번 그려지기까지. */
        private const val FRAME_MS = 34L

        fun intent(context: Context, widgetId: Int): Intent = Intent(context, VilleBarActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
    }
}
