package dev.eve.assistant.gauge

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.eve.assistant.EveApp
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.ui.GaugeScreen
import dev.eve.assistant.voice.Speaker
import eve.core.gauge.CountOp
import eve.core.gauge.Counter
import eve.core.gauge.GaugeKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** 나침반·수평기·계수기·자. 계수기일 때는 볼륨 키로 센다. */
class GaugeActivity : ComponentActivity() {
    private val app get() = application as EveApp
    private var kind by mutableStateOf(GaugeKind.COMPASS)
    private var speaker: Speaker? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        counted.value = app.settings.counter
        read(intent, fresh = savedInstanceState == null)
        setContent { EveTheme { GaugeScreen(app.settings, kind, onKind = { kind = it }, onCount = ::count, onClose = ::finish) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); read(intent, fresh = true) }

    private fun read(i: Intent, fresh: Boolean) {
        kind = GaugeKind.entries.firstOrNull { it.name == i.getStringExtra(KIND) } ?: kind
        val say = i.getStringExtra(SAY)?.takeIf { fresh } ?: return
        lifecycleScope.launch {
            delay(SETTLE_MS)
            // 이 화면이 뜨면 대화창이 닫히면서 답도 끊긴다. 이름을 불러 하는 대화는 안 끊기므로 겹치지 않게 둔다.
            if (!app.controller.handsFreeActive) (speaker ?: Speaker(this@GaugeActivity, app.settings).also { speaker = it }).speak(say)
        }
    }

    private fun count(op: CountOp, amount: Int) { Counter.next(app.settings.counter, op, amount).let { app.settings.counter = it; counted.value = it } }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val step = step(keyCode) ?: return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) count(CountOp.ADD, step)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = step(keyCode) != null || super.onKeyUp(keyCode, event)

    private fun step(key: Int): Int? = if (kind != GaugeKind.COUNTER) null else when (key) {
        KeyEvent.KEYCODE_VOLUME_UP -> 1
        KeyEvent.KEYCODE_VOLUME_DOWN -> -1
        else -> null
    }

    override fun onDestroy() { speaker?.shutdown(); super.onDestroy() }

    companion object {
        private const val KIND = "kind"
        private const val SAY = "say"
        private const val SETTLE_MS = 700L

        /** 화면을 보는 동안 말로 세도 바로 바뀌게. 저장은 설정에 한다. */
        val counted = MutableStateFlow(0)

        /** @param say 화면이 뜬 뒤 읽어 줄 답. */
        fun intent(c: Context, kind: GaugeKind, say: String? = null): Intent =
            Intent(c, GaugeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(KIND, kind.name).putExtra(SAY, say)
    }
}
