package dev.eve.assistant.access

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** 녹화 중 화면 위에 뜨는 "완료 / 취소" 버튼. */
class RecordOverlay(private val service: AccessibilityService, onDone: () -> Unit, onCancel: () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val count = TextView(service).apply {
        setTextColor(Color.WHITE)
        setPadding(24, 0, 24, 0)
        text = "녹화 중 · 0단계"
    }
    private val view = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(16, 8, 16, 8)
        background = GradientDrawable().apply { cornerRadius = 48f; setColor(0xCC202020.toInt()) }
        addView(count)
        addView(Button(service).apply { text = "■ 완료"; setOnClickListener { onDone() } })
        addView(Button(service).apply { text = "✕ 취소"; setOnClickListener { onCancel() } })
    }
    private var shown = false

    fun show() {
        if (shown) return
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 120
        }
        wm.addView(view, lp)
        shown = true
    }

    fun setCount(n: Int) { count.text = "녹화 중 · ${n}단계" }

    fun hide() {
        if (!shown) return
        runCatching { wm.removeView(view) }
        shown = false
    }
}
