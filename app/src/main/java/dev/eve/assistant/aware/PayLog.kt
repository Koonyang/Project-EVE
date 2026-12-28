package dev.eve.assistant.aware

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import dev.eve.assistant.EveApp
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R
import eve.core.life.LifeEntry
import eve.core.life.LifeText
import eve.core.life.PayDesk
import eve.core.life.PayNotice
import eve.core.life.PayRead
import eve.core.life.PendingPay
import eve.core.life.SpendCategory
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 결제 문자를 생활 기록에 옮긴다. 원문은 저장하지도, 로그에 남기지도, AI에 보내지도 않는다. */
class PayLog(private val app: EveApp) {
    private val s get() = app.settings

    var enabled: Boolean
        get() = s.payLogSince != null
        /** 켠 뒤에 온 문자부터 적는다. */
        set(on) { s.payLogSince = if (on) System.currentTimeMillis() else null }

    /** 기록을 모두 지운 뒤 알림창에 남은 옛 문자가 다시 적히지 않게. */
    fun startOver() { if (enabled) enabled = true }

    /** 파일을 다루므로 IO 스레드에서 부른다. */
    fun receive(sender: String, body: String, at: Long) {
        val since = s.payLogSince ?: return
        val now = System.currentTimeMillis()
        if (at < since || now - at > KEEP_MS) return
        val paid = PayNotice.read(body, Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDateTime()) as? PayRead.Paid ?: return
        val from = senderKey(sender)
        try {
            val got = app.lifeLog.edit { b ->
                PayDesk.receive(b, paid.payment, from, from in s.payLogSenders, now, UUID.randomUUID().toString()).let { it?.book to it }
            } ?: return
            got.dropped?.let { PayNotifier.cancel(app, it) }
            got.logged?.let { PayNotifier.logged(app, it) }
            got.ask?.let { PayNotifier.ask(app, it) }
            runCatching { PerkNotices.tellMissed(app, paid.payment) } // 혜택 지갑이 잘못돼도 결제 기록은 그대로
        } catch (_: IOException) {
            PayNotifier.failed(app)
        }
    }

    /** 답을 반영하고 알려 줄 말을 돌려준다. */
    fun answer(id: String, yes: Boolean): String {
        val done = app.lifeLog.edit { b -> PayDesk.answer(b, id, yes, System.currentTimeMillis()).let { it?.book to it } }
        PayNotifier.cancel(app, id)
        if (done == null) return "이미 답한 결제예요."
        done.trust?.let { s.payLogSenders += it }
        done.next?.let { PayNotifier.ask(app, it) }
        return done.reply
    }

    companion object {
        private const val KEEP_MS = 7L * 24 * 3600 * 1000
        /** 문자 앱마다 1588-1234, 15881234로 다르게 보여 준다. 저장된 연락처면 이름 그대로. */
        fun senderKey(title: String): String = title.trim().let { t -> t.filter { it.isDigit() }.takeIf { eve.core.aware.AwarePatterns.looksLikeNumber(t) } ?: t }
    }
}

object PayNotifier {
    private const val CH = "pay_log"
    private const val ID = 0x5B
    const val EXTRA_ID = "id"
    const val EXTRA_DO = "do"
    const val YES = "yes"
    const val NO = "no"
    const val CATEGORY = "category"
    const val DELETE = "delete"

    fun logged(ctx: Context, e: LifeEntry) =
        show(ctx, e.id, "${e.name} ${LifeText.value(e)}", LifeText.pay(e), "결제를 적었어요", listOf("분류 바꾸기" to CATEGORY, "지우기" to DELETE))

    fun ask(ctx: EveApp, a: PendingPay) {
        val q = PayDesk.question(ctx.lifeLog.book.value ?: return, a)
        show(ctx, a.id, q.title, q.text, "확인할 결제가 있어요", listOfNotNull(q.yes?.let { it to YES }, q.no to NO))
    }

    fun failed(ctx: Context) = show(ctx, "failed", "결제를 적지 못했어요", "생활 기록을 저장할 수 없었어요. 설정 > 생활 기록을 확인해 주세요.", "결제를 적지 못했어요", emptyList())

    fun cancel(ctx: Context, id: String) = ctx.getSystemService(NotificationManager::class.java).cancel(id, ID)

    private fun show(ctx: Context, id: String, title: String, text: String, locked: String, actions: List<Pair<String, String>>) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "결제 문자 기록", NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat_working)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat_working).setContentTitle(locked).build())
            .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), flags))
            .setAutoCancel(true)
        for ((label, what) in actions) {
            // 화면을 여는 버튼이라 잠겨 있으면 폰이 잠금부터 풀게 한다. data를 달리해야 서로 다른 버튼이 된다.
            val open = Intent(ctx, PayActionActivity::class.java).setData(Uri.fromParts("evepay", id, what)).putExtra(EXTRA_ID, id).putExtra(EXTRA_DO, what)
            n.addAction(Notification.Action.Builder(null, label, PendingIntent.getActivity(ctx, 0, open, flags)).build())
        }
        nm.notify(id, ID, n.build())
    }
}

/** 결제 알림의 버튼. 외부에 노출 안 됨. */
class PayActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as EveApp
        val id = intent.getStringExtra(PayNotifier.EXTRA_ID) ?: return finish()
        when (intent.getStringExtra(PayNotifier.EXTRA_DO)) {
            PayNotifier.YES -> run(app) { app.payLog.answer(id, true) }
            PayNotifier.NO -> run(app) { app.payLog.answer(id, false) }
            PayNotifier.DELETE -> run(app) {
                val e = entry(app, id)
                app.lifeLog.remove(id)
                PayNotifier.cancel(app, id)
                e?.let(LifeText::deleted) ?: "이미 지운 기록이에요."
            }
            PayNotifier.CATEGORY -> pick(app, id)
            else -> finish()
        }
    }

    private fun entry(app: EveApp, id: String) = app.lifeLog.book.value?.entries?.firstOrNull { it.id == id }

    private fun pick(app: EveApp, id: String) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("분류")
            .setItems(SpendCategory.entries.map { it.label }.toTypedArray()) { _, i ->
                run(app) {
                    val e = entry(app, id) ?: return@run "이미 지운 기록이에요."
                    val new = e.copy(category = SpendCategory.entries[i])
                    app.lifeLog.put(new)
                    PayNotifier.logged(app, new)
                    LifeText.edited(new)
                }
            }
            .setOnCancelListener { finish() }
            .show()
    }

    /** 화면은 바로 닫고 저장은 끝까지 한다. */
    private fun run(app: EveApp, block: () -> String) {
        app.scope.launch {
            val msg = withContext(Dispatchers.IO) { runCatching(block).getOrElse { "저장하지 못했어요." } }
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
