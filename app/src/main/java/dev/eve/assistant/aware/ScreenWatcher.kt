package dev.eve.assistant.aware

import android.app.KeyguardManager
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.access.Snapshot
import dev.eve.assistant.call.CallActions
import dev.eve.assistant.card.Card
import dev.eve.assistant.card.CardButton
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleNotices
import eve.core.aware.AwareAi
import eve.core.aware.AwarePatterns
import eve.core.aware.ChatScreen
import eve.core.aware.ScreenGuard
import eve.core.aware.ScreenThrottle
import eve.core.call.FollowUp
import eve.core.call.Redactor
import eve.core.card.CardKind
import eve.core.lightClientFor
import eve.core.perk.Checkout
import eve.core.perk.Order
import eve.core.routine.flatten
import eve.core.routine.normText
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
 * 주문 화면은 AI로 보내지 않고, 저장한 혜택과 폰 안에서만 맞춰 본다.
 */
class ScreenWatcher(private val svc: EveAccessibilityService) {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val throttle = ScreenThrottle()
    private var job: Job? = null
    private var chatJob: Job? = null
    private val chatThrottle = ScreenThrottle()
    private val check = Runnable { inspect() }

    /** 마지막으로 보여 준 혜택과 그때 시각. */
    private var perkShown = "" to 0L

    private fun perkOn(app: EveApp) = app.settings.perkAwareEnabled && app.perks.book.value?.perks?.isNotEmpty() == true

    fun onChange() {
        val app = svc.applicationContext as EveApp
        if (!app.settings.screenAwareEnabled && !app.settings.chatAwareEnabled && !perkOn(app)) return
        handler.removeCallbacks(check)
        handler.postDelayed(check, DEBOUNCE_MS)
    }

    fun stop() {
        handler.removeCallbacks(check)
        scope.cancel()
    }

    /** 디바운스 뒤 호출(메인). 읽기·검사는 백그라운드, 카드만 메인에서. */
    private fun inspect() {
        val app = svc.applicationContext as EveApp
        val s = app.settings
        val perk = perkOn(app)
        val ai = s.isConfigured && (s.screenAwareEnabled || s.chatAwareEnabled)
        if (!perk && !ai) return
        if (svc.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        job?.cancel()
        job = scope.launch {
            try {
                val prepared = withContext(Dispatchers.Default) {
                    val (snap, pkg) = svc.foregroundSnapshot() ?: return@withContext null
                    if (pkg in ScreenGuard.MESSAGING) {
                        if (ai && s.chatAwareEnabled) prepareChat(snap, pkg, s.awareExcludedApps)?.let { withContext(Dispatchers.Main) { askChat(it) } }
                        null
                    } else if (ScreenGuard.skip(snap.root, pkg, s.awareExcludedApps)) {
                        null
                    } else {
                        val order = order(snap)
                        // 주문 화면은 알려줄 혜택이 없어도 AI로 보내지 않는다.
                        if (order != null) {
                            if (perk) withContext(Dispatchers.Main) { showPerks(app, pkg, order) }
                            null
                        } else if (ai && s.screenAwareEnabled) prepare(snap, pkg, s.awareExcludedApps) else null
                    }
                } ?: return@launch
                val at = LocalDateTime.now()
                val reply = withContext(Dispatchers.IO) {
                    lightClientFor(s.baseUrl, s.apiKey, s.model, s.fallbackModel)
                        .complete(AwareAi.screenMessages(prepared, at), emptyList()).content
                }
                val event = AwareAi.parseScreen(reply, at) ?: return@launch
                if (!s.screenAwareEnabled) return@launch
                suggest(event)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ScreenAware", "skip: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun order(snap: Snapshot): Order? =
        Checkout.read(snap.root.flatten().filterNot { it.isPassword }.flatMap { listOfNotNull(normText(it.text), normText(it.contentDesc)) })

    /** 앱 이름으로 쓸 곳을 맞춘다. 같은 내용은 10분에 한 번만. */
    private fun showPerks(app: EveApp, pkg: String, order: Order) {
        val pm = app.packageManager
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        val text = Checkout.bubble(app.perks.book.value ?: return, label, order, LocalDate.now()) ?: return
        val now = System.currentTimeMillis()
        if (perkShown.first == "$pkg\u0000$text" && now - perkShown.second < PERK_AGAIN_MS) return
        perkShown = "$pkg\u0000$text" to now
        val key = "perk"
        VilleCards.post(Card(key, CardKind.RESULT, "혜택", null, text, holdMs = PERK_SHOW_MS, onTap = { VilleCards.remove(key) }))
    }

    /** 화면을 읽어 보낼 글(가림 처리 끝)을 만든다. 보낼 게 없으면 null. */
    private fun prepare(snap: Snapshot, pkg: String, excluded: Set<String>): String? {
        if (ScreenGuard.skip(snap.root, pkg, excluded)) return null
        val text = ScreenGuard.screenText(snap.root)
        if (throttle.seen("$pkg\u0000$text")) return null
        if (ScreenGuard.isAdult(text) || !AwarePatterns.hasSchedule(text)) return null
        if (!throttle.allow(pkg, System.currentTimeMillis())) return null
        return Redactor.redact(text)
    }

    private fun suggest(event: FollowUp.Event) {
        val day = LocalDate.parse(event.date).let { "${it.monthValue}월 ${it.dayOfMonth}일" }
        val title = "'${event.title}' $day${event.time?.let { " $it" }.orEmpty()} 캘린더에 넣을까요?"
        val key = "event/$title"
        if (VilleCards.ready()) VilleNotices.signal(svc, CardKind.ASK)
        VilleCards.post(Card(key, CardKind.ASK, "제안", title, null, listOf(
            CardButton("괜찮아요") { VilleCards.remove(key) },
            CardButton("캘린더 저장") { VilleCards.remove(key); CallActions.run(svc, event) },
        )))
    }

    // ---- 대화에서 약속 찾기 ----

    private class ChatAsk(val room: String, val seenKey: String, val transcript: String, val party: String)

    /** 물어볼 대화면 가려서 돌려준다. 방금 물어본 방이면 1분을 채운 뒤 다시 본다. */
    private fun prepareChat(snap: Snapshot, pkg: String, excluded: Set<String>): ChatAsk? {
        if (ScreenGuard.skip(snap.root, pkg, excluded, onDemand = true)) return null
        val chat = ChatScreen.read(snap.root, svc.screenSize().first) ?: return null
        if (ChatScreen.isSecret(chat) || !ChatScreen.worthAsking(chat)) return null
        // 지난 대화를 올려 보는 중이면 "내일"이 옛날 내일이다.
        if (snap.infos[chat.list]?.actionList?.contains(AccessibilityAction.ACTION_SCROLL_FORWARD) == true) return null
        val transcript = ChatScreen.transcript(chat)
        if (ScreenGuard.isAdult(transcript)) return null
        val room = "$pkg\u0000${chat.title}"
        val key = "$room\u0000$transcript"
        if (chatThrottle.known(key)) return null
        val now = System.currentTimeMillis()
        if (!chatThrottle.allow(room, now)) {
            handler.removeCallbacks(check)
            handler.postDelayed(check, chatThrottle.waitMs(room, now) + 100)
            return null
        }
        return ChatAsk(room, key, transcript, chat.party)
    }

    /** 글을 쓰는 동안에도 화면은 계속 바뀌므로, 물어보는 일은 화면 읽기와 따로 끝까지 한다. */
    private fun askChat(ask: ChatAsk) {
        val s = (svc.applicationContext as EveApp).settings
        chatJob?.cancel()
        chatJob = scope.launch {
            try {
                val at = LocalDateTime.now()
                val reply = withContext(Dispatchers.IO) {
                    lightClientFor(s.baseUrl, s.apiKey, s.model, s.fallbackModel)
                        .complete(AwareAi.chatMessages(ask.transcript, at), emptyList()).content
                }
                chatThrottle.seen(ask.seenKey) // 답을 받은 뒤에 기록해, 실패하면 다음에 다시 묻는다
                val event = AwareAi.parseChat(reply, at, ask.party) ?: return@launch
                if (!s.chatAwareEnabled || chatThrottle.seen("${ask.room}\u0000${event.date}\u0000${event.time}")) return@launch
                suggest(event)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ChatAware", "skip: ${e.javaClass.simpleName}")
            }
        }
    }

    companion object {
        const val DEBOUNCE_MS = 1_500L
        private const val PERK_SHOW_MS = 12_000L
        private const val PERK_AGAIN_MS = 10L * 60 * 1000
    }
}
