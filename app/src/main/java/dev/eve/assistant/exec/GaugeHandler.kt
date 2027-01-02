package dev.eve.assistant.exec

import android.app.KeyguardManager
import android.content.Context
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.gauge.GaugeActivity
import dev.eve.assistant.gauge.headingNow
import eve.core.Action
import eve.core.gauge.Compass
import eve.core.gauge.Counter
import eve.core.gauge.GaugeKind
import eve.core.gauge.GaugeText

/** 나침반·계수기·수평기·자. */
class GaugeHandler(private val context: Context, private val launcher: Launcher, private val settings: SecureSettings) {
    suspend fun run(a: Action.Gauge): String = when (a) {
        is Action.FindDirection -> direction(a)
        is Action.Count -> Counter.next(settings.counter, a.op, a.amount).let { settings.counter = it; GaugeActivity.counted.value = it; Counter.answer(it) }
        is Action.OpenGauge -> open(a.kind, null) ?: GaugeText.opened(a.kind)
    }

    private suspend fun direction(a: Action.FindDirection): String {
        val h = headingNow(context) ?: return GaugeText.NO_SENSOR
        val said = Compass.answer(h.degrees, a.to, h.trueNorth, h.sure)
        // 잠겨 있으면 화면은 안 보이니 말만 한다.
        if (!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) open(GaugeKind.COMPASS, said)
        return said
    }

    private suspend fun open(kind: GaugeKind, say: String?): String? = launcher.start(GaugeActivity.intent(context, kind, say), launches = true)
}
