package dev.eve.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.widget.RemoteViews
import android.widget.Toast
import dev.eve.assistant.R

/**
 * 홈 화면의 위성(1x1): 전지판 날개를 단 빌레. 누르면 그 얼굴이 그대로 늘어난다([VilleBarActivity]).
 * 창의 얼굴은 위젯 그림 속 얼굴과 똑같은 자리·크기에서 시작한다(StretchBar의 WIDGET_R). 기다리지 않고 바로 겹쳐 그린다.
 * 닫을 때는 얼굴을 맞추지 않고, 빌레가 다 사라진 뒤에 위젯을 되돌린다. 홈 화면이 알려 주는 위치가 몇 dp 어긋나 얼굴이 둘로 보인다.
 */
class VilleWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context, manager, ids)

    companion object {
        /** 누른 위젯의 화면 위치(sourceBounds)는 홈 화면이 채워 넣는다. 바꿀 수 없는(IMMUTABLE) 인텐트에는 못 넣는다. */
        private val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

        private fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            for (id in ids) manager.updateAppWidget(id, RemoteViews(context.packageName, R.layout.ville_widget).apply {
                setInt(R.id.satellite, "setImageAlpha", 255)
                setOnClickPendingIntent(R.id.satellite, PendingIntent.getActivity(context, id, VilleBarActivity.intent(context, id), FLAGS))
            })
        }

        private fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, VilleWidget::class.java)) ?: IntArray(0)

        fun refresh(context: Context) { runCatching { draw(context, AppWidgetManager.getInstance(context), ids(context)) } }

        /** 빌레가 나와 있는 동안 위성을 숨긴다. 몸 뒤로 날개가 삐져나오지 않게. 조금 늦어도 괜찮다. */
        fun showSatellite(context: Context, id: Int, visible: Boolean) {
            if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
            runCatching {
                AppWidgetManager.getInstance(context).partiallyUpdateAppWidget(id, RemoteViews(context.packageName, R.layout.ville_widget).apply {
                    setInt(R.id.satellite, "setImageAlpha", if (visible) 255 else 0)
                })
            }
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
