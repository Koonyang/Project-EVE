package dev.eve.assistant.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager

/**
 * 녹화 중 화면 전체를 덮는 투명 막. 앱이 클릭 신호를 안 보내도 손가락 위치를 직접 받는다.
 * 손을 떼면 [onTap](짧은 탭) 또는 [onSwipe](쓸어 넘기기)를 부른 뒤, 막을 잠깐 통과 상태로 바꾸고 같은 동작을 실제 터치로 앱에 넘긴다.
 * 손을 뗀 뒤에 넘기므로 스크롤은 한 번에 끊어서 움직인다.
 */
class TouchRecorder(
    private val service: AccessibilityService,
    /** 화면 좌표. 녹화하지 않을 곳(키보드 등)이면 호출 쪽에서 무시. */
    private val onTap: (x: Int, y: Int) -> Unit,
    /** 쓸어 넘기기(스크롤). 시작·끝 화면 좌표와 걸린 시간. */
    private val onSwipe: (x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) -> Unit,
) {
    private companion object {
        const val PASS_DELAY_MS = 60L
        const val MAX_STROKE_MS = 10_000L
        const val LONG_PRESS_MS = 500L
    }

    private val wm = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    )
    private var shown = false
    private var passing = false

    private var path: Path? = null
    private var downAt = 0L
    private var startX = 0f
    private var startY = 0f
    private var moved = false

    private val view = object : View(service) {
        @Suppress("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (passing) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downAt = e.eventTime
                    startX = e.rawX; startY = e.rawY
                    moved = false
                    path = Path().apply { moveTo(e.rawX, e.rawY) }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - startX) > slop || Math.abs(e.rawY - startY) > slop) moved = true
                    if (moved) path?.lineTo(e.rawX, e.rawY)
                }
                MotionEvent.ACTION_UP -> {
                    val p = path ?: return true
                    path = null
                    val ms = (e.eventTime - downAt).coerceIn(1L, MAX_STROKE_MS)
                    if (moved) {
                        p.lineTo(e.rawX, e.rawY)
                        onSwipe(startX.toInt(), startY.toInt(), e.rawX.toInt(), e.rawY.toInt(), ms)
                    } else if (ms < LONG_PRESS_MS) onTap(startX.toInt(), startY.toInt())
                    passThrough(p, if (moved) ms else ms.coerceAtMost(LONG_PRESS_MS + 300))
                }
                MotionEvent.ACTION_CANCEL -> path = null
            }
            return true
        }
    }

    fun show() {
        if (shown) return
        wm.addView(view, lp)
        shown = true
    }

    fun hide() {
        main.removeCallbacksAndMessages(null)
        if (!shown) return
        runCatching { wm.removeView(view) }
        shown = false
    }

    /** 막을 통과 상태로 바꾸고(안 그러면 넘긴 터치가 다시 막에 걸림) 실제 터치를 보낸 뒤 되돌린다. */
    private fun passThrough(p: Path, ms: Long) {
        passing = true
        setTouchable(false)
        main.postDelayed({
            if (!shown) return@postDelayed
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
            val cb = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) = restore()
                override fun onCancelled(d: GestureDescription?) = restore()
            }
            if (!service.dispatchGesture(g, cb, main)) restore()
        }, PASS_DELAY_MS)
    }

    private fun restore() {
        main.postDelayed({
            passing = false
            setTouchable(true)
        }, PASS_DELAY_MS)
    }

    private fun setTouchable(on: Boolean) {
        if (!shown) return
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(view, lp) }
    }
}
