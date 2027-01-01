package dev.eve.assistant.ticket

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.card.CardKind
import eve.core.ticket.TicketAlert
import eve.core.ticket.TicketDesk

private const val BOOK_URL = "https://www.bustago.or.kr/"

/**
 * 표 감시 알림. 빈자리는 둘을 띄운다: 1분 동안 울리는 것과, 그 뒤에도 남는 조용한 것.
 * 잠금화면에는 구간과 시각을 보이지 않는다.
 */
object TicketNotices {
    private const val RING = "ticket_ring"
    /** 남는 알림의 태그. */
    private const val INFO = "ticket_info"
    private const val RING_MS = 60_000L
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java).also { nm ->
        nm.createNotificationChannel(NotificationChannel(RING, "표 빈자리 알람", NotificationManager.IMPORTANCE_HIGH).apply {
            // 알람 소리로 내야 벨소리가 무음이어도 들린다.
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 700, 300, 700, 300, 700, 300)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
    }

    fun show(c: Context, a: TicketAlert) {
        val w = a.watch
        when (a) {
            is TicketAlert.Found -> {
                val text = "${TicketDesk.line(w)}: ${TicketDesk.rowsText(a.rows)}"
                val book = PendingIntent.getActivity(c, w.id.hashCode(), Intent(Intent.ACTION_VIEW, Uri.parse(BOOK_URL)), FLAGS)
                val id = w.id.hashCode()
                val info = VilleNotices.builder(c, VilleChannel.TICKET, "버스 빈자리가 났어요", text, "표 빈자리가 났어요").setContentIntent(book)
                    .addAction(button("예매 열기", book))
                    .addAction(button("계속 보기", send(c, TicketReceiver.RESUME, w.id)))
                    .addAction(button("그만 보기", send(c, TicketReceiver.STOP, w.id)))
                    .setOnlyAlertOnce(true)
                val off = send(c, TicketReceiver.QUIET, w.id)
                val title = "${a.rows.first().time} ${w.to}행 빈자리"
                val ring = ring(c, title, "${text}\n누르면 소리가 꺼져요", "표 빈자리가 났어요")
                    .setCategory(Notification.CATEGORY_ALARM).setContentIntent(off).addAction(button("소리 끄기", off))
                    .setTimeoutAfter(RING_MS).build()
                ring.flags = ring.flags or Notification.FLAG_INSISTENT
                // 소리는 울리는 알림이 낸다. 카드의 버튼은 무엇이든 소리도 끈다.
                runCatching {
                    VilleNotices.post(c, VilleChannel.TICKET, INFO, id, info, title, text, listOf(
                        VilleNotices.close(INFO, id) { quiet(c, w.id) },
                        VilleNotices.press("예매 열기", INFO, id, book) { quiet(c, w.id) },
                    ), quiet = true)
                    nm(c).notify(RING, id, ring)
                }
            }
            is TicketAlert.Trouble -> {
                val id = w.id.hashCode()
                val title = "표를 확인하지 못했어요"
                val text = "${TicketDesk.line(w)}: ${a.text}"
                val open = VilleNotices.openApp(c)
                runCatching {
                    VilleNotices.post(c, VilleChannel.TICKET, INFO, id,
                        VilleNotices.builder(c, VilleChannel.TICKET, title, text, "표 감시 알림").setContentIntent(open),
                        title, text, listOf(VilleNotices.close(INFO, id), VilleNotices.press("빌레 열기", INFO, id, open)), kind = CardKind.ASK)
                }
            }
        }
    }

    private fun ring(c: Context, title: String, text: String, public: String) = VilleNotices.base(c, RING)
        .setContentTitle(title).setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setPublicVersion(VilleNotices.base(c, RING).setContentTitle(public).build())

    private fun button(label: String, pi: PendingIntent) = Notification.Action.Builder(null, label, pi).build()

    private fun send(c: Context, action: String, id: String) = PendingIntent.getBroadcast(c, id.hashCode(),
        Intent(c, TicketReceiver::class.java).setAction(action).putExtra(TicketReceiver.ID, id), FLAGS)

    /** 소리만 끄고 내용은 남긴다. */
    fun quiet(c: Context, id: String) = nm(c).cancel(RING, id.hashCode())

    fun cancel(c: Context, id: String) { quiet(c, id); VilleNotices.cancel(c, INFO, id.hashCode()) }
}
