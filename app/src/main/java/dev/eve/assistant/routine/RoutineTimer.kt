package dev.eve.assistant.routine

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.CardButton
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.routine.Routine
import eve.core.routine.RoutineTime
import eve.core.routine.RoutineTimes
import java.time.ZonedDateTime

/** 정한 시각이 지나고 처음 잠금을 풀 때 루틴을 할지 묻는다. 언제 물을지는 [RoutineTimes]가 정한다. */
class RoutineTimer(
    private val app: EveApp,
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
    private val run: (String) -> Boolean = { app.controller.runRoutine(it) },
) {
    private val unlocked = object : BroadcastReceiver() {
        // 잠금 화면을 안 쓰는 폰은 화면만 켜진다.
        override fun onReceive(context: Context, intent: Intent) {
            if (!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) check()
        }
    }

    /** 루틴 재생에 접근성이 필요하므로 그 서비스가 켜져 있는 동안만 본다. */
    fun attach(service: EveAccessibilityService) {
        service.registerReceiver(unlocked, IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON) })
    }

    fun detach(service: EveAccessibilityService) { runCatching { service.unregisterReceiver(unlocked) } }

    /** 시각을 바꾸거나(null이면 끄고) 저장한다. 저장한 루틴을 돌려준다. */
    fun set(r: Routine, time: RoutineTime?): Routine {
        val saved = r.copy(time = time?.copy(since = now().toInstant().toEpochMilli()))
        app.routines.save(saved)
        if (time == null) VilleNotices.cancel(app, TAG, r.id.hashCode())
        return saved
    }

    private fun check() {
        if (app.nap.asleep.value) return // 미뤄 둔다. 일어난 뒤 잠금을 풀면 묻는다
        val at = now()
        app.routines.routines.value.forEach { r ->
            val t = r.time ?: return@forEach
            if (!RoutineTimes.due(t, app.settings.routineAsked(r.id), at)) return@forEach
            app.settings.setRoutineAsked(r.id, at.toInstant().toEpochMilli())
            ask(r, t)
        }
    }

    private fun ask(r: Routine, t: RoutineTime) {
        val id = r.id.hashCode()
        val title = "'${r.name}' 지금 할까요?"
        val text = "${RoutineTimes.label(t)}에 하기로 했어요."
        VilleNotices.post(app, VilleChannel.ROUTINE, TAG, id,
            VilleNotices.builder(app, VilleChannel.ROUTINE, title, text, "정한 시각의 루틴이 있어요").setContentIntent(VilleNotices.openApp(app)),
            title, text,
            listOf(CardButton("오늘은 됐어") { VilleNotices.cancel(app, TAG, id) }, CardButton("지금 해") { start(r.id, id) }),
            quiet = true)
    }

    /** 카드가 떠 있는 사이 지우거나 이름을 바꿨을 수 있어 다시 찾는다. */
    private fun start(routineId: String, notice: Int) {
        val r = app.routines.routines.value.firstOrNull { it.id == routineId }
        if (r != null && !run(r.name)) return VilleCards.result(app, "하던 일이 끝나면 다시 눌러 주세요.")
        VilleNotices.cancel(app, TAG, notice)
    }

    private companion object { const val TAG = "routine_time" }
}
