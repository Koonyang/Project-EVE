package dev.eve.assistant.wake

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import dev.eve.assistant.access.EveAccessibilityService

/**
 * 이름 호출 대화 중 화면 위쪽에 뜨는 작은 말풍선. 누르면 대화를 끝낸다.
 * 접근성 서비스가 꺼져 있으면 아무것도 띄우지 않는다(목소리만으로 진행). 메인 스레드에서 쓸 것.
 */
class WakeBubble(private val onTap: () -> Unit) {
    private var wm: WindowManager? = null
    private var view: TextView? = null

    fun show(text: String) {
        view?.let { it.text = text; return }
        val svc = EveAccessibilityService.instance ?: return
        val tv = TextView(svc).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 3
            setPadding(40, 20, 40, 20)
            background = GradientDrawable().apply { cornerRadius = 60f; setColor(0xE0202020.toInt()) }
            setOnClickListener { onTap() }
        }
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
        val m = svc.getSystemService(WindowManager::class.java)
        if (runCatching { m.addView(tv, lp) }.isSuccess) {
            wm = m
            view = tv
        }
    }

    fun hide() {
        view?.let { v -> runCatching { wm?.removeView(v) } }
        view = null
        wm = null
    }
}
