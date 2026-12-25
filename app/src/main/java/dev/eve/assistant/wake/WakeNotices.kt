package dev.eve.assistant.wake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R

/** 이름 호출의 상태 알림과 핸즈프리 화면을 띄우는 알림. */
internal class WakeNotices(private val context: Context, private val name: () -> String) {
    private val assistantName get() = name()

    /** 상태 알림. 듣는 중·대화 중이면 깨어 있는 빌레, 그 밖엔 자는 빌레 아이콘. */
    fun status(text: String, working: Boolean = true): Notification =
        Notification.Builder(context, CH_STATUS)
            .setSmallIcon(if (working) R.drawable.ic_stat_working else R.drawable.ic_stat_resting)
            .setColor(ACCENT)
            .setContentTitle("$assistantName 이름 호출")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        // 예전 LOW 채널은 지운다(중요도 변경은 기존 채널에 반영되지 않으므로 새 ID 사용).
        runCatching { nm.deleteNotificationChannel("wake_status") }
        runCatching { nm.deleteNotificationChannel("wake_status_min") }
        // NONE: 포그라운드 서비스는 유지하되 알림창에도 안 보이게 숨긴다.
        // 다시 보려면 설정 → 알림 → 빌레 → '이름 호출 대기'를 켜면 된다.
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "이름 호출 대기", NotificationManager.IMPORTANCE_NONE))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "호출됨", NotificationManager.IMPORTANCE_HIGH))
    }

    fun showStatus(text: String, working: Boolean) =
        context.getSystemService(NotificationManager::class.java).notify(STATUS_ID, status(text, working))

    /** 안드로이드 12 이하용: 전체 화면 알림으로 핸즈프리 화면을 띄운다. */
    fun showHandsFree() {
        val intent = Intent(context, HandsFreeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val alert = Notification.Builder(context, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_working)
            .setColor(ACCENT)
            .setContentTitle(assistantName)
            .setContentText("듣고 있어요")
            .setCategory(Notification.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ALERT_ID, alert)
    }

    companion object {
        const val CH_STATUS = "wake_status_hidden"
        private const val CH_ALERT = "wake_alert"
        const val STATUS_ID = 10
        const val ALERT_ID = 11
        /** 빌레 금색(부상 장치 테). 알림 아이콘 배지 색. */
        private const val ACCENT = 0xFFC9A24A.toInt()
    }
}
