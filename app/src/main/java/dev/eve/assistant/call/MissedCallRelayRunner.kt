package dev.eve.assistant.call

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CallLog
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.util.Log
import dev.eve.assistant.EveApp
import dev.eve.assistant.R
import dev.eve.assistant.data.SecureSettings
import eve.core.EveJson
import eve.core.call.CallEntry
import eve.core.call.CallKind
import eve.core.call.MissedCallRelay
import eve.core.call.RelayConfig
import eve.core.call.RelayPlan
import eve.core.call.RelaySms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "MissedRelay"

/** 설정 저장. 이름·번호가 들어 있어 키스토어 키로 암호화한다. */
class RelayStore(private val settings: SecureSettings) {
    @Synchronized fun get(): RelayConfig = settings.missedRelay?.let {
        runCatching { EveJson.decodeFromString(RelayConfig.serializer(), it) }.getOrNull()
    } ?: RelayConfig()

    @Synchronized fun update(change: (RelayConfig) -> RelayConfig): RelayConfig =
        change(get()).also { settings.missedRelay = EveJson.encodeToString(RelayConfig.serializer(), it) }

    /** 보낼 것을 고르면서 보낸 시각을 먼저 남긴다. 신호가 겹쳐 와도 두 번 보내지 않게. */
    @Synchronized fun claim(calls: List<CallEntry>, now: Long): List<RelayPlan> {
        val plans = MissedCallRelay.plans(get(), calls, now)
        if (plans.isNotEmpty()) update { MissedCallRelay.claimed(it, plans, now) }
        return plans
    }

    fun release(callerKey: String) { update { it.copy(lastSent = it.lastSent - callerKey) } }
}

object MissedCallRelayRunner {
    val PERMISSIONS = buildList {
        add(Manifest.permission.READ_PHONE_STATE); add(Manifest.permission.READ_CALL_LOG); add(Manifest.permission.SEND_SMS)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    fun check(app: EveApp) {
        if (!app.missedRelay.get().enabled) return
        if (app.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return
        val now = System.currentTimeMillis()
        app.missedRelay.claim(recentCalls(app, now - MissedCallRelay.WINDOW_MS), now).forEach { plan ->
            if (plan.siren) SirenService.start(app, plan.caller.name)
            plan.messages.forEach { send(app, plan, it) }
        }
    }

    private fun recentCalls(app: EveApp, from: Long): List<CallEntry> = buildList {
        app.contentResolver.query(CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE),
            "${CallLog.Calls.DATE} >= ?", arrayOf(from.toString()), null)?.use { c ->
            while (c.moveToNext()) add(CallEntry(c.getString(0).orEmpty(), c.getLong(1), when (c.getInt(2)) {
                CallLog.Calls.MISSED_TYPE -> CallKind.MISSED
                CallLog.Calls.INCOMING_TYPE, CallLog.Calls.OUTGOING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> CallKind.HANDLED
                else -> CallKind.OTHER
            }))
        }
    }

    private fun send(app: EveApp, plan: RelayPlan, sms: RelaySms) {
        val key = MissedCallRelay.normalize(plan.caller.number)
        try {
            val manager = if (Build.VERSION.SDK_INT >= 31) app.getSystemService(SmsManager::class.java)
            else @Suppress("DEPRECATION") SmsManager.getDefault()
            val parts = manager.divideMessage(sms.body)
            val base = (key + MissedCallRelay.normalize(sms.to.number)).hashCode()
            val results = parts.indices.map { i ->
                PendingIntent.getBroadcast(app, base + i, Intent(app, RelaySentReceiver::class.java)
                    .putExtra(RelaySentReceiver.CALLER, key)
                    .putExtra(RelaySentReceiver.TO, sms.to.name)
                    .putExtra(RelaySentReceiver.ID, base)
                    .putExtra(RelaySentReceiver.LAST, i == parts.lastIndex),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
            manager.sendMultipartTextMessage(sms.to.number, null, parts, ArrayList(results), null)
        } catch (e: Exception) {
            Log.w(TAG, "send: ${e.javaClass.simpleName}")
            app.missedRelay.release(key)
            notify(app, key.hashCode(), sms.to.name, ok = false)
        }
    }

    fun notify(context: Context, id: Int, to: String, ok: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "부재중 비상 안내", NotificationManager.IMPORTANCE_HIGH).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        fun builder() = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_working)
        val title = if (ok) "$to 님에게 비상 안내 문자를 보냈어요" else "$to 님에게 비상 안내 문자를 못 보냈어요"
        val text = if (ok) "부재중 전화가 여러 번 왔어요. 확인되면 바로 전화해 주세요." else "부재중 전화가 여러 번 왔어요. 직접 연락해 주세요."
        // 성공과 실패를 따로 둬서 나중에 온 성공이 실패를 덮지 않게 한다.
        nm.notify(if (ok) "relay_ok" else "relay_fail", id, builder().setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(Intent.ACTION_VIEW, CallLog.Calls.CONTENT_URI),
                PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(builder().setContentTitle("빌레 부재중 비상 안내").build())
            .setAutoCancel(true).build())
    }

    private const val CHANNEL = "missed_relay"
}

/** 통화 상태가 바뀔 때 시스템이 깨운다(앱이 꺼져 있어도). 통화가 끝난 뒤 통화 기록을 본다. */
class CallStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state == TelephonyManager.EXTRA_STATE_OFFHOOK) SirenService.stop(context) // 받았거나 다시 걸었다
        if (state != TelephonyManager.EXTRA_STATE_IDLE) return
        val app = context.applicationContext as EveApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // 통화 기록은 끊긴 뒤 조금 늦게 적힌다. 두 번 봐도 claim이 중복 발송을 막는다.
                repeat(2) {
                    delay(3000)
                    MissedCallRelayRunner.check(app)
                }
            } catch (e: Exception) {
                Log.w(TAG, "check: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }
}

/** 문자가 실제로 나갔는지 확인해 알린다. */
class RelaySentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ok = resultCode == Activity.RESULT_OK
        if (ok && !intent.getBooleanExtra(LAST, false)) return
        // 못 보냈으면 1시간 제한을 풀어 다음 부재중 때 다시 시도한다.
        if (!ok) intent.getStringExtra(CALLER)?.let { (context.applicationContext as EveApp).missedRelay.release(it) }
        MissedCallRelayRunner.notify(context, intent.getIntExtra(ID, 0), intent.getStringExtra(TO).orEmpty(), ok)
    }

    companion object {
        const val CALLER = "caller"
        const val TO = "to"
        const val ID = "id"
        const val LAST = "last"
    }
}
