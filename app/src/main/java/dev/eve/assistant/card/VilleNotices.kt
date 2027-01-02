package dev.eve.assistant.card

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R
import eve.core.card.CardKind

/**
 * 빌레가 보내는 알림의 종류. 소리와 중요도는 채널을 만든 뒤에 못 바꾸므로 새 id로 만들고 [old]는 지운다.
 */
enum class VilleChannel(val id: String, val old: String, val label: String, val kind: CardKind) {
    DEPARTURE("ville_departure", "departure", "출발 알림", CardKind.ALARM),
    RIDE("ville_ride", "ride", "내릴 역 깨우기", CardKind.ALARM),
    TICKET("ville_ticket", "ticket_info", "표 감시", CardKind.ALARM),
    TICKET_TEST("ville_ticket_test", "ticket_probe", "표 조회 시험", CardKind.ASK),
    CALENDAR("ville_calendar", "calendar", "캘린더 변경", CardKind.ASK),
    NOTICE("ville_notice", "notice_aware", "알림 속 제안", CardKind.ASK),
    CALL("ville_call", "call_followup", "통화 후 할 일", CardKind.ASK),
    PAY("ville_pay", "pay_log", "결제 문자 기록", CardKind.ASK),
    PERK("ville_perk", "perks", "혜택 지갑", CardKind.ASK),
    RELAY("ville_relay", "missed_relay", "부재중 비상 안내", CardKind.ASK),
    ROUTINE("ville_routine", "routine", "루틴", CardKind.ASK),
    BRIEF("ville_brief", "brief", "아침 브리핑", CardKind.ASK),
    GENSHIN("ville_genshin", "genshin", "원신", CardKind.ASK),
    COMPARE("ville_compare", "compare", "비교 레포트", CardKind.ASK),
    BATTERY("ville_battery", "battery", "배터리 절전", CardKind.ASK),
}

/** 빌레 얼굴·색·소리를 입힌 알림과, 그와 짝인 카드. */
object VilleNotices {
    private val ALARM_BUZZ = longArrayOf(0, 600, 200, 600, 200, 600)
    private val ASK_BUZZ = longArrayOf(0, 120, 80, 120)
    private val SOUND = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    @Volatile private var badge: Bitmap? = null

    private fun buzz(kind: CardKind) = if (kind == CardKind.ALARM) ALARM_BUZZ else ASK_BUZZ

    /** 모든 알림의 바탕. 채널은 부르는 쪽이 만든다. */
    fun base(c: Context, channel: String): Notification.Builder = Notification.Builder(c, channel)
        .setSmallIcon(R.drawable.ic_stat_working).setColor(VilleFaceArt.ACCENT)
        .setLargeIcon(badge ?: VilleFaceArt.badge((48 * c.resources.displayMetrics.density).toInt().coerceAtLeast(1)).also { badge = it })

    /** @param locked 잠금화면에 대신 보일 제목. 내용은 잠금을 풀어야 보인다. */
    fun builder(c: Context, ch: VilleChannel, title: String, text: String, locked: String): Notification.Builder {
        channel(c, ch)
        return base(c, ch.id).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base(c, ch.id).setContentTitle(locked).build())
            .setAutoCancel(true)
    }

    private fun channel(c: Context, ch: VilleChannel) {
        val nm = c.getSystemService(NotificationManager::class.java)
        val off = nm.getNotificationChannel(ch.old)?.importance == NotificationManager.IMPORTANCE_NONE
        nm.createNotificationChannel(NotificationChannel(ch.id, ch.label, if (off) NotificationManager.IMPORTANCE_NONE else NotificationManager.IMPORTANCE_HIGH).apply {
            // 리소스 번호는 빌드마다 바뀔 수 있어 이름으로 적는다.
            setSound(Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${c.packageName}/raw/ville_chime"), SOUND)
            enableVibration(true)
            vibrationPattern = buzz(ch.kind)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        nm.deleteNotificationChannel(ch.old)
    }

    /**
     * 알림을 넣고 카드도 띄운다. 카드가 바로 보이면 알림은 팝업 없이 조용히 넣고 소리는 여기서 낸다.
     * @param kind [CardKind.RESULT]면 소리 없이 잠깐만.
     * @param quiet 소리와 진동 없이. 다른 알림이 이미 울리고 있을 때도 쓴다.
     */
    fun post(
        c: Context, ch: VilleChannel, tag: String?, id: Int, b: Notification.Builder,
        title: String, text: String?, buttons: List<CardButton>, kind: CardKind = ch.kind, quiet: Boolean = false, lines: Int = Card.LINES,
    ) {
        val nm = c.getSystemService(NotificationManager::class.java)
        val allowed = nm.areNotificationsEnabled() && nm.getNotificationChannel(ch.id)?.importance != NotificationManager.IMPORTANCE_NONE
        val now = allowed && VilleCards.ready()
        val silent = quiet || kind == CardKind.RESULT
        if (now || silent) b.setGroup("quiet/$tag/$id").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) // 요약 알림이 없으니 아무 소리도 안 난다
        nm.notify(tag, id, b.build())
        // 사용자가 끈 종류는 카드도 띄우지 않는다. 결과는 나중에 보여 봐야 뒷북이라 지금 못 보이면 알림으로만 남긴다.
        if (!allowed || kind == CardKind.RESULT && !now) return
        VilleCards.post(Card(key(tag, id), kind, ch.label, title, text, buttons, lines = lines), VilleCards.Backing(tag, id))
        if (now && !silent) signal(c, kind)
    }

    fun cancel(c: Context, tag: String?, id: Int) {
        c.getSystemService(NotificationManager::class.java).cancel(tag, id)
        VilleCards.remove(key(tag, id))
    }

    private fun key(tag: String?, id: Int) = "$tag/$id"

    // ---- 카드 버튼 ----

    /** 카드만 닫는다. 알림은 기록으로 남는다. */
    fun close(tag: String?, id: Int, label: String = "닫기", also: () -> Unit = {}) =
        CardButton(label) { VilleCards.remove(key(tag, id)); also() }

    fun press(label: String, tag: String?, id: Int, pi: PendingIntent, also: () -> Unit = {}) =
        CardButton(label) { VilleCards.remove(key(tag, id)); also(); send(pi) }

    /** 앱이 뒤에 있어도 화면을 열 수 있게 보낸다. */
    private fun send(pi: PendingIntent) {
        runCatching { pi.send(null, 0, null, null, null, null, sendOptions()) }
    }

    fun sendOptions(): Bundle? = if (Build.VERSION.SDK_INT >= 34) {
        ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
    } else null

    fun openApp(c: Context): PendingIntent =
        PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    // ---- 신호 ----

    /** 빌레 소리와 진동. 무음·진동·방해 금지를 따른다. */
    fun signal(c: Context, kind: CardKind) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return
        val ringer = c.getSystemService(AudioManager::class.java).ringerMode
        if (ringer == AudioManager.RINGER_MODE_SILENT) return
        runCatching { c.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(buzz(kind), -1), SOUND) }
        if (ringer != AudioManager.RINGER_MODE_NORMAL) return
        runCatching {
            MediaPlayer.create(c, R.raw.ville_chime, SOUND, AudioManager.AUDIO_SESSION_ID_GENERATE)?.apply {
                setOnCompletionListener { it.release() }
                start()
            }
        }
    }
}
