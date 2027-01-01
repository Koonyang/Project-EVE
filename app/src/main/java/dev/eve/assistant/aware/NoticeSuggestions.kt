package dev.eve.assistant.aware

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.telecom.TelecomManager
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.call.CallActions
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.call.CallFollowUps
import eve.core.call.FollowUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 알림 읽기가 만든 제안. 본문은 없고, 실행에 필요한 것만 메모리에 둔다. */
sealed interface NoticeSuggestion {
    /** open: 원래 문자 알림의 대화 열기 인텐트. 번호는 갖고 있지 않는다. */
    data class Block(val pkg: String, val open: PendingIntent) : NoticeSuggestion
    data class Calendar(val event: FollowUp.Event) : NoticeSuggestion
}

/** 메모리 전용. 파일에 쓰지 않고 30분 지나면 버린다(앱이 죽으면 함께 사라짐). */
class NoticeSuggestions {
    private class Entry(val s: NoticeSuggestion, val at: Long)
    private val items = HashMap<Int, Entry>()
    private var next = 1

    @Synchronized fun add(s: NoticeSuggestion): Int {
        prune()
        val id = BASE_ID + (next++ % 10_000)
        items[id] = Entry(s, System.currentTimeMillis())
        return id
    }

    @Synchronized fun take(id: Int): NoticeSuggestion? { prune(); return items.remove(id)?.s }

    private fun prune() {
        val now = System.currentTimeMillis()
        items.entries.removeAll { now - it.value.at > TTL_MS }
    }

    companion object {
        const val TTL_MS = 30 * 60_000L
        /** 통화 제안 알림 id와 겹치지 않게. */
        const val BASE_ID = 0x5A000000
    }
}

/** 제안 알림. 잠금화면에는 내용 없이 보인다. */
object NoticeNotifier {
    const val EXTRA_ID = "id"

    fun show(context: Context, id: Int, s: NoticeSuggestion) {
        val (title, text, action) = when (s) {
            is NoticeSuggestion.Block -> Triple("광고 문자 같아요", "이 번호를 차단할까요?", "차단")
            is NoticeSuggestion.Calendar -> Triple("문자 속 일정", CallFollowUps.question(s.event), "캘린더 저장")
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val act = PendingIntent.getActivity(context, id,
            Intent(context, NoticeActionActivity::class.java).putExtra(EXTRA_ID, id), flags)
        val dismiss = PendingIntent.getBroadcast(context, id,
            Intent(context, NoticeDismissReceiver::class.java).putExtra(EXTRA_ID, id), flags)
        val n = VilleNotices.builder(context, VilleChannel.NOTICE, title, text, "빌레 제안이 있어요")
            .setContentIntent(act)
            .setDeleteIntent(dismiss)
            .setTimeoutAfter(NoticeSuggestions.TTL_MS)
            .addAction(Notification.Action.Builder(null, action, act).build())
            .addAction(Notification.Action.Builder(null, "괜찮아요", dismiss).build())
        VilleNotices.post(context, VilleChannel.NOTICE, null, id, n, text, title,
            listOf(VilleNotices.press("괜찮아요", null, id, dismiss), VilleNotices.press(action, null, id, act)))
    }

    fun cancel(context: Context, id: Int) = VilleNotices.cancel(context, null, id)
}

/** 알림의 실행 버튼. 외부에 노출 안 됨. */
class NoticeActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as EveApp
        val id = intent.getIntExtra(NoticeNotifier.EXTRA_ID, -1)
        NoticeNotifier.cancel(this, id)
        when (val s = app.noticeSuggestions.take(id)) {
            is NoticeSuggestion.Calendar -> {
                CallActions.run(this, s.event)
            }
            is NoticeSuggestion.Block -> NoticeBlocker.start(this, s)
            null -> VilleCards.result(this, "제안이 만료됐어요.")
        }
        finish()
    }
}

class NoticeDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(NoticeNotifier.EXTRA_ID, -1)
        (context.applicationContext as EveApp).noticeSuggestions.take(id)
        NoticeNotifier.cancel(context, id)
    }
}

/** 차단: 대화를 열고 정해진 순서대로 누른다. 실패하면 차단 설정 화면을 연다. */
object NoticeBlocker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun start(activity: Activity, s: NoticeSuggestion.Block) {
        val app = activity.applicationContext
        val svc = EveAccessibilityService.instance
        val opened = runCatching { s.open.send(activity, 0, null, null, null, null, VilleNotices.sendOptions()) }.isSuccess
        if (svc == null || !opened) { fallback(app); return }
        scope.launch {
            val ok = runCatching { svc.runBlock(s.pkg) }.getOrDefault(false)
            if (ok) VilleCards.result(app, "차단했어요.") else fallback(app)
        }
    }

    private fun fallback(context: Context) {
        VilleCards.result(context, "직접 차단해 주세요.")
        val tm = context.getSystemService(TelecomManager::class.java)
        val i = runCatching { tm.createManageBlockedNumbersIntent() }.getOrNull() ?: return
        runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
