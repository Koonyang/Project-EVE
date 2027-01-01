package dev.eve.assistant.access

import android.content.Context
import dev.eve.assistant.card.VilleCards
import eve.core.routine.MatchLevel
import eve.core.routine.Routine
import eve.core.routine.StepResolution
import eve.core.routine.UiNode
import eve.core.routine.label
import eve.core.routine.resolveStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed interface PlayResult {
    data object Ok : PlayResult
    /** step은 1부터. index는 0부터 센 막힌 단계(AI가 여기서 이어받음). */
    data class Failed(val step: Int, val label: String) : PlayResult {
        val index get() = step - 1
    }
    data object ServiceOff : PlayResult
    data object AppMissing : PlayResult
}

/**
 * 녹화한 단계를 재생. 단계마다 정확히 일치하는 버튼을 최대 8초(0.5초 간격) 기다리고, 없으면 최대 5번 스크롤.
 * 그래도 없을 때만 느슨한 일치(낮은 단계)를 한 번 시도한다. 누른 뒤엔 화면이 바뀔 때까지 기다린다.
 * 좌표(POINT) 단계는 화면이 멈추길 기다렸다가 녹화한 위치를 실제 터치로 누른다.
 * 스크롤(SWIPE) 단계는 화면이 멈추길 기다렸다가 녹화한 쓸어 넘기기를 그대로 하고, 스크롤이 멈출 때까지 기다린다.
 */
class RoutinePlayer(private val context: Context) {
    private companion object {
        const val POLL_MS = 500L
        const val WAIT_POLLS = 16
        const val MAX_SCROLLS = 5
        const val LAUNCH_SETTLE_MS = 1500L
        const val CHANGE_POLLS = 6
        const val CLICK_RETRIES = 3
        const val STABLE_MIN_MS = 1000L
        const val SCROLL_SETTLE_MS = 900L
    }

    /** 손짓이 카드를 누르지 않게 재생하는 동안 카드를 치운다. */
    suspend fun play(r: Routine): PlayResult = VilleCards.held { steps(r) }

    private suspend fun steps(r: Routine): PlayResult {
        val svc = EveAccessibilityService.instance ?: return PlayResult.ServiceOff
        val launched = withContext(Dispatchers.Main) { EveAccessibilityService.launchFresh(context, r.packageName) }
        if (!launched) return PlayResult.AppMissing
        delay(LAUNCH_SETTLE_MS) // 이전 화면이 남아 있는 동안 누르지 않도록
        var i = 0
        var retries = 0
        while (i < r.steps.size) {
            val step = r.steps[i]
            if (step.level == MatchLevel.SWIPE) {
                waitStable(svc)
                if (!svc.swipeAt(step.x ?: 500, step.y ?: 700, step.x2 ?: 500, step.y2 ?: 300, step.ms ?: 300L)) {
                    return PlayResult.Failed(i + 1, step.label())
                }
                i++
                if (i < r.steps.size) waitStable(svc) // 관성 스크롤·웹 화면 갱신이 끝날 때까지
                continue
            }
            if (step.level == MatchLevel.POINT) {
                // 화면 정보가 없는 버튼: 화면이 멈출 때까지 기다렸다가 녹화한 위치를 실제 터치
                val before = waitStable(svc)
                if (!withContext(Dispatchers.Main) { svc.tapAt(step.x ?: 500, step.y ?: 500) }) {
                    return PlayResult.Failed(i + 1, step.label())
                }
                i++
                if (i < r.steps.size) waitForChange(svc, before)
                continue
            }
            val (res, found) = withContext(Dispatchers.Default) { await(svc, r, i) }
            val (node, next) = when (res) {
                is StepResolution.Found -> res.node to res.index + 1
                is StepResolution.Skipped -> res.node to res.nextIndex + 1
                StepResolution.Missing -> return PlayResult.Failed(i + 1, step.label())
            }
            val snap = found!!
            val before = foregroundSig(svc)
            if (!svc.click(snap, node)) {
                if (++retries > CLICK_RETRIES) return PlayResult.Failed(i + 1, step.label())
                delay(POLL_MS)
                continue
            }
            retries = 0
            i = next
            // 마지막 단계도 확인한다: 접근성 클릭이 true를 줬는데 화면이 안 바뀜(웹 버튼 등이 ACTION_CLICK을 무시)
            // → 실제 터치로 재시도. 예전엔 마지막 단계는 확인을 건너뛰어 '찾기만 하고 안 누른' 채 끝났다.
            if (!waitForChange(svc, before)) {
                if (svc.tap(snap, node)) waitForChange(svc, before)
            }
        }
        return PlayResult.Ok
    }


    /** 앞에 떠 있는 앱 화면(다른 앱으로 넘어가도 따라감). */
    private suspend fun foregroundSig(svc: EveAccessibilityService): Int? =
        withContext(Dispatchers.Default) { svc.foregroundSnapshot()?.first?.root?.let(::screenSignature) }

    private suspend fun waitForChange(svc: EveAccessibilityService, before: Int?): Boolean {
        repeat(CHANGE_POLLS) {
            delay(POLL_MS)
            val now = foregroundSig(svc) ?: return@repeat
            if (now != before) return true
        }
        return false
    }

    /** 최소 STABLE_MIN_MS 기다린 뒤, 화면 정보가 두 번 연속 같아질 때까지(최대 CHANGE_POLLS번). 그때 값을 돌려준다. */
    private suspend fun waitStable(svc: EveAccessibilityService): Int? {
        delay(STABLE_MIN_MS)
        var last = foregroundSig(svc)
        repeat(CHANGE_POLLS) {
            delay(POLL_MS)
            val now = foregroundSig(svc)
            if (now == last) return now
            last = now
        }
        return last
    }

    private suspend fun await(svc: EveAccessibilityService, r: Routine, i: Int): Pair<StepResolution, Snapshot?> {
        val pkg = r.steps[i].pkg ?: r.packageName
        var last: Snapshot? = null
        repeat(WAIT_POLLS) {
            svc.currentSnapshot(pkg)?.let { snap ->
                last = snap
                val res = resolveStep(snap.root, r.steps, i)
                if (res != StepResolution.Missing) return res to snap
            }
            delay(POLL_MS)
        }
        // 녹화 때와 스크롤 위치가 다를 수 있음 → 가장 넓은 스크롤 영역(없으면 화면 쓸기, 웹 페이지 등)을 내리며 찾는다.
        // 화면이 더 안 바뀌면 끝까지 내려간 것이니 멈춘다.
        for (attempt in 1..MAX_SCROLLS) {
            val snap = last ?: break
            val before = screenSignature(snap.root)
            if (!svc.scroll(snap, null, up = false)) break
            delay(SCROLL_SETTLE_MS)
            val now = svc.currentSnapshot(pkg) ?: break
            last = now
            val res = resolveStep(now.root, r.steps, i)
            if (res != StepResolution.Missing) return res to now
            if (screenSignature(now.root) == before) break
        }
        val snap = svc.currentSnapshot(pkg) ?: last ?: return StepResolution.Missing to null
        val res = resolveStep(snap.root, r.steps, i, fallback = true)
        return res to snap.takeIf { res != StepResolution.Missing }
    }
}
