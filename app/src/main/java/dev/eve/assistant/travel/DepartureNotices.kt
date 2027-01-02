package dev.eve.assistant.travel

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.travel.DepartureNotice
import eve.core.travel.GeoPoint
import eve.core.travel.directionsAppUrl
import eve.core.travel.directionsWebUrl

/** 출발 알림. 잠금화면에는 제목·장소 없이 보인다. */
object DepartureNotices {
    private const val TAG = "departure"

    fun show(context: Context, n: DepartureNotice) {
        val id = n.key.hashCode()
        val b = VilleNotices.builder(context, VilleChannel.DEPARTURE, n.title, n.text, "빌레 출발 알림")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(VilleNotices.openApp(context))
        val buttons = mutableListOf(VilleNotices.close(TAG, id))
        val to = n.to
        // 경로를 못 구했을 때도 도착지를 알면 직접 찾아볼 수 있게 길찾기는 남긴다.
        if (to != null) {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val go = PendingIntent.getActivity(context, id, directions(context, directionsAppUrl(to, n.placeName.orEmpty()), n.placeName.orEmpty()), flags)
            b.addAction(Notification.Action.Builder(null, "길찾기", go).build())
            buttons += VilleNotices.press("길찾기", TAG, id, go)
            val mute = PendingIntent.getBroadcast(context, id,
                Intent(context, DepartureReceiver::class.java).setAction(DepartureReceiver.ACTION_MUTE).putExtra(DepartureReceiver.EXTRA_KEY, n.key), flags)
            b.addAction(Notification.Action.Builder(null, "이번엔 끄기", mute).build())
        }
        runCatching { VilleNotices.post(context, VilleChannel.DEPARTURE, TAG, id, b, n.title, n.text, buttons) }
    }

    /** 대중교통 길찾기를 여는 버튼. */
    fun directionsTo(context: Context, to: GeoPoint, name: String): PendingIntent =
        PendingIntent.getActivity(context, name.hashCode(), directions(context, directionsAppUrl(to, name), name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun directions(context: Context, appUrl: String, name: String): Intent {
        val app = Intent(Intent.ACTION_VIEW, Uri.parse(appUrl))
        val i = if (app.resolveActivity(context.packageManager) != null) app else Intent(Intent.ACTION_VIEW, Uri.parse(directionsWebUrl(name)))
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun cancel(context: Context, key: String) = VilleNotices.cancel(context, TAG, key.hashCode())

    fun cancelAll(context: Context) {
        context.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.tag == TAG }.forEach { VilleNotices.cancel(context, TAG, it.id) }
    }
}
