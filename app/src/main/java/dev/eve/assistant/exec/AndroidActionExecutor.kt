package dev.eve.assistant.exec

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.telephony.SmsManager
import eve.core.Action
import eve.core.ActionExecutor
import eve.core.AppEntry
import eve.core.ConfirmGate
import eve.core.ActionGuard
import eve.core.SecurityContext
import eve.core.Unlocker
import eve.core.matchApp
import eve.core.appNotFound
import eve.core.searchUrl
import eve.core.NEED_UNLOCK
import eve.core.routine.Routine
import eve.core.routine.fallbackGoal
import dev.eve.assistant.access.PlayResult
import dev.eve.assistant.access.RoutinePlayer
import dev.eve.assistant.access.AndroidScreenDevice
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.access.ScreenOverlay
import eve.core.ChatApiException
import eve.core.ChatClient
import eve.core.screen.SCREEN_STOPPED
import eve.core.screen.ScreenAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.supervisorScope
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Notification
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SCREEN_MAX_STEPS = 15
private const val LAUNCH_SETTLE_MS = 1500L
private const val CLOSE_SETTLE_MS = 800L
private const val RETURN_GRACE_MS = 3000L

class AndroidActionExecutor(
    private val context: Context,
    private val gate: ConfirmGate,
    private val securityProvider: () -> SecurityContext = { SecurityContext() },
    private val unlockerProvider: () -> Unlocker? = { null },
    private val onLaunched: () -> Unit = {},
    private val routines: () -> List<Routine> = { emptyList() },
    /** 재생 후 결과. 대화창이 닫힌 뒤라 따로 음성으로 알릴 때 사용. */
    private val onRoutineResult: (String) -> Unit = {},
    /** AI 화면 조작에 쓸 클라이언트. 설정이 안 돼 있으면 null. */
    private val screenClient: () -> ChatClient? = { null },
    /** 빌레 앱 화면을 뒤로 보내 원래 앱이 보이게 한다(앱 안 대화에서 '지금 화면' 조작할 때). */
    private val onNeedBackground: () -> Unit = {},
    /** 사용자 장기 기억 저장소. */
    private val memory: dev.eve.assistant.data.MemoryStore? = null,
    private val talks: eve.core.memory.TalkKeeper? = null,
    /** 앱을 열고 시작한 AI 화면 조작이 성공했을 때 그 경로(루틴 저장 제안용). */
    private val onScreenLearned: (goal: String, pkg: String, steps: List<eve.core.routine.RoutineStep>) -> Unit = { _, _, _ -> },
    /** 루틴이 막혔는데 AI가 이어서 끝냈을 때: 막힌 단계 번호(0부터)와 AI가 간 경로. */
    private val onRoutineRepaired: (Routine, failedIndex: Int, steps: List<eve.core.routine.RoutineStep>) -> Unit = { _, _, _ -> },
    /** 루틴 재생·AI 화면 조작 실패 기록. */
    private val onFailure: (eve.core.axiom.FailureEvent) -> Unit = {},
) : ActionExecutor {

    @Volatile private var screenJob: Job? = null
    @Volatile private var stopRequested = false
    @Volatile private var screenStartedAt = 0L

    /**
     * 진행 중인 AI 화면 조작을 멈춘다. 작업이 막 시작되는 중이어도 놓치지 않도록 표시를 남긴다.
     * fromReturn: 빌레 앱 화면이 다시 보여서 부르는 경우. 시작 직후 대화창이 닫히며 잠깐 보이는 건 무시한다.
     */
    fun stopScreen(fromReturn: Boolean = false) {
        if (fromReturn && System.currentTimeMillis() - screenStartedAt < RETURN_GRACE_MS) return
        stopRequested = true
        screenJob?.cancel()
    }

    private val device = DeviceController(context)

    private val webHttp by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private val pageReader by lazy { eve.core.web.PageReader(webHttp) }

    /** 키가 있으면 직접 찾고, 없으면 네이버 검색 화면을 연다. */
    private suspend fun webSearch(a: Action.WebSearch): String {
        val s = (context.applicationContext as dev.eve.assistant.EveApp).settings
        if (s.tavilyKey.isBlank()) {
            val opened = searchUrl("네이버", a.query)?.let { view(it) == null } ?: false
            return (if (opened) "네이버 검색 화면을 열었어. " else "") + "설정 > 웹 검색에서 Tavily 키를 넣으면 내가 직접 찾아줄 수 있어"
        }
        return try {
            eve.core.web.formatHits(eve.core.web.TavilySearch(webHttp, s.tavilyKey).search(a.query, a.kind))
        } catch (e: eve.core.web.WebSearchException) {
            e.message ?: "검색 실패"
        }
    }

    /** 직접 찾고, 안 되면 네이버지도에서 그 검색어를 연다. */
    private suspend fun nearby(query: String): String =
        when (val r = (context.applicationContext as dev.eve.assistant.EveApp).departures.nearby(query)) {
            is eve.core.travel.NearbyResult.Found -> r.text
            is eve.core.travel.NearbyResult.Missed -> {
                val word = eve.core.travel.nearbyQuery(query)
                val opened = searchUrl("네이버지도", word)?.let { view(it) == null } ?: false
                r.reason + if (opened) ". 대신 네이버지도에서 '$word' 검색을 열었어" else ""
            }
        }

    private val guard = ActionGuard(
        security = securityProvider,
        confirm = { title, detail -> gate.ask(title, detail) },
        unlocker = unlockerProvider,
    )

    override suspend fun execute(action: Action): String {
        val target = (action as? Action.SendSms)?.to ?: (action as? Action.Call)?.to
        val favorite = target != null && isFavorite(target)
        guard.check(action, favorite) { describeForConfirm(action) }?.let { return it }
        return executeAction(action)
    }

    private suspend fun describeForConfirm(action: Action): Pair<String, String> = when (action) {
        is Action.SendSms -> "문자 보내기" to "받는 사람: ${describe(action.to)}\n\n${action.body}"
        is Action.Call -> "전화 걸기" to describe(action.to)
        is Action.OpenApp -> "앱 실행" to action.name
        is Action.SearchInApp -> "검색" to "${action.app}: ${action.query}"
        is Action.OpenUrl -> "열기" to action.url
        is Action.RunRoutine -> "루틴 실행" to action.name
        is Action.OperateScreen -> "화면 조작" to (action.app?.let { "$it: " }.orEmpty() + action.goal)
        is Action.NearbyPlace -> "주변 찾기" to action.query
        is Action.TravelTime -> "길찾기" to action.to
        is Action.DepartureAlert -> "출발 알림" to "${action.to} · ${action.arriveBy.replace('T', ' ')}까지"
        is Action.DepartureCancel -> "출발 알림 끄기" to action.to
        is Action.Interpret -> "통역" to (action.language ?: "대화 통역")
        else -> "실행" to action.toString()
    }

    private suspend fun executeAction(action: Action): String {
        return when (action) {
        is Action.SetAlarm -> {
            val i = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, action.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            action.label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            action.days?.let { i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(it)) }
            start(i, launches = false) ?: "알람을 %02d:%02d에 맞춤".format(action.hour, action.minute)
        }

        is Action.SetTimer -> {
            val i = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            action.label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            start(i, launches = false) ?: "타이머 ${action.seconds}초 시작"
        }

        is Action.FindContact -> missing(Manifest.permission.READ_CONTACTS) ?: findContacts(action.name)

        is Action.SendSms -> missing(Manifest.permission.SEND_SMS) ?: run {
            val who = describe(action.to)
            withContext(Dispatchers.IO) {
                val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
                else @Suppress("DEPRECATION") SmsManager.getDefault()
                sms.sendMultipartTextMessage(action.to, null, sms.divideMessage(action.body), null, null)
            }
            "문자 전송함: $who"
        }

        is Action.Call -> missing(Manifest.permission.CALL_PHONE) ?: run {
            val who = describe(action.to)
            start(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", action.to, null)), launches = true)
                ?: "전화 거는 중: $who"
        }

        is Action.OpenApp -> {
            val apps = launcherApps()
            val app = matchApp(action.name, apps)
            if (app == null) appNotFound(action.name, apps)
            else {
                val i = context.packageManager.getLaunchIntentForPackage(app.packageName)
                if (i == null) "앱을 실행할 수 없음: ${app.label}"
                else start(i, launches = true) ?: "${app.label} 실행함"
            }
        }

        is Action.SearchInApp -> {
            val url = searchUrl(action.app, action.query)
            if (url == null) "지원하지 않는 앱: ${action.app}"
            else view(url) ?: "${action.app}에서 '${action.query}' 검색 결과를 엶"
        }

        is Action.OpenUrl -> view(action.url) ?: "열었음: ${action.url}"

        is Action.RunRoutine -> runRoutine(action.name)

        is Action.OperateScreen -> operateScreen(action)

        is Action.Remember -> memory?.let { it.add(action.fact, action.topic); "기억함: ${action.fact}" } ?: "기억 저장소 없음"

        is Action.RecallMemory -> eve.core.memory.recallText(
            action.query, memory?.recall(action.query).orEmpty(), talks?.recall(action.query),
        )

        is Action.LookAtScreen -> lookAtScreen()

        is Action.DeviceControl -> device.run(action)

        is Action.WebSearch -> webSearch(action)

        is Action.ReadPage -> pageReader.read(action.url)

        is Action.CalendarList, is Action.CalendarAdd, is Action.CalendarUpdate, is Action.CalendarDelete ->
            (context.applicationContext as dev.eve.assistant.EveApp).calendarActions.run(action)

        is Action.NearbyPlace -> nearby(action.query)

        is Action.TravelTime, is Action.DepartureAlert, is Action.DepartureCancel ->
            (context.applicationContext as dev.eve.assistant.EveApp).departures.run(action)

        is Action.Interpret -> openInterpreter(action.language)

        is Action.Calculate -> eve.core.calc.Calc.eval(eve.core.calc.Calc.normalizeKoreanNumbers(action.expr))
            ?.let(eve.core.calc.Calc::format) ?: "계산할 수 없는 식: ${action.expr}"

        is Action.Forget -> {
            val gone = memory?.remove(action.fact).orEmpty().map { it.text }
            val talksGone = talks?.forget(listOf(action.fact) + gone) ?: 0
            eve.core.memory.forgetText(action.fact, gone, talksGone)
        }
        }
    }

    /** "이거 봐줘": 앞 화면 글자를 가려서 돌려준다. 보호된 화면은 읽지 않는다. 기록하지 않는다. */
    private fun lookAtScreen(): String {
        val svc = EveAccessibilityService.instance ?: return "접근성 권한이 필요해요"
        val (snap, pkg) = svc.foregroundSnapshot() ?: return "지금 화면을 읽을 수 없어요"
        val excluded = (context.applicationContext as dev.eve.assistant.EveApp).settings.awareExcludedApps
        if (eve.core.aware.ScreenGuard.skip(snap.root, pkg, excluded, onDemand = true)) return "이 화면은 볼 수 없어요(보호된 화면)"
        val text = eve.core.call.Redactor.redact(eve.core.aware.ScreenGuard.screenText(snap.root))
        return eve.core.aware.ScreenGuard.toolResult(text)
    }

    private suspend fun openInterpreter(language: String?): String {
        val s = (context.applicationContext as dev.eve.assistant.EveApp).settings
        val lang = if (language == null) s.interpretLang
            else eve.core.interpret.interpretLang(language) ?: return "영어·일본어·중국어만 통역할 수 있어요"
        if (!s.isConfigured) return "설정에서 AI 서버를 먼저 입력해 주세요"
        return start(dev.eve.assistant.interpret.InterpretActivity.intent(context, lang), launches = true)
            ?: "${lang.label} 통역 화면을 열었어요"
    }

    private suspend fun runRoutine(name: String): String {
        val key = name.filterNot { it.isWhitespace() }.lowercase()
        val r = routines().firstOrNull { it.name.filterNot { c -> c.isWhitespace() }.lowercase() == key }
            ?: return "등록된 루틴 없음: $name"
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        if (locked && unlockerProvider()?.unlock() != true) return NEED_UNLOCK
        withContext(Dispatchers.Main) { onLaunched() }
        val out = when (val res = RoutinePlayer(context).play(r)) {
            PlayResult.Ok -> "${r.name} 화면 열었어요"
            is PlayResult.Failed -> {
                onFailure(eve.core.axiom.FailureEvent(System.currentTimeMillis(), eve.core.axiom.FailureKind.ROUTINE,
                    routine = r.name, step = res.step, label = res.label, reason = "missing_step"))
                aiTakeover(r, res)
                    ?: "${res.step}단계 '${res.label}'을 못 찾았어요. 다시 녹화해 주세요".also { notifyFailure(it) }
            }
            PlayResult.ServiceOff -> "접근성 권한이 꺼져 있어요. 빌레 앱 루틴 탭에서 켜 주세요"
            PlayResult.AppMissing -> "앱이 설치되어 있지 않아요"
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(context, out, Toast.LENGTH_LONG).show()
            onRoutineResult(out)
        }
        return out
    }

    /** 재생이 막힌 단계부터 AI 화면 조작이 이어받는다. AI 설정이 없으면 null. */
    private suspend fun aiTakeover(r: Routine, res: PlayResult.Failed): String? {
        val svc = EveAccessibilityService.instance ?: return null
        val client = screenClient() ?: return null
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "${res.step}단계 '${res.label}'이 안 보여서 AI가 이어서 할게요", Toast.LENGTH_SHORT).show()
        }
        stopRequested = false
        screenStartedAt = System.currentTimeMillis()
        return "AI 이어받기: " + runScreenAgent(svc, client, fallbackGoal(r, res.index)) { agent ->
            if (agent.finished) eve.core.screen.LearnedRoutines.steps(agent.trace)?.let { onRoutineRepaired(r, res.index, it) }
        }
    }

    private suspend fun operateScreen(a: Action.OperateScreen): String {
        val svc = EveAccessibilityService.instance ?: return "접근성 권한이 꺼져 있어요. 빌레 앱 루틴 탭에서 켜 주세요"
        val client = screenClient() ?: return "설정에서 AI 서버를 먼저 입력해 주세요"
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        if (locked && unlockerProvider()?.unlock() != true) return NEED_UNLOCK
        val pkg = a.app?.let { name ->
            val apps = launcherApps()
            matchApp(name, apps)?.packageName ?: return appNotFound(name, apps)
        }
        stopRequested = false
        screenStartedAt = System.currentTimeMillis()
        withContext(Dispatchers.Main) {
            onLaunched()
            if (pkg == null) onNeedBackground()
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
                if (pkg != null) eve.core.screen.LearnedRoutines.steps(agent.trace)?.let { onScreenLearned(a.goal, pkg, it) }
            } else eve.core.axiom.Failures.screenReason(agent.outcome)?.let { reason ->
                onFailure(eve.core.axiom.FailureEvent(System.currentTimeMillis(), eve.core.axiom.FailureKind.SCREEN,
                    pkg = pkg, app = a.app, reason = reason))
            }
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(context, out, Toast.LENGTH_LONG).show()
            onRoutineResult(out)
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
        return supervisorScope {
            lateinit var overlay: ScreenOverlay
            overlay = withContext(Dispatchers.Main) {
                // 중지는 바로 보이게: 오버레이를 먼저 내리고 작업 취소(진행 중 요청은 취소로 끊김)
                ScreenOverlay(svc, onStop = { overlay.hide(); stopScreen() }).also { it.show() }
            }
            val device = AndroidScreenDevice(svc, { p ->
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
            }, overlay)
            lateinit var agent: ScreenAgent
            val job = async {
                agent = ScreenAgent(
                    client, device,
                    confirmRisk = { label ->
                        withContext(Dispatchers.Main) { onRoutineResult("'$label' 누를까요?") } // 읽기 설정이 켜져 있으면 음성으로도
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
        }
    }

    private fun notifyFailure(text: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("routine", "루틴", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(
            7301,
            Notification.Builder(context, "routine")
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("루틴 실패")
                .setContentText(text)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** null이면 성공, 아니면 오류 문자열. */
    private suspend fun start(intent: Intent, launches: Boolean): String? = withContext(Dispatchers.Main) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (launches) onLaunched()
            null
        } catch (e: ActivityNotFoundException) {
            "처리할 수 있는 앱 없음"
        } catch (e: SecurityException) {
            "권한 없음: ${e.message}"
        }
    }

    private suspend fun view(url: String): String? =
        start(Intent(Intent.ACTION_VIEW, Uri.parse(url)), launches = true)?.let {
            if (it == "처리할 수 있는 앱 없음") "열 수 있는 앱 없음" else it
        }

    private fun missing(permission: String): String? =
        if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) null
        else "권한 없음: ${permission.substringAfterLast('.')}. EVE 앱의 '시작하기' 화면에서 권한을 허용해 달라고 안내할 것"

    private fun launcherApps(): List<AppEntry> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
    }

    private suspend fun findContacts(name: String): String = withContext(Dispatchers.IO) {
        val cols = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val found = linkedSetOf<String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        )?.use { c ->
            while (c.moveToNext() && found.size < 5) {
                found += "${c.getString(0)}: ${c.getString(1).filter { it.isDigit() || it == '+' }}"
            }
        }
        if (found.isEmpty()) "'$name'과 일치하는 연락처 없음" else found.joinToString("\n")
    }

    /** 번호에 해당하는 연락처 이름이 있으면 "이름 (번호)" 형태로. */
    private suspend fun describe(number: String): String = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext number
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val name = try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) {
            null
        }
        if (name == null) number else "$name ($number)"
    }

    /** 번호가 즐겨찾기(별표) 연락처인지. */
    private suspend fun isFavorite(number: String): Boolean = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext false
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.STARRED), null, null, null)
                ?.use { c -> generateSequence { if (c.moveToNext()) c.getInt(0) else null }.any { it == 1 } } ?: false
        } catch (e: Exception) {
            false
        }
    }


}
