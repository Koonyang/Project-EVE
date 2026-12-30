package dev.eve.assistant.call

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.call.CallFollowUps
import eve.core.call.FollowUp
import eve.core.call.PendingFollowUp
import eve.core.searchUrl
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 제안 → 실행. 캘린더는 권한이 있으면 바로 저장(없으면 저장 화면), 교통은 검색만 연다. */
object CallActions {
    fun intentFor(f: FollowUp): Intent? = when (f) {
        is FollowUp.Birthday -> {
            val today = LocalDate.now()
            var d = MonthDay.of(f.month, f.day).atYear(today.year)
            if (d.isBefore(today)) d = MonthDay.of(f.month, f.day).atYear(today.year + 1)
            calendar("${f.person} 생일", d, null, null).putExtra(CalendarContract.Events.RRULE, "FREQ=YEARLY")
        }
        is FollowUp.Event -> calendar(f.title, LocalDate.parse(f.date), f.time?.let(LocalTime::parse), f.place)
        is FollowUp.Trip -> searchUrl("네이버", CallFollowUps.tripQuery(f))?.takeIf { it.startsWith("https://") }
            ?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)) }
        is FollowUp.Ask -> null // 알림에서 바로 답한다
    }

    /**
     * 제안 실행: 일정·생일은 캘린더 쓰기 권한이 있으면 바로 저장(되돌리기 기록 남김), 없으면 저장 화면을 연다.
     * 저장은 백그라운드에서 하고 결과는 카드로 알린다(부른 화면이 바로 닫혀도 됨).
     */
    fun run(context: Context, f: FollowUp) {
        val app = context.applicationContext as EveApp
        if (f !is FollowUp.Event && f !is FollowUp.Birthday || !app.calendar.hasWrite()) return open(context, f)
        app.scope.launch {
            val saved = withContext(Dispatchers.IO) { saveDirect(app, f) }
            if (saved != null) toast(app, saved) else open(app, f)
        }
    }

    private fun open(context: Context, f: FollowUp) {
        val ok = runCatching {
            val target = intentFor(f) ?: return
            if (context !is Activity) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(target)
        }.isSuccess
        if (!ok) toast(context, "열 수 있는 앱이 없어요.")
    }

    private fun toast(context: Context, msg: String) = VilleCards.result(context, msg)

    private fun saveDirect(app: EveApp, f: FollowUp): String? {
        val zone = ZoneId.systemDefault()
        val (title, date, time, place, rrule) = when (f) {
            is FollowUp.Birthday -> {
                val today = LocalDate.now()
                var d = MonthDay.of(f.month, f.day).atYear(today.year)
                if (d.isBefore(today)) d = MonthDay.of(f.month, f.day).atYear(today.year + 1)
                Quint("${f.person} 생일", d, null, null, "FREQ=YEARLY")
            }
            is FollowUp.Event -> Quint(f.title, runCatching { LocalDate.parse(f.date) }.getOrNull() ?: return null,
                f.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }, f.place, null)
            else -> return null
        }
        val allDay = time == null
        val begin = if (allDay) eve.core.calendar.allDayUtcMillis(date) else date.atTime(time).atZone(zone).toInstant().toEpochMilli()
        val end = eve.core.calendar.defaultEnd(begin, allDay)
        return runCatching {
            val id = app.calendar.insert(title, begin, end, allDay, place, rrule)
            val line = eve.core.calendar.describe(eve.core.calendar.CalEvent(id, begin, end, title, allDay, place), zone)
            app.calendarJournal.record(eve.core.calendar.CalChange.Added(System.currentTimeMillis(), "추가: $line", id))
            "캘린더에 넣었어: $line"
        }.getOrNull()
    }

    private data class Quint(val title: String, val date: LocalDate, val time: LocalTime?, val place: String?, val rrule: String?)

    private fun calendar(title: String, date: LocalDate, time: LocalTime?, place: String?): Intent {
        val zone = ZoneId.systemDefault()
        val begin = (time?.let { date.atTime(it) } ?: date.atStartOfDay()).atZone(zone).toInstant().toEpochMilli()
        val end = begin + if (time == null) 24 * 3600_000L else 3600_000L
        return Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, time == null)
            .apply { place?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) } }
    }
}

/** 알림. 잠금화면엔 내용 없이 "제안이 있어요"만 보인다. */
object CallNotifier {
    const val EXTRA_ID = "id"
    const val KEY_ANSWER = "answer"

    fun show(context: Context, p: PendingFollowUp) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val act = PendingIntent.getActivity(context, p.id,
            Intent(context, CallActionActivity::class.java).putExtra(EXTRA_ID, p.id), flags)
        val dismiss = PendingIntent.getBroadcast(context, p.id,
            Intent(context, CallDismissReceiver::class.java).putExtra(EXTRA_ID, p.id), flags)
        val ask = p.item is FollowUp.Ask
        val main = if (ask) {
            // 답 입력은 시스템이 인텐트에 채워 넣으므로 MUTABLE이어야 한다. 받는 쪽은 앱 내부 리시버뿐.
            val reply = PendingIntent.getBroadcast(context, p.id,
                Intent(context, CallReplyReceiver::class.java).putExtra(EXTRA_ID, p.id),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            Notification.Action.Builder(null, "답하기", reply)
                .addRemoteInput(android.app.RemoteInput.Builder(KEY_ANSWER).setLabel(CallFollowUps.question(p.item)).build())
                .build()
        } else Notification.Action.Builder(null, CallFollowUps.actionLabel(p.item), act).build()
        val question = CallFollowUps.question(p.item)
        val n = VilleNotices.builder(context, VilleChannel.CALL, "통화 후 할 일", question, "통화 후 할 일 제안이 있어요")
            .apply { if (!ask) setContentIntent(act) }
            .setDeleteIntent(dismiss)
            .setTimeoutAfter(CallFollowUpStore.TTL_MS)
            .addAction(main)
            .addAction(Notification.Action.Builder(null, "괜찮아요", dismiss).build())
        // 카드에는 글을 쓸 수 없어, 답을 써야 하는 것은 알림창을 내려 준다.
        val yes = if (ask) VilleNotices.close(null, p.id, "알림에서 답하기") {
            EveAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        } else VilleNotices.press(CallFollowUps.actionLabel(p.item), null, p.id, act)
        VilleNotices.post(context, VilleChannel.CALL, null, p.id, n, question, null, listOf(VilleNotices.press("괜찮아요", null, p.id, dismiss), yes))
    }

    /** 다시 시도해도 AI가 못 받았을 때. 조용히 끝나지 않게 알린다. */
    fun failed(context: Context, code: Int?) {
        val why = when {
            code == 429 -> "AI 사용 한도를 넘었어요. 한도가 풀리거나 예비 모델을 바꿔 주세요."
            code == null -> "인터넷 연결이 안 돼요."
            else -> "AI 서버 오류($code)예요."
        }
        val title = "통화 내용을 정리하지 못했어요"
        VilleNotices.post(context, VilleChannel.CALL, null, FAILED_ID, VilleNotices.builder(context, VilleChannel.CALL, title, why, title),
            title, why, listOf(VilleNotices.close(null, FAILED_ID)))
    }
    private const val FAILED_ID = 0x7ca11

    fun cancel(context: Context, id: Int) = VilleNotices.cancel(context, null, id)

    fun cancelAll(context: Context, ids: List<Int>) = ids.forEach { cancel(context, it) }
}

/** 알림의 실행 버튼. 저장된 제안을 꺼내 해당 화면을 열고 바로 지운다. 외부에 노출 안 됨. */
class CallActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as EveApp
        val id = intent.getIntExtra(CallNotifier.EXTRA_ID, -1)
        val p = app.callFollowUps.get(id)
        CallNotifier.cancel(this, id)
        if (p != null) {
            app.callFollowUps.remove(id)
            CallActions.run(this, p.item)
        }
        finish()
    }
}

class CallDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(CallNotifier.EXTRA_ID, -1)
        (context.applicationContext as EveApp).callFollowUps.remove(id)
        CallNotifier.cancel(context, id)
    }
}

/** 알림에서 답하기. 답은 작업으로 넘겨 AI로 항목을 완성한다(네트워크 필요). */
class CallReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(CallNotifier.EXTRA_ID, -1)
        val answer = android.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CallNotifier.KEY_ANSWER)
            ?.toString()?.trim()?.take(CallFollowUps.MAX_ANSWER)
        CallNotifier.cancel(context, id)
        if (id < 0 || answer.isNullOrEmpty()) return
        answerFollowUp(context, id, answer)
    }
}
