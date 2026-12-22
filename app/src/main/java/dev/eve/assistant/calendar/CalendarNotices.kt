package dev.eve.assistant.calendar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.eve.assistant.EveApp
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R
import eve.core.calendar.CalChange
import eve.core.calendar.PendingCalOp

/** 캘린더 사후 알림([되돌리기])과 대기 알림. 잠금화면에는 내용 없이 보인다. */
object CalendarNotices {
    private const val CH = "calendar"
    const val EXTRA_AT = "at"

    private fun nm(context: Context) = context.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel(CH, "캘린더 변경", NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
    }

    private fun idFor(at: Long) = (at % Int.MAX_VALUE).toInt()

    private fun base(context: Context, title: String, text: String) = Notification.Builder(context, CH)
        .setSmallIcon(R.drawable.ic_stat_working)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setPublicVersion(Notification.Builder(context, CH).setSmallIcon(R.drawable.ic_stat_working).setContentTitle("빌레가 일정을 바꿨어요").build())
        .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setAutoCancel(true)

    fun showUndo(context: Context, change: CalChange) {
        val id = idFor(change.at)
        val undo = PendingIntent.getBroadcast(context, id,
            Intent(context, CalendarUndoReceiver::class.java).putExtra(EXTRA_AT, change.at),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = base(context, "일정을 바꿨어요", change.summary)
            .addAction(Notification.Action.Builder(null, "되돌리기", undo).build())
            .build()
        runCatching { nm(context).notify(id, n) }
    }

    fun showDeferred(context: Context, op: PendingCalOp) {
        val n = base(context, "확인이 필요한 일정 변경", op.summary + "\n참석자가 있어 빌레를 열면 확인할게요").build()
        runCatching { nm(context).notify(idFor(op.at), n) }
    }

    fun cancel(context: Context, at: Long) = context.getSystemService(NotificationManager::class.java).cancel(idFor(at))
}

class CalendarUndoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val at = intent.getLongExtra(CalendarNotices.EXTRA_AT, -1L)
        val app = context.applicationContext as EveApp
        val pending = goAsync()
        Thread {
            val ok = runCatching { app.calendarActions.undo(at) }.getOrDefault(false)
            CalendarNotices.cancel(context, at)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(context, if (ok) "되돌렸어" else "되돌리지 못했어", Toast.LENGTH_SHORT).show()
                pending.finish()
            }
        }.start()
    }
}
