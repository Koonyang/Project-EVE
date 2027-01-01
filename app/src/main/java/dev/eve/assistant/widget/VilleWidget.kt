package dev.eve.assistant.widget

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.os.Build
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import dev.eve.assistant.R
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.VilleFaceArt
import eve.core.widget.Box
import eve.core.widget.WidgetScale
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 홈 화면의 빌레 얼굴(1x1). 누르면 그 자리에서 [VilleBarActivity]가 늘어난다. */
class VilleWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context, manager, ids)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OPEN) return super.onReceive(context, intent)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        context.startActivity(
            VilleBarActivity.intent(context, id).apply { sourceBounds = intent.sourceBounds },
            ActivityOptions.makeCustomAnimation(context, 0, 0).toBundle(),
        )
    }

    companion object {
        private const val OPEN = "dev.eve.assistant.widget.OPEN"

        /**
         * 누르면 바를 연다. 홈 화면이 창을 직접 열게 하면 창을 키우는 효과가 붙어 그만큼 늦게 그려지므로([VilleBarActivity]),
         * 방송으로 받아 효과 없이 직접 연다.
         */
        private fun tap(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
            context, id,
            Intent(context, VilleWidget::class.java).setAction(OPEN)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            FLAGS,
        )

        /** res/layout/ville_widget.xml의 여백과 같아야 한다. */
        const val PADDING_DP = 6
        private const val FACE_PX = 320
        private const val MEASURE_MS = 200L
        private const val SCALE = "scale"

        /** 누른 위젯의 화면 위치(sourceBounds)는 홈 화면이 채워 넣는다. 바꿀 수 없는(IMMUTABLE) 인텐트에는 못 넣는다. */
        private val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

        private fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val face = createBitmap(FACE_PX, FACE_PX).also { VilleFaceArt.draw(Canvas(it), FACE_PX.toFloat()) }
            for (id in ids) manager.updateAppWidget(id, RemoteViews(context.packageName, R.layout.ville_widget).apply {
                setImageViewBitmap(R.id.ville_face, face)
                setInt(R.id.ville_face, "setImageAlpha", 255)
                setOnClickPendingIntent(R.id.ville_face, tap(context, id))
            })
        }

        private fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, VilleWidget::class.java)) ?: IntArray(0)

        fun refresh(context: Context) { runCatching { draw(context, AppWidgetManager.getInstance(context), ids(context)) } }

        /** 늘어난 동안 위젯의 얼굴을 숨긴다. 얼굴이 바 끝으로 미끄러질 때 뒤에 하나 더 보이지 않게. */
        fun showFace(context: Context, id: Int, visible: Boolean) {
            if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
            runCatching {
                AppWidgetManager.getInstance(context).partiallyUpdateAppWidget(id, RemoteViews(context.packageName, R.layout.ville_widget).apply {
                    setInt(R.id.ville_face, "setImageAlpha", if (visible) 255 else 0)
                })
            }
        }

        /**
         * 홈 화면이 위젯을 줄여 그린 비율([WidgetScale]). 접근성으로 재고, 한 번 잰 값은 적어 뒀다 못 잴 때 쓴다. 모르면 null.
         * 바 창이 뜨면 홈 화면이 가려져 못 재니 그 전에 부른다.
         */
        fun scale(context: Context, tapped: Box): Float? {
            val prefs = context.getSharedPreferences("ville_widget", Context.MODE_PRIVATE)
            val task = FutureTask {
                EveAccessibilityService.instance
                    ?.boundsAt((tapped.left + tapped.width * 0.2f).toInt(), (tapped.top + tapped.height * 0.2f).toInt())
                    ?.let { seen -> WidgetScale.of(tapped, seen.map { Box(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }) }
            }
            // 홈 화면이 늦게 답해도 바가 뜨는 것을 붙잡지 않는다.
            thread(name = "widget-scale") { task.run() }
            val now = runCatching { task.get(MEASURE_MS, TimeUnit.MILLISECONDS) }.getOrNull()
            if (now != null) prefs.edit { putFloat(SCALE, now) }
            return now ?: prefs.getFloat(SCALE, 0f).takeIf { it > 0 }
        }

        fun placed(context: Context): Boolean = runCatching { ids(context).isNotEmpty() }.getOrDefault(false)

        /** 홈 화면에 놓을지 폰이 물어본다. */
        fun pin(context: Context) {
            val m = AppWidgetManager.getInstance(context)
            val asked = m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(context, VilleWidget::class.java), null, null)
            if (!asked) Toast.makeText(context, "홈 화면 빈 곳을 길게 눌러 위젯 → 빌레를 골라 주세요.", Toast.LENGTH_LONG).show()
        }
    }
}
