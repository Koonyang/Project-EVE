package dev.eve.assistant.access

import android.content.Context
import eve.core.routine.Routine
import eve.core.routine.StepResolution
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

/** 녹화한 단계를 재생. 단계마다 최대 8초(0.5초 간격) 기다리고, 없으면 최대 5번 스크롤해 본다. */
class RoutinePlayer(private val context: Context) {
    private companion object {
        const val POLL_MS = 500L
        const val WAIT_POLLS = 16
        const val MAX_SCROLLS = 5
    }

    suspend fun play(r: Routine): PlayResult {
        val svc = EveAccessibilityService.instance ?: return PlayResult.ServiceOff
        val launched = withContext(Dispatchers.Main) { EveAccessibilityService.launchFresh(context, r.packageName) }
        if (!launched) return PlayResult.AppMissing
        var i = 0
        while (i < r.steps.size) {
            val (res, snap) = withContext(Dispatchers.Default) { await(svc, r, i) }
            when (res) {
                is StepResolution.Found -> { svc.click(snap!!, res.node); i = res.index + 1 }
                is StepResolution.Skipped -> { svc.click(snap!!, res.node); i = res.nextIndex + 1 }
                StepResolution.Missing -> return PlayResult.Failed(i + 1, r.steps[i].label())
            }
            delay(POLL_MS)
        }
        return PlayResult.Ok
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
            val snap = last ?: return StepResolution.Missing to null
            if (!svc.scrollForward(snap)) return StepResolution.Missing to null
            delay(POLL_MS)
            val now = svc.currentSnapshot(r.packageName) ?: return StepResolution.Missing to null
            last = now
            val res = resolveStep(now.root, r.steps, i)
            if (res != StepResolution.Missing) return res to now
        }
        return StepResolution.Missing to null
    }
}
