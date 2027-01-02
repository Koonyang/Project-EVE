package dev.eve.assistant.exec

import android.app.KeyguardManager
import android.content.Context
import android.widget.Toast
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.AndroidScreenDevice
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.access.PlayResult
import dev.eve.assistant.access.RoutinePlayer
import dev.eve.assistant.access.ScreenCover
import dev.eve.assistant.access.ScreenOverlay
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import dev.eve.assistant.data.SecureSettings
import eve.core.Action
import eve.core.ChatApiException
import eve.core.ChatClient
import eve.core.NEED_UNLOCK
import eve.core.Unlocker
import eve.core.appNotFound
import eve.core.aware.ScreenGuard
import eve.core.axiom.FailureEvent
import eve.core.axiom.FailureKind
import eve.core.axiom.Failures
import eve.core.call.Redactor
import eve.core.matchApp
import eve.core.routine.Routine
import eve.core.routine.RoutineStep
import eve.core.routine.RoutineTimes
import eve.core.routine.fallbackGoal
import eve.core.routine.noRoutine
import eve.core.routine.noRoutineToChange
import eve.core.routine.routineNamed
import eve.core.screen.LearnedRoutines
import eve.core.screen.SCREEN_STOPPED
import eve.core.screen.ScreenAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext

private const val SCREEN_MAX_STEPS = 15
private const val LAUNCH_SETTLE_MS = 1500L
private const val CLOSE_SETTLE_MS = 800L
private const val RETURN_GRACE_MS = 3000L
private const val FAILED_ID = 7302

/** 화면 조작이 대화 쪽에 알리거나 물어보는 것들. */
class ScreenHooks(
    val unlocker: () -> Unlocker?,
    /** 다른 앱 화면을 띄우기 직전(대화창 닫기). */
    val onLaunched: () -> Unit,
    /** 빌레 앱 화면을 뒤로 보내 원래 앱이 보이게 한다(앱 안 대화에서 '지금 화면' 조작할 때). */
    val onNeedBackground: () -> Unit,
    val routines: () -> List<Routine>,
    /** 재생 후 결과. 대화창이 닫힌 뒤라 따로 음성으로 알릴 때 사용. */
    val onResult: (String) -> Unit,
    /** AI 화면 조작에 쓸 클라이언트. 설정이 안 돼 있으면 null. */
    val client: () -> ChatClient?,
    /** 앱을 열고 시작한 AI 화면 조작이 성공했을 때 그 경로(루틴 저장 제안용). */
    val onLearned: (goal: String, pkg: String, steps: List<RoutineStep>) -> Unit,
    /** 루틴이 막혔는데 AI가 이어서 끝냈을 때: 막힌 단계 번호(0부터)와 AI가 간 경로. */
    val onRepaired: (Routine, failedIndex: Int, steps: List<RoutineStep>) -> Unit,
    /** 루틴 재생·AI 화면 조작 실패 기록. */
    val onFailure: (FailureEvent) -> Unit,
)

/** 루틴 재생, AI 화면 조작, 화면 읽기. */
class ScreenHandler(
    private val context: Context,
    private val launcher: Launcher,
    private val settings: SecureSettings,
    private val hooks: ScreenHooks,
) {
    @Volatile private var screenJob: Job? = null
    @Volatile private var stopRequested = false
    @Volatile private var screenStartedAt = 0L

    /**
     * 진행 중인 AI 화면 조작을 멈춘다. 작업이 막 시작되는 중이어도 놓치지 않도록 표시를 남긴다.
     * fromReturn: 빌레 앱 화면이 다시 보여서 부르는 경우. 시작 직후 대화창이 닫히며 잠깐 보이는 건 무시한다.
     */
    fun stop(fromReturn: Boolean = false) {
        if (fromReturn && System.currentTimeMillis() - screenStartedAt < RETURN_GRACE_MS) return
        stopRequested = true
        screenJob?.cancel()
    }

    suspend fun run(action: Action.Screen): String = when (action) {
        is Action.RunRoutine -> runRoutine(action.name)
        is Action.ScheduleRoutine -> schedule(action)
        is Action.OperateScreen -> operateScreen(action)
        is Action.LookAtScreen -> lookAtScreen()
    }

    /** "이거 봐줘": 앞 화면 글자를 가려서 돌려준다. 보호된 화면은 읽지 않는다. 기록하지 않는다. */
    private suspend fun lookAtScreen(): String {
        if (!settings.screenAwareEnabled) return "오류: 화면 인식이 꺼져 있음. 빌레 앱의 설정 > 알림·화면 인식에서 '화면 인식'을 켜 달라고 그대로 안내해"
        if (!EveAccessibilityService.isEnabled(context)) return "오류: 접근성이 꺼져 있음(앱을 새로 깔면 꺼질 수 있음). 폰 설정 > 접근성 > 설치된 앱에서 빌레를 켜 달라고 그대로 안내해"
        val svc = EveAccessibilityService.instance ?: return "오류: 접근성이 켜져 있지만 멈춰 있음. 폰 설정 > 접근성에서 빌레를 껐다 켜 달라고 그대로 안내해"
        return ScreenCover.aside(svc, pixels = false) { front ->
            val (snap, pkg) = front ?: return@aside "오류: 앞에 떠 있는 앱 화면을 찾지 못함. 읽을 화면을 띄운 채 전원 버튼을 길게 눌러 빌레를 불러 달라고 안내해"
            if (ScreenGuard.skip(snap.root, pkg, settings.awareExcludedApps, onDemand = true)) return@aside "오류: 비밀번호 칸이 있거나 은행·결제 앱이라 보호된 화면. 그래서 읽지 않는다고 안내해"
            val text = ScreenGuard.screenText(snap.root)
            if (text.isBlank()) "오류: 이 화면에는 읽을 글자가 없음(그림으로만 된 화면). 내용을 말로 알려 달라고 안내해"
            else ScreenGuard.toolResult(Redactor.redact(text))
        }
    }

    private fun schedule(a: Action.ScheduleRoutine): String {
        val r = routineNamed(a.name, hooks.routines()) ?: return noRoutineToChange(a.name, hooks.routines())
        val done = RoutineTimes.set((context.applicationContext as EveApp).routineTimer.set(r, a.time))
        return if (a.time != null && !EveAccessibilityService.isEnabled(context)) "$done. 다만 접근성이 꺼져 있어 켜기 전에는 묻지 못한다고 안내해" else done
    }

    private suspend fun runRoutine(name: String): String {
        val r = routineNamed(name, hooks.routines()) ?: return noRoutine(name, hooks.routines())
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        if (locked && hooks.unlocker()?.unlock() != true) return NEED_UNLOCK
        withContext(Dispatchers.Main) { hooks.onLaunched() }
        val out = when (val res = RoutinePlayer(context).play(r)) {
            PlayResult.Ok -> "${r.name} 화면 열었어요"
            is PlayResult.Failed -> {
                hooks.onFailure(FailureEvent(System.currentTimeMillis(), FailureKind.ROUTINE,
                    routine = r.name, step = res.step, label = res.label, reason = "missing_step"))
                aiTakeover(r, res)
                    ?: "${res.step}단계 '${res.label}'을 못 찾았어요. 다시 녹화해 주세요".also { notifyFailure(it) }
            }
            PlayResult.ServiceOff -> "접근성 권한이 꺼져 있어요. 빌레 앱 루틴 탭에서 켜 주세요"
            PlayResult.AppMissing -> "앱이 설치되어 있지 않아요"
        }
        withContext(Dispatchers.Main) {
            VilleCards.result(context, out)
            hooks.onResult(out)
        }
        return out
    }

    /** 재생이 막힌 단계부터 AI 화면 조작이 이어받는다. AI 설정이 없으면 null. */
    private suspend fun aiTakeover(r: Routine, res: PlayResult.Failed): String? {
        val svc = EveAccessibilityService.instance ?: return null
        val client = hooks.client() ?: return null
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "빌레: ${res.step}단계 '${res.label}'이 안 보여서 AI가 이어서 할게요", Toast.LENGTH_SHORT).show()
        }
        stopRequested = false
        screenStartedAt = System.currentTimeMillis()
        return "AI 이어받기: " + runScreenAgent(svc, client, fallbackGoal(r, res.index)) { agent ->
            if (agent.finished) LearnedRoutines.steps(agent.trace)?.let { hooks.onRepaired(r, res.index, it) }
        }
    }

    private suspend fun operateScreen(a: Action.OperateScreen): String {
        val svc = EveAccessibilityService.instance ?: return "접근성 권한이 꺼져 있어요. 빌레 앱 루틴 탭에서 켜 주세요"
        val client = hooks.client() ?: return "설정에서 AI 서버를 먼저 입력해 주세요"
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        if (locked && hooks.unlocker()?.unlock() != true) return NEED_UNLOCK
        val pkg = a.app?.let { name ->
            val apps = launcher.apps()
            matchApp(name, apps)?.packageName ?: return appNotFound(name, apps)
        }
        stopRequested = false
        screenStartedAt = System.currentTimeMillis()
        withContext(Dispatchers.Main) {
            hooks.onLaunched()
            if (pkg == null) hooks.onNeedBackground()
        }
        if (pkg != null) {
            val ok = withContext(Dispatchers.Main) { EveAccessibilityService.launchFresh(context, pkg) }
            if (!ok) return "앱이 설치되어 있지 않아요"
            delay(LAUNCH_SETTLE_MS)
        } else {
            delay(CLOSE_SETTLE_MS) // 대화창이 닫히고 원래 화면이 보이도록
        }
        val out = runScreenAgent(svc, client, a.goal) { agent ->
            if (agent.finished) {
                if (pkg != null) LearnedRoutines.steps(agent.trace)?.let { hooks.onLearned(a.goal, pkg, it) }
            } else Failures.screenReason(agent.outcome)?.let { reason ->
                hooks.onFailure(FailureEvent(System.currentTimeMillis(), FailureKind.SCREEN,
                    pkg = pkg, app = a.app, reason = reason))
            }
        }
        withContext(Dispatchers.Main) {
            VilleCards.result(context, out)
            hooks.onResult(out)
        }
        return out
    }

    /** 오버레이를 띄우고 AI 화면 조작을 돌린다. 앞에 보이는 화면에서 시작. 결과 문장을 돌려준다. */
    private suspend fun runScreenAgent(
        svc: EveAccessibilityService,
        client: ChatClient,
        goal: String,
        onEnd: (ScreenAgent) -> Unit = {},
    ): String {
        val pm = context.packageManager
        return VilleCards.held { supervisorScope {
            lateinit var overlay: ScreenOverlay
            overlay = withContext(Dispatchers.Main) {
                // 중지는 바로 보이게: 오버레이를 먼저 내리고 작업 취소(진행 중 요청은 취소로 끊김)
                ScreenOverlay(svc, onStop = { overlay.hide(); stop() }).also { it.show() }
            }
            val device = AndroidScreenDevice(svc, { p ->
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
            }, overlay)
            lateinit var agent: ScreenAgent
            val job = async {
                agent = ScreenAgent(
                    client, device,
                    confirmRisk = { label ->
                        withContext(Dispatchers.Main) { hooks.onResult("'$label' 누를까요?") } // 읽기 설정이 켜져 있으면 음성으로도
                        overlay.confirm(label)
                    },
                    onProgress = { step, line -> overlay.setProgress(step, SCREEN_MAX_STEPS, line) },
                    maxSteps = SCREEN_MAX_STEPS,
                )
                agent.run(goal).also { onEnd(agent) }
            }
            screenJob = job
            if (stopRequested) job.cancel()
            try {
                job.await()
            } catch (e: CancellationException) {
                if (!currentCoroutineContext().isActive) throw e
                SCREEN_STOPPED
            } catch (e: ChatApiException) {
                e.userMessage
            } catch (e: Exception) {
                "화면 조작 오류: ${e.javaClass.simpleName}"
            } finally {
                screenJob = null
                withContext(NonCancellable + Dispatchers.Main) { overlay.hide() }
            }
        } }
    }

    private fun notifyFailure(text: String) {
        val title = "루틴 실패"
        VilleNotices.post(context, VilleChannel.ROUTINE, null, FAILED_ID,
            VilleNotices.builder(context, VilleChannel.ROUTINE, title, text, title), title, text, listOf(VilleNotices.close(null, FAILED_ID)))
    }
}
