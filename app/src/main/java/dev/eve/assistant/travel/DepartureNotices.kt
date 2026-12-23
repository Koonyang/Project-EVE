package dev.eve.assistant.travel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R
import eve.core.travel.DepartureNotice
import eve.core.travel.directionsAppUrl
import eve.core.travel.directionsWebUrl

/** 출발 알림. 잠금화면에는 제목·장소 없이 보인다. */
object DepartureNotices {
    private const val CH = "departure"
    private const val TAG = "departure"

    private fun nm(context: Context) = context.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel(CH, "출발 알림", NotificationManager.IMPORTANCE_HIGH).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
    }

    fun show(context: Context, n: DepartureNotice) {
        val id = n.key.hashCode()
        val b = Notification.Builder(context, CH)
            .setSmallIcon(R.drawable.ic_stat_working)
            .setContentTitle(n.title)
            .setContentText(n.text)
            .setStyle(Notification.BigTextStyle().bigText(n.text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(context, CH).setSmallIcon(R.drawable.ic_stat_working).setContentTitle("빌레 출발 알림").build())
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
        val to = n.to
        // 경로를 못 구했을 때도 도착지를 알면 직접 찾아볼 수 있게 길찾기는 남긴다.
        if (to != null) {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val go = PendingIntent.getActivity(context, id, directions(context, directionsAppUrl(to, n.placeName.orEmpty()), n.placeName.orEmpty()), flags)
            b.addAction(Notification.Action.Builder(null, "길찾기", go).build())
            val mute = PendingIntent.getBroadcast(context, id,
                Intent(context, DepartureReceiver::class.java).setAction(DepartureReceiver.ACTION_MUTE).putExtra(DepartureReceiver.EXTRA_KEY, n.key), flags)
            b.addAction(Notification.Action.Builder(null, "이번엔 끄기", mute).build())
        }
        runCatching { nm(context).notify(TAG, id, b.build()) }
    }

    private fun directions(context: Context, appUrl: String, name: String): Intent {
        val app = Intent(Intent.ACTION_VIEW, Uri.parse(appUrl))
        val i = if (app.resolveActivity(context.packageManager) != null) app else Intent(Intent.ACTION_VIEW, Uri.parse(directionsWebUrl(name)))
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun cancel(context: Context, key: String) = nm(context).cancel(TAG, key.hashCode())

    fun cancelAll(context: Context) {
        val nm = nm(context)
        nm.activeNotifications.filter { it.tag == TAG }.forEach { nm.cancel(TAG, it.id) }
    }
}
