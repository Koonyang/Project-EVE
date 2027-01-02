package dev.eve.assistant.ride

import android.content.Context
import android.content.Intent
import dev.eve.assistant.EveApp
import eve.core.Action
import eve.core.ride.RideSave
import eve.core.ride.RideStart
import eve.core.ride.RideText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** 내릴 곳에서 깨우기를 시키고 묻는 곳. 지켜보는 일은 [RideService]. */
class Rides(private val app: EveApp) {
    suspend fun run(a: Action.Travel): String = when (a) {
        is Action.RideWake -> start(a.to)
        Action.RideStop -> if (RideService.progress.value == null) "켜 둔 내릴 역 알림이 없어" else { stop(app); "내릴 곳에서 깨우기를 껐어" }
        Action.RideLeft -> RideService.progress.value ?: "켜 둔 내릴 역 알림이 없어"
        else -> "지원하지 않는 동작"
    }

    private suspend fun start(to: String): String {
        val plan = when (val r = app.departures.planRide(to)) {
            is RideStart.Missed -> return "오류: ${r.reason}"
            is RideStart.Ready -> r.plan
        }
        app.settings.rideSave = RideSave(plan, System.currentTimeMillis())
        val ready = CompletableDeferred<Boolean>()
        RideService.starting = ready
        val ok = runCatching { app.startService(Intent(app, RideService::class.java)) }.isSuccess &&
            withTimeoutOrNull(START_MS) { ready.await() } == true
        if (ok) return RideText.started(plan)
        app.settings.rideSave = null
        return "오류: 지켜보기를 못 켰어. 설정 > 내릴 역 깨우기에서 위치를 '항상 허용'으로 바꾸거나, 앱을 열고 다시 시켜 줘"
    }

    /** 폰이 꺼졌다 켜진 것처럼 이어 갈 수 없게 된 길은 남기지 않는다. */
    fun forgetOld() { app.settings.rideSave?.let { if (System.currentTimeMillis() - it.startedAt !in 0..OLD_MS) app.settings.rideSave = null } }

    companion object {
        private const val START_MS = 5_000L
        private const val OLD_MS = 6 * 3_600_000L
        fun stop(c: Context) { c.stopService(Intent(c, RideService::class.java)) }
    }
}
