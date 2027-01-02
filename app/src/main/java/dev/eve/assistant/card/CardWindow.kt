package dev.eve.assistant.card

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import eve.core.card.CardKind

/** 카드의 버튼. [run]은 메인 스레드에서 불린다. */
class CardButton(val label: String, val run: () -> Unit)

/**
 * 빌레 카드 한 장.
 * @param label 이름 옆에 적는 종류("출발 알림").
 * @param buttons 마지막 것이 주 버튼.
 * @param onTap 카드 몸통을 눌렀을 때. 없으면 눌러도 그대로다.
 */
class Card(
    val key: String,
    val kind: CardKind,
    val label: String,
    val title: String?,
    val text: String?,
    val buttons: List<CardButton> = emptyList(),
    val holdMs: Long? = kind.holdMs,
    val onTap: (() -> Unit)? = null,
    /** 본문을 몇 줄까지 보일지. */
    val lines: Int = LINES,
) {
    companion object { const val LINES = 8 }
}

/** 카드를 그리는 접근성 창. 메인 스레드에서 쓸 것. */
internal class CardWindow(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val dp = context.resources.displayMetrics.density
    private var root: FrameLayout? = null
    private var key: String? = null
    private var since = 0L

    /** 못 띄우면 false. */
    fun show(card: Card, name: String): Boolean {
        val host = root ?: FrameLayout(context).also { v ->
            if (runCatching { wm.addView(v, params()) }.isFailure) return false
            root = v
        }
        val appeared = key != card.key
        if (appeared) since = SystemClock.uptimeMillis()
        key = card.key
        host.removeAllViews()
        val view = build(card, name)
        host.addView(view)
        // 투명하게 시작하지 않는다. 움직임이 안 그려지면 소리만 나고 카드는 안 보인다.
        if (appeared) {
            view.translationY = -24 * dp
            view.animate().translationY(0f).setDuration(220).start()
        }
        return true
    }

    fun hide() {
        root?.let { v -> runCatching { wm.removeView(v) } }
        root = null
        key = null
    }

    /** 막 바뀐 카드는 잠깐 안 눌린다. 다른 것을 누르려던 손가락이 새 카드의 버튼을 누르지 않게. */
    private fun guarded(run: () -> Unit) = View.OnClickListener { if (SystemClock.uptimeMillis() - since >= GUARD_MS) run() }

    private fun params() = WindowManager.LayoutParams(
        minOf(context.resources.displayMetrics.widthPixels - px(28), px(360)),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = statusBar()
        title = "빌레 카드"
    }

    private fun statusBar(): Int = if (Build.VERSION.SDK_INT < 30) px(28)
    else wm.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top

    private fun build(card: Card, name: String): View {
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
            clipChildren = false
            setPadding(px(16) + px(GLOW), px(24) + px(GLOW), px(16) + px(GLOW), px(13) + px(GLOW))
            background = NeonTube(dp, 20f, GLOW.toFloat(), Color.BLACK)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(line("$name · ${card.label}", 12f, CORE, bold = true, lines = 1).glowing().apply { setPadding(px(8), px(8), px(8), px(6)) }, wide(-px(8), -px(8), -px(6)))
            card.title?.let { addView(line(it, 16f, TEXT, bold = true, lines = 4)) }
            card.text?.let { if (card.title == null) addView(line(it, 15f, TEXT, bold = false, lines = card.lines)) else addView(line(it, 13f, SUB, bold = false, lines = card.lines)) }
            if (card.buttons.isNotEmpty()) addView(buttons(card.buttons), wide(-px(BUTTON_GLOW), 0, -px(BUTTON_GLOW)))
            card.onTap?.let { setOnClickListener(guarded(it)) }
        }
        return FrameLayout(context).apply {
            addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(34) - px(GLOW) })
            addView(Face(context, when (card.kind) { CardKind.ALARM -> 1.25f; CardKind.ASK -> 1f; CardKind.RESULT -> 0.35f }),
                FrameLayout.LayoutParams(px(58), px(58)).apply { leftMargin = px(12) + px(GLOW) })
        }
    }

    /** 주 버튼은 켜진 네온, 나머지는 꺼진 회색 선. */
    private fun buttons(list: List<CardButton>) = LinearLayout(context).apply {
        // 네온이 번질 자리만큼 바깥으로 넓힌다.
        setPadding(0, px(12) - px(BUTTON_GLOW), 0, 0)
        clipChildren = false
        list.forEachIndexed { i, b ->
            val main = i == list.lastIndex
            addView(line(b.label, 14f, if (main) CORE else TEXT, bold = true, lines = 2).apply {
                gravity = Gravity.CENTER
                minHeight = px(48)
                val pad = px(BUTTON_GLOW)
                setPadding(px(6) + pad, pad, px(6) + pad, pad)
                if (main) glowing()
                background = if (main) NeonTube(dp, 20f, BUTTON_GLOW.toFloat(), 0xFF0C1A26.toInt())
                else InsetDrawable(GradientDrawable().apply { cornerRadius = 20 * dp; setStroke(px(1), LINE) }, pad)
                setOnClickListener(guarded(b.run))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    /** 빛이 잘리지 않게 여백을 두고, 그만큼 바깥으로 넓혀 줄을 맞춘다. */
    private fun wide(side: Int, top: Int, bottom: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { setMargins(side, top, side, bottom) }

    private fun TextView.glowing() = apply { setShadowLayer(6 * dp, 0f, 0f, 0x80A1D1FC.toInt()) }

    private fun line(text: String, size: Float, color: Int, bold: Boolean, lines: Int) = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, px(2), 0, 0)
    }

    private fun px(v: Int) = (v * dp).toInt()

    /** 빌레 눈처럼 빛나는 네온관 테두리: 옅게 번지는 빛과 가는 하늘색 관. 바깥 [glow]dp는 빛이 번질 자리다. */
    private class NeonTube(private val dp: Float, private val corner: Float, private val glow: Float, private val inside: Int) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = inside }
        private fun tube(width: Float, color: Int, blur: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = width * dp
            this.color = color
            if (blur > 0) maskFilter = BlurMaskFilter(blur * dp, BlurMaskFilter.Blur.NORMAL)
        }
// 가까이 보면 보이고 스치면 빛만 느껴질 만큼 가늘고 옅게.
        private val lights = listOf(tube(2f, 0x5A4FA8F5, glow * 0.5f), tube(0.8f, 0xB3A1D1FC.toInt()))

        override fun draw(canvas: Canvas) {
            val box = RectF(bounds).apply { inset(glow * dp, glow * dp) }
            val r = minOf(corner * dp, box.height() / 2)
            canvas.drawRoundRect(box, r, r, fill)
            lights.forEach { canvas.drawRoundRect(box, r, r, it) }
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class Face(context: Context, private val eyes: Float) : View(context) {
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) = VilleFaceArt.draw(canvas, width.toFloat(), eyes)
    }

    companion object {
        const val GUARD_MS = 500L
        /** 테두리와 주 버튼의 빛이 번지는 폭(dp). */
        private const val GLOW = 12
        private const val BUTTON_GLOW = 5
        /** 네온 심지. 빌레 눈 가운데와 같은 색. */
        private const val CORE = 0xFFE6F5FF.toInt()
        private const val TEXT = 0xFFF5F5F2.toInt()
        private const val SUB = 0xFFB5B5B2.toInt()
        private const val LINE = 0xFF6E6E6E.toInt()
    }
}
