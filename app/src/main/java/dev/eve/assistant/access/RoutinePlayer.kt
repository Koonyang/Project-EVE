package dev.eve.assistant.access

import android.content.Context
import eve.core.routine.Routine
import eve.core.routine.StepResolution
import eve.core.routine.UiNode
import eve.core.routine.flatten
import eve.core.routine.label
import eve.core.routine.resolveStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed interface PlayResult {
    data object Ok : PlayResult
    data class Failed(val step: Int, val label: String) : PlayResult
    data object ServiceOff : PlayResult
    data object AppMissing : PlayResult
}

/**
 * 녹화한 단계를 재생. 단계마다 정확히 일치하는 버튼을 최대 8초(0.5초 간격) 기다리고, 없으면 최대 5번 스크롤.
 * 그래도 없을 때만 느슨한 일치(낮은 단계)를 한 번 시도한다. 누른 뒤엔 화면이 바뀔 때까지 기다린다.
 */
class RoutinePlayer(private val context: Context) {
    private companion object {
        const val POLL_MS = 500L
        const val WAIT_POLLS = 16
        const val MAX_SCROLLS = 5
        const val LAUNCH_SETTLE_MS = 1500L
        const val CHANGE_POLLS = 6
        const val CLICK_RETRIES = 3
    }

    suspend fun play(r: Routine): PlayResult {
        val svc = EveAccessibilityService.instance ?: return PlayResult.ServiceOff
        val launched = withContext(Dispatchers.Main) { EveAccessibilityService.launchFresh(context, r.packageName) }
        if (!launched) return PlayResult.AppMissing
        delay(LAUNCH_SETTLE_MS) // 이전 화면이 남아 있는 동안 누르지 않도록
        var i = 0
        var retries = 0
        while (i < r.steps.size) {
            val (res, snap) = withContext(Dispatchers.Default) { await(svc, r, i) }
            val (node, next) = when (res) {
                is StepResolution.Found -> res.node to res.index + 1
                is StepResolution.Skipped -> res.node to res.nextIndex + 1
                StepResolution.Missing -> return PlayResult.Failed(i + 1, r.steps[i].label())
            }
            val before = signature(snap!!.root)
            if (!svc.click(snap, node)) {
                if (++retries > CLICK_RETRIES) return PlayResult.Failed(i + 1, r.steps[i].label())
                delay(POLL_MS)
                continue
            }
            retries = 0
            i = next
            if (i < r.steps.size && !waitForChange(svc, r.packageName, before)) {
                // 접근성 클릭이 true를 줬는데 화면이 안 바뀜(앱이 ACTION_CLICK을 무시) → 실제 터치로 재시도
                if (svc.tap(snap, node)) waitForChange(svc, r.packageName, before)
            }
        }
        return PlayResult.Ok
    }

    private fun signature(root: UiNode): Int =
        root.flatten().joinToString("|") { "${it.text}/${it.contentDesc}/${it.viewId}" }.hashCode()

    private suspend fun waitForChange(svc: EveAccessibilityService, pkg: String, before: Int): Boolean {
        repeat(CHANGE_POLLS) {
            delay(POLL_MS)
            val now = withContext(Dispatchers.Default) { svc.currentSnapshot(pkg) } ?: return@repeat
            if (signature(now.root) != before) return true
        }
        return false
    }

    private suspend fun await(svc: EveAccessibilityService, r: Routine, i: Int): Pair<StepResolution, Snapshot?> {
        var last: Snapshot? = null
        repeat(WAIT_POLLS) {
            svc.currentSnapshot(r.packageName)?.let { snap ->
                last = snap
                val res = resolveStep(snap.root, r.steps, i)
                if (res != StepResolution.Missing) return res to snap
            }
            delay(POLL_MS)
        }
        repeat(MAX_SCROLLS) {
            val snap = last ?: return@repeat
            if (!svc.scrollForward(snap)) return@repeat
            delay(POLL_MS)
            val now = svc.currentSnapshot(r.packageName) ?: return@repeat
            last = now
            val res = resolveStep(now.root, r.steps, i)
            if (res != StepResolution.Missing) return res to now
        }
        val snap = svc.currentSnapshot(r.packageName) ?: last ?: return StepResolution.Missing to null
        val res = resolveStep(snap.root, r.steps, i, fallback = true)
        return res to snap.takeIf { res != StepResolution.Missing }
    }
}
