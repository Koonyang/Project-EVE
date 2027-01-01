package dev.eve.assistant.card

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation

/** 앱 아이콘과 같은 빌레 얼굴. 앱 화면, 카드, 알림이 모두 이 그림을 쓴다. */
object VilleFaceArt {
    /** 빌레의 상징색(하늘색). */
    const val ACCENT = 0xFFA1D1FC.toInt()
    /** 그림 한 변. 구체 반지름은 70. */
    private const val SIDE = 176f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val porcelain = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(-20f, -31f, 109f,
            intArrayOf(Color.WHITE, 0xFFF1F0EC.toInt(), 0xFFCFCCC4.toInt(), 0xFF9C998F.toInt()), floatArrayOf(0f, 0.45f, 0.8f, 1f), Shader.TileMode.CLAMP)
    }
    private val visor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, -30f, 0f, 28f,
            intArrayOf(Color.BLACK, 0xFF0E1016.toInt(), 0xFF22252E.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    }
    private val earOuter = Path().apply { moveTo(-11f, 6f); quadTo(-13f, -22f, 0f, -30f); quadTo(13f, -22f, 11f, 6f); close() }
    private val earInner = Path().apply { moveTo(-4f, -6f); quadTo(-4f, -20f, 0f, -24f); quadTo(4f, -20f, 4f, -6f); close() }

    /** [size]px 정사각형에 그린다. [eyes]는 눈을 뜬 정도(1이 보통), [look]은 눈길(좌우). 여러 스레드에서 불려도 된다. */
    fun draw(c: Canvas, size: Float, eyes: Float = 1f, look: Float = 0f) {
        ears(c, size)
        ball(c, size)
        visor(c, size, eyes, look)
    }

    /** 구체 가운데의 높이와 반지름. 그림 한 변에 대한 비율이다. */
    const val CENTER_Y = 0.56f
    const val RADIUS = 70f / SIDE

    /** 몸이 따로 늘어나는 곳([dev.eve.assistant.widget.VilleBar])은 귀 → 몸 → 눈 순서로 나눠 그린다. */
    @Synchronized
    fun ears(c: Canvas, size: Float, left: Boolean = true, right: Boolean = true) = c.centered(size) {
        for (side in listOfNotNull((-56f).takeIf { left }, 36f.takeIf { right })) withRotation(side) { withTranslation(0f, -60f) {
            drawPath(earOuter, paint(0xFFE2E0DA.toInt()))
            drawPath(earInner, paint(0xFF0E1016.toInt()))
        } }
    }

    @Synchronized
    fun ball(c: Canvas, size: Float, alpha: Float = 1f) = c.centered(size) {
        porcelain.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        drawCircle(0f, 0f, 70f, porcelain)
    }

    @Synchronized
    fun visor(c: Canvas, size: Float, eyes: Float = 1f, look: Float = 0f) = c.centered(size) {
        withTranslation(7f, -6f) { withRotation(-9f) {
            drawRoundRect(-53f, -30f, 53f, 28f, 26f, 26f, paint(0xFFB8B4AB.toInt()))
            drawRoundRect(-51f, -28f, 51f, 26f, 24f, 24f, visor)
            for (x in listOf(-13f, 21f)) {
                val h = 26f * eyes
                bar(x + look, 22f, h + 8f, 0x38A1D1FC)
                bar(x + look, 14f, h, ACCENT)
                bar(x + look, 8f, (h - 6f).coerceAtLeast(1.5f), 0xFFE6F5FF.toInt())
            }
        } }
    }

    /** 원점은 구체 가운데. 귀까지 들어가게 조금 내려 그린다. */
    private inline fun Canvas.centered(size: Float, block: Canvas.() -> Unit) {
        val saved = save()
        translate(size / 2, size * CENTER_Y)
        scale(size / SIDE, size / SIDE)
        block()
        restoreToCount(saved)
    }

    private fun Canvas.bar(x: Float, w: Float, h: Float, color: Int) {
        val r = minOf(w, h) / 2
        drawRoundRect(x - w / 2, -2f - h / 2, x + w / 2, -2f + h / 2, r, r, paint(color))
    }

    private fun paint(color: Int) = fill.apply { this.color = color }

    /** 알림에 붙이는 얼굴. 흰 알림 바탕에서도 보이게 검은 원에 담는다. */
    fun badge(px: Int): Bitmap = createBitmap(px, px).also { b ->
        val c = Canvas(b)
        c.drawCircle(px / 2f, px / 2f, px / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
        c.withTranslation(px * 0.07f, px * 0.05f) { draw(this, px * 0.86f) }
    }
}
