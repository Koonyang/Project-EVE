package dev.eve.assistant.access

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** AI 화면 조작 중 아래쪽에 뜨는 진행 표시 + 중지 버튼. 위험 버튼 확인도 여기서 받는다. 메인 스레드에서 만들 것. */
class ScreenOverlay(private val service: AccessibilityService, onStop: () -> Unit) {
    private companion object {
        const val CONFIRM_MS = 20_000L
        const val PASS_SETTLE_MS = 120L
        const val GESTURE_SETTLE_MS = 400L
    }

    private val wm = service.getSystemService(WindowManager::class.java)
    private val status = TextView(service).apply {
        setTextColor(Color.WHITE)
        setPadding(24, 8, 24, 8)
        maxLines = 2
        text = "빌레 조작 중"
    }
    private var pending: CompletableDeferred<Boolean>? = null
    private val stop = Button(service).apply { text = "■ 중지"; setOnClickListener { onStop() } }
    private val yes = Button(service).apply { text = "예"; visibility = View.GONE; setOnClickListener { pending?.complete(true) } }
    private val no = Button(service).apply { text = "아니오"; visibility = View.GONE; setOnClickListener { pending?.complete(false) } }
    private val view = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(16, 8, 16, 8)
        background = GradientDrawable().apply { cornerRadius = 48f; setColor(0xCC202020.toInt()) }
        addView(status)
        addView(LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(yes)
            addView(no)
            addView(stop)
        })
    }
    private var shown = false
    private var lp: WindowManager.LayoutParams? = null

    fun show() {
        if (shown) return
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 160
        }
        wm.addView(view, lp)
        this.lp = lp
        shown = true
    }

    private fun setPassThrough(on: Boolean) {
        val p = lp ?: return
        if (!shown) return
        p.alpha = if (on) 0f else 1f
        p.flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { wm.updateViewLayout(view, p) }
    }

    /** 실제 터치·스크린샷 동안 잠깐 투명+터치 통과로 둔다(오버레이가 터치를 가로채거나 캡처에 찍히지 않도록). */
    suspend fun <T> passThroughWhile(block: suspend () -> T): T {
        withContext(Dispatchers.Main) { setPassThrough(true) }
        delay(PASS_SETTLE_MS)
        try {
            val r = block()
            delay(GESTURE_SETTLE_MS) // dispatchGesture는 비동기라 터치가 끝날 때까지 통과 상태 유지
            return r
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { setPassThrough(false) }
        }
    }

    fun setProgress(step: Int, max: Int, line: String) {
        view.post { if (pending == null) status.text = "빌레 조작 중 · $step/$max · $line" }
    }

    /** "'{label}' 누를까요?" 예/아니오. 20초 무응답이면 아니오. */
    suspend fun confirm(label: String): Boolean = withContext(Dispatchers.Main) {
        val d = CompletableDeferred<Boolean>()
        pending = d
        status.text = "'$label' 누를까요?"
        yes.visibility = View.VISIBLE
        no.visibility = View.VISIBLE
        try {
            withTimeoutOrNull(CONFIRM_MS) { d.await() } ?: false
        } finally {
            pending = null
            yes.visibility = View.GONE
            no.visibility = View.GONE
            status.text = "빌레 조작 중"
        }
    }

    fun hide() {
        pending?.complete(false)
        if (!shown) return
        runCatching { wm.removeView(view) }
        shown = false
    }
}
