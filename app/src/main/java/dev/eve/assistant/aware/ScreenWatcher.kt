package dev.eve.assistant.aware

import android.app.KeyguardManager
import android.content.Intent
import android.os.Handler
import android.os.Looper
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.call.CallActions
import eve.core.aware.AwareAi
import eve.core.aware.AwarePatterns
import eve.core.aware.ScreenGuard
import eve.core.aware.ScreenThrottle
import eve.core.call.Redactor
import eve.core.chatClientFor
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 화면 자동 인식. 화면이 1.5초 멈추면 글자만 읽고, 기기 안 검사에서 일정이 보일 때만 AI를 부른다.
 * 화면 글자는 메모리에서만 다루고 남기지 않는다.
 */
class ScreenWatcher(private val svc: EveAccessibilityService) {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val throttle = ScreenThrottle()
    private val bubble = AwareBubble(svc)
    private var job: Job? = null
    private val check = Runnable { inspect() }

    fun onChange() {
        val app = svc.applicationContext as EveApp
        if (!app.settings.screenAwareEnabled) return
        handler.removeCallbacks(check)
        handler.postDelayed(check, DEBOUNCE_MS)
    }

    fun stop() {
        handler.removeCallbacks(check)
        bubble.hide()
        scope.cancel()
    }

    /** 디바운스 뒤 호출(메인). 읽기·검사는 백그라운드, 말풍선만 메인에서. */
    private fun inspect() {
        val app = svc.applicationContext as EveApp
        val s = app.settings
        if (!s.screenAwareEnabled || !s.isConfigured) return
        if (svc.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        job?.cancel()
        job = scope.launch {
            try {
                val prepared = withContext(Dispatchers.Default) { prepare(s.awareExcludedApps) } ?: return@launch
                val at = LocalDateTime.now()
                val reply = withContext(Dispatchers.IO) {
                    chatClientFor(s.baseUrl, s.apiKey, s.model, s.fallbackModel)
                        .complete(AwareAi.screenMessages(prepared, at), emptyList()).content
                }
                val event = AwareAi.parseScreen(reply, at) ?: return@launch
                if (!s.screenAwareEnabled) return@launch
                val day = LocalDate.parse(event.date).let { "${it.monthValue}월 ${it.dayOfMonth}일" }
                bubble.show("'${event.title}' $day${event.time?.let { " $it" }.orEmpty()} 캘린더에 넣을까요?") {
                    CallActions.intentFor(event)?.let { i ->
                        runCatching { svc.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ScreenAware", "skip: ${e.javaClass.simpleName}")
            }
        }
    }

    /** 화면을 읽어 보낼 글(가림 처리 끝)을 만든다. 보낼 게 없으면 null. */
    private fun prepare(excluded: Set<String>): String? {
        val (snap, pkg) = svc.foregroundSnapshot() ?: return null
        if (ScreenGuard.skip(snap.root, pkg, excluded)) return null
        val text = ScreenGuard.screenText(snap.root)
        if (throttle.seen("$pkg\u0000$text")) return null
        if (ScreenGuard.isAdult(text) || !AwarePatterns.hasSchedule(text)) return null
        if (!throttle.allow(pkg, System.currentTimeMillis())) return null
        return Redactor.redact(text)
    }

    companion object { const val DEBOUNCE_MS = 1_500L }
}
