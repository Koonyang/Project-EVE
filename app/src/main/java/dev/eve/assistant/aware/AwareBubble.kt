package dev.eve.assistant.aware

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import dev.eve.assistant.access.EveAccessibilityService

/** 화면 인식 제안 말풍선. 누르면 onTap, 8초 지나면 저절로 사라진다. 메인 스레드에서 쓸 것. */
class AwareBubble(private val svc: EveAccessibilityService) {
    private var view: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hideLater = Runnable { hide() }

    fun show(text: String, ms: Long = SHOW_MS, onTap: () -> Unit) {
        hide()
        val tv = TextView(svc).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 8
            setPadding(40, 20, 40, 20)
            background = GradientDrawable().apply { cornerRadius = 60f; setColor(0xE0202020.toInt()) }
            setOnClickListener { hide(); onTap() }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 220
        }
        val wm = svc.getSystemService(WindowManager::class.java)
        if (runCatching { wm.addView(tv, lp) }.isSuccess) {
            view = tv
            handler.postDelayed(hideLater, ms)
        }
    }

    fun hide() {
        handler.removeCallbacks(hideLater)
        view?.let { v -> runCatching { svc.getSystemService(WindowManager::class.java).removeView(v) } }
        view = null
    }

    companion object { const val SHOW_MS = 8_000L }
}
