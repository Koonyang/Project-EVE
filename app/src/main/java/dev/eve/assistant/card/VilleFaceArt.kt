package dev.eve.assistant.card

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import dev.eve.assistant.R
import eve.core.widget.FaceScreen
import kotlin.math.roundToInt

/** 앱 아이콘과 같은 빌레 얼굴. 앱 화면, 카드, 알림이 모두 이 그림을 쓴다. */
object VilleFaceArt {
    /** 빌레의 상징색(하늘색). */
    const val ACCENT = 0xFFA1D1FC.toInt()
    /** 그림 한 변. 구체 반지름은 70. */
    private const val SIDE = 176f
    private const val GLOW = 7

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    /** 눈동자: 위가 밝고 아래로 갈수록 상징색이 짙어진다. */
    private val iris = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, -15f, 0f, 11f, 0xFFBFE2FF.toInt(), 0xFF6DB8F8.toInt(), Shader.TileMode.CLAMP)
    }
    private val layer = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** 재질을 미리 계산해 둔 그림(tools/face/render.py). 눈은 움직여서 여기서 그린다. */
    private var earsArt: Bitmap? = null
    private var ballArt: Bitmap? = null
    /** 몸과 같지만 알갱이가 없다. 늘려 그리는 데 쓴다. */
    private var bodyArt: Bitmap? = null
    private var visorArt: Bitmap? = null
    /** 기울지 않은 바이저. 늘어나는 화면을 그리는 데 쓴다. */
    private var screenArt: Bitmap? = null
    private val mesh = FloatArray(FaceScreen.POINTS)

    /** 앱이 켜질 때 한 번 부른다. 부르기 전에는 눈만 그려진다. */
    @Synchronized
    fun load(context: Context) {
        if (visorArt != null) return
        // 작게 줄여 그릴 때 자글거리지 않게.
        fun art(id: Int) = BitmapFactory.decodeResource(context.resources, id)?.apply { setHasMipMap(true) }
        earsArt = art(R.drawable.ville_ears)
        ballArt = art(R.drawable.ville_ball)
        bodyArt = art(R.drawable.ville_body)
        screenArt = art(R.drawable.ville_screen)
        visorArt = art(R.drawable.ville_visor)
    }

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
    fun ears(c: Canvas, size: Float, left: Boolean = true, right: Boolean = true) {
        if (left) c.art(earsArt, size, 0f, 0.5f)
        if (right) c.art(earsArt, size, 0.5f, 1f)
    }

    @Synchronized
    fun ball(c: Canvas, size: Float, alpha: Float = 1f) = c.art(ballArt, size, alpha = alpha)

    /**
     * 몸을 [box]만큼 늘여 그린다. 네 귀퉁이는 구체를 넷으로 자른 것이고 그 사이만 늘어나서, 얼마나 늘어나도 얼굴과 색이 이어진다.
     * [r]은 귀퉁이의 반지름.
     */
    @Synchronized
    fun body(c: Canvas, box: RectF, r: Float) {
        val b = bodyArt ?: return
        layer.alpha = 255
        val (cx, cy, br) = Triple(b.width / 2, (b.height * CENTER_Y).roundToInt(), (b.width * RADIUS).roundToInt())
        // 이음매가 벌어지지 않게 픽셀에 맞춘다.
        fun cuts(from: Float, to: Float) = ((from + to) / 2).let { mid ->
            listOf(from, minOf(from + r, mid), maxOf(to - r, mid), to).map { it.roundToInt() }
        }
        val (xs, ys) = cuts(box.left, box.right) to cuts(box.top, box.bottom)
        val sx = listOf(cx - br to cx, cx to cx + 1, cx to cx + br)
        val sy = listOf(cy - br to cy, cy to cy + 1, cy to cy + br)
        for (i in 0..2) for (j in 0..2) if (xs[i] < xs[i + 1] && ys[j] < ys[j + 1]) {
            c.drawBitmap(b, Rect(sx[i].first, sy[j].first, sx[i].second, sy[j].second), Rect(xs[i], ys[j], xs[i + 1], ys[j + 1]), layer)
        }
    }

    @Synchronized
    fun visor(c: Canvas, size: Float, eyes: Float = 1f, look: Float = 0f) {
        c.art(visorArt, size)
        c.centered(size) { withTranslation(7f, -6f) { withRotation(-9f) { eyes(eyes, look, 4f, -2f) } } }
    }

    /**
     * 몸과 함께 늘어난 검은 화면 [s]와 눈. 눈은 머리([x], [y], 반지름 [r]) 쪽에 남는다.
     * [grown]이 늘어난 정도이고, 늘어나면서 눈이 바로 서고 머리 가운데로 온다.
     * [swap]이 0이면 [visor]의 그림을, 1이면 늘여 그린 그림을 쓴다. 늘어나기 전에 바꿔야 테두리가 겹쳐 보이지 않는다.
     */
    @Synchronized
    fun screen(c: Canvas, s: FaceScreen, x: Float, y: Float, r: Float, grown: Float, swap: Float, eyes: Float, look: Float) {
        val side = r / RADIUS
        val b = screenArt
        if (swap > 0 && b != null) {
            s.mesh(mesh)
            layer.alpha = 255
            c.drawBitmapMesh(b, FaceScreen.COLS, FaceScreen.ROWS, mesh, 0, null, 0, layer)
        }
        c.withTranslation(x - side / 2, y - side * CENTER_Y) {
            art(visorArt, side, alpha = 1 - swap)
            centered(side) {
                val face = 1 - grown.coerceIn(0f, 1f)
                withTranslation(7 * face, -6 * face) { withRotation(s.tilt) { eyes(eyes, look, 4 * face, -2 * face) } }
            }
        }
    }

    /** 가운데가 ([x], [y])인 두 눈. */
    private fun Canvas.eyes(open: Float, look: Float, x: Float, y: Float) = withTranslation(x, y + 2) {
        for (at in listOf(-17f, 17f)) {
            val h = 26f * open
            // 유리에 번지는 빛. 겹칠수록 가운데가 진해진다.
            for (i in GLOW downTo 1) bar(at + look, 14f + i * 2f, h + i * 2f, 0x12A1D1FC)
            bar(at + look, 14f, h, iris)
            bar(at + look, 8f, (h - 6f).coerceAtLeast(1.5f), paint(0xFFEAF6FF.toInt()))
        }
    }

    /** 그림의 가로 [from]~[to] 부분만 제자리에 그린다. */
    private fun Canvas.art(b: Bitmap?, size: Float, from: Float = 0f, to: Float = 1f, alpha: Float = 1f) {
        if (b == null) return
        layer.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        drawBitmap(b, Rect((b.width * from).toInt(), 0, (b.width * to).toInt(), b.height), RectF(size * from, 0f, size * to, size), layer)
    }

    /** 원점은 구체 가운데. 귀까지 들어가게 조금 내려 그린다. */
    private inline fun Canvas.centered(size: Float, block: Canvas.() -> Unit) {
        val saved = save()
        translate(size / 2, size * CENTER_Y)
        scale(size / SIDE, size / SIDE)
        block()
        restoreToCount(saved)
    }

    private fun Canvas.bar(x: Float, w: Float, h: Float, color: Int) = bar(x, w, h, paint(color))

    private fun Canvas.bar(x: Float, w: Float, h: Float, paint: Paint) {
        val r = minOf(w, h) / 2
        drawRoundRect(x - w / 2, -2f - h / 2, x + w / 2, -2f + h / 2, r, r, paint)
    }

    private fun paint(color: Int) = fill.apply { this.color = color }

    /** 알림에 붙이는 얼굴. 흰 알림 바탕에서도 보이게 검은 원에 담는다. */
    fun badge(px: Int): Bitmap = createBitmap(px, px).also { b ->
        val c = Canvas(b)
        c.drawCircle(px / 2f, px / 2f, px / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
        c.withTranslation(px * 0.07f, px * 0.05f) { draw(this, px * 0.86f) }
    }
}
