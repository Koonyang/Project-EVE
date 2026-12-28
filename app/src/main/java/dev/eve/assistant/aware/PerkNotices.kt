package dev.eve.assistant.aware

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.eve.assistant.EveApp
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R
import eve.core.life.Payment
import eve.core.perk.Perk
import eve.core.perk.PerkAlerts
import eve.core.perk.PerkBook
import eve.core.perk.PerkDesk
import eve.core.perk.PerkKind
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 혜택 알림: 곧 끝나는 것과 방금 결제에서 놓친 것. */
object PerkNotices {
    private const val CH = "perks"
    private const val WORK = "perk_expiry"
    const val ENDING = 0x5C
    const val MISSED = 0x5D

    /** 다음 만료 알림을 예약한다. 지갑이 바뀔 때마다 부른다. */
    fun schedule(app: EveApp, book: PerkBook?) {
        val now = LocalDateTime.now()
        val at = book?.let { PerkAlerts.wakeAt(it, now) }
        val wm = WorkManager.getInstance(app)
        if (at == null) { wm.cancelUniqueWork(WORK); return }
        val zone = ZoneId.systemDefault()
        // 조금 일찍 깨어나 헛돌지 않게 1분 뒤로 잡는다.
        val wait = Duration.between(now.atZone(zone), at.atZone(zone)).toMinutes() + 1
        wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<PerkWorker>().setInitialDelay(wait, TimeUnit.MINUTES).build())
    }

    /** 곧 끝나는 혜택을 알리고 표시한다. 파일을 다루므로 IO 스레드에서 부른다. */
    fun tellEnding(app: EveApp, now: LocalDateTime = LocalDateTime.now()) {
        app.perks.edit { b ->
            val due = PerkAlerts.due(b, now)
            if (due.isEmpty()) null to Unit
            else {
                show(app, ENDING, if (due.size == 1) "혜택이 곧 끝나요" else "혜택 ${due.size}개가 곧 끝나요", lines(due, now.toLocalDate()))
                PerkAlerts.mark(b, now) to Unit
            }
        }
    }

    /** 방금 적은 결제에서 쓸 수 있었던 혜택을 알린다. */
    fun tellMissed(app: EveApp, p: Payment) {
        val missed = app.perks.edit { b -> PerkDesk.missed(b, p, System.currentTimeMillis()).let { it?.first to it?.second } } ?: return
        val coupon = missed.firstOrNull { it.kind == PerkKind.COUPON }
        show(app, MISSED, "${p.shop}에서 쓸 혜택이 있었어요", lines(missed, LocalDate.now()) +
            if (coupon != null) "\n이미 썼으면 \"${coupon.name} 썼어\"라고 말해 주세요." else "\n안 썼으면 다음엔 챙겨 쓰세요.")
    }

    private fun lines(perks: List<Perk>, today: LocalDate) = perks.joinToString("\n") { PerkDesk.line(it, today) }

    private fun show(ctx: Context, id: Int, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "혜택 지갑", NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        nm.notify(CH, id, Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat_working)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat_working).setContentTitle("혜택 알림이 있어요").build())
            .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build())
    }
}

class PerkWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    /** 알린 표시를 저장하면 지갑이 다음 알림을 다시 예약한다. */
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (runCatching { PerkNotices.tellEnding(applicationContext as EveApp) }.isSuccess) Result.success() else Result.retry()
    }
}
