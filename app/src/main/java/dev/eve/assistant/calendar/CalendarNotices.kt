package dev.eve.assistant.calendar

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.calendar.CalChange
import eve.core.calendar.PendingCalOp
import eve.core.card.CardKind

/** 캘린더 사후 알림([되돌리기])과 대기 알림. 잠금화면에는 내용 없이 보인다. */
object CalendarNotices {
    const val EXTRA_AT = "at"

    private fun idFor(at: Long) = (at % Int.MAX_VALUE).toInt()

    private fun base(context: Context, title: String, text: String) =
        VilleNotices.builder(context, VilleChannel.CALENDAR, title, text, "빌레가 일정을 바꿨어요").setContentIntent(VilleNotices.openApp(context))

    fun showUndo(context: Context, change: CalChange) {
        val id = idFor(change.at)
        val undo = PendingIntent.getBroadcast(context, id,
            Intent(context, CalendarUndoReceiver::class.java).putExtra(EXTRA_AT, change.at),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = base(context, "일정을 바꿨어요", change.summary)
            .addAction(Notification.Action.Builder(null, "되돌리기", undo).build())
        runCatching {
            VilleNotices.post(context, VilleChannel.CALENDAR, null, id, n, "일정을 바꿨어요", change.summary,
                listOf(VilleNotices.press("되돌리기", null, id, undo)), kind = CardKind.RESULT)
        }
    }

    fun showDeferred(context: Context, op: PendingCalOp) {
        val id = idFor(op.at)
        val title = "확인이 필요한 일정 변경"
        val text = op.summary + "\n참석자가 있어 빌레를 열면 확인할게요"
        runCatching {
            VilleNotices.post(context, VilleChannel.CALENDAR, null, id, base(context, title, text), title, text,
                listOf(VilleNotices.close(null, id), VilleNotices.press("빌레 열기", null, id, VilleNotices.openApp(context))))
        }
    }

    fun cancel(context: Context, at: Long) = VilleNotices.cancel(context, null, idFor(at))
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
                VilleCards.result(context, if (ok) "되돌렸어" else "되돌리지 못했어")
                pending.finish()
            }
        }.start()
    }
}
