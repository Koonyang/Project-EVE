package dev.eve.assistant.card

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import eve.core.card.CardDeck
import eve.core.card.CardKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 빌레 카드를 언제 띄울지 정한다. 접근성 서비스가 켜져 있을 때만 보인다.
 * 위에서부터: 실행 확인 → (화면 조작 중이면 아무것도 안 띄움) → 목소리 대화 → 더미(결과·알람·질문, 잠금이 풀려 있을 때만).
 */
object VilleCards {
    /** 실행 확인에 답이 없을 때 취소하기까지. */
    const val CONFIRM_MS = 60_000L
    const val NO_ANSWER = "답이 없어서 취소했어요"
    private const val CHECK_MS = 2_000L
    private const val CLEAR_MS = 120L

    /** 카드와 짝인 알림. 알림이 사라지면 카드도 치운다. */
    class Backing(val tag: String?, val id: Int)
    private class Item(val card: Card, val backing: Backing?, val at: Long)

    private val main = Handler(Looper.getMainLooper())
    private val deck = CardDeck<String, Item>()
    @Volatile private var svc: EveAccessibilityService? = null
    @Volatile private var holds = 0
    @Volatile private var confirm: Card? = null
    @Volatile private var live: Card? = null
    @SuppressLint("StaticFieldLeak") // 서비스가 끝나면 detach가 비운다
    private var window: CardWindow? = null
    private var shown: Card? = null
    private val check = Runnable { render() }
    private var expiring: Item? = null
    private val expire = Runnable { expiring?.let { deck.remove(it.card.key) }; expiring = null; render() }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = render()
    }

    // ---- 접근성 서비스 ----

    fun attach(service: EveAccessibilityService) {
        svc?.let(::detach)
        svc = service
        window = CardWindow(service)
        // 잠금 해제는 시스템 UI 앱이 보내므로 NOT_EXPORTED로 막으면 못 받는다. 셋 다 시스템만 보낼 수 있는 신호다.
        service.registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        })
    }

    fun detach(service: EveAccessibilityService) {
        if (svc !== service) return
        runCatching { service.unregisterReceiver(screen) }
        window?.hide()
        window = null
        shown = null
        svc = null
        deck.clear()
        confirm = null
        live = null
        holds = 0
        expiring = null
        main.removeCallbacks(check)
        main.removeCallbacks(expire)
    }

    // ---- 더미에 넣고 빼기. 어느 스레드에서 불러도 된다. ----

    /** 지금 넣으면 바로 보이는지. 알림이 소리와 팝업을 대신할지 정하는 데 쓴다. */
    fun ready(): Boolean = svc != null && holds == 0 && confirm == null && live == null && unlocked()

    private fun unlocked(): Boolean {
        val s = svc ?: return false
        return s.getSystemService(PowerManager::class.java).isInteractive && !s.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    }

    fun post(card: Card, backing: Backing? = null) = onMain {
        if (svc == null) return@onMain
        deck.put(card.key, card.kind, Item(card, backing, SystemClock.elapsedRealtime()))
        render()
    }

    fun remove(key: String) = onMain { deck.remove(key); render() }

    /** 끝난 일을 알린다. 카드를 못 띄우면 빌레 이름을 붙인 토스트로. */
    fun result(context: Context, text: String) = onMain {
        if (ready()) {
            val key = "result"
            post(Card(key, CardKind.RESULT, "결과", null, text, onTap = { remove(key) }))
        } else Toast.makeText(context, "${name(context)}: $text", Toast.LENGTH_LONG).show()
    }

    // ---- 목소리 대화와 실행 확인 ----

    /** 대화 중인 말. null이면 치운다. 잠금화면에서도 보인다(사용자가 부른 대화). */
    fun live(card: Card?) = onMain { live = card; render() }

    /** 화면 조작이나 대화 위에도 뜨는 실행 확인. null이면 치운다. */
    fun confirm(card: Card?) = onMain { confirm = card; render() }

    /** 예/아니요를 묻는다. 1분 안에 답이 없으면 취소하고 알린다. */
    suspend fun ask(title: String): Boolean {
        val answer = CompletableDeferred<Boolean>()
        try {
            confirm(confirmCard(title, null) { answer.complete(it) })
            return withTimeoutOrNull(CONFIRM_MS) { answer.await() } ?: false
        } finally {
            confirm(null)
        }
    }

    fun confirmCard(title: String, text: String?, buttons: Boolean = true, onAnswer: (Boolean) -> Unit) = Card(
        "confirm", CardKind.ASK, "확인할게요", title, text,
        if (buttons) listOf(CardButton("아니요") { onAnswer(false) }, CardButton("네") { onAnswer(true) }) else emptyList(),
    )

    /** 카드가 화면을 덮고 있는지(메인). */
    val covering: Boolean get() = shown != null

    /** 손짓을 보내거나 화면을 찍는 동안 카드를 치운다(실행 확인은 빼고). */
    suspend fun <T> held(block: suspend () -> T): T {
        withContext(Dispatchers.Main) {
            val covering = shown != null
            hold()
            if (covering) delay(CLEAR_MS)
        }
        try {
            return block()
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { release() }
        }
    }

    /** 메인 스레드에서, [release]와 짝을 맞춰 부른다. */
    fun hold() { holds++; render() }
    fun release() { holds = (holds - 1).coerceAtLeast(0); render() }

    // ---- 그리기 ----

    private fun render() {
        main.removeCallbacks(check)
        val s = svc ?: return
        val item = if (confirm == null && holds == 0 && live == null && unlocked()) fresh(s) else null
        val card = confirm ?: if (holds > 0) null else live ?: item?.card
        if (card == null) window?.hide()
        else if (card !== shown && window?.show(card, name(s)) == false) { shown = null; main.postDelayed(check, CHECK_MS); return } // 창을 못 띄웠으면 곧 다시
        shown = card
        if (item == null) return
        item.card.holdMs?.let { ms ->
            if (expiring !== item) { main.removeCallbacks(expire); expiring = item; main.postDelayed(expire, ms) }
        }
        if (item.backing != null) main.postDelayed(check, CHECK_MS)
    }

    /** 맨 위 카드. 짝인 알림이 지워졌거나 만료됐으면 버리고 다음 것을 본다. */
    private fun fresh(s: Context): Item? {
        while (true) {
            val top = deck.top() ?: return null
            val b = top.backing ?: return top
            // 알림은 조금 늦게 등록되므로 막 넣은 것은 두고 본다.
            if (SystemClock.elapsedRealtime() - top.at < CHECK_MS) return top
            val alive = runCatching { s.getSystemService(NotificationManager::class.java).activeNotifications.any { it.tag == b.tag && it.id == b.id } }.getOrDefault(true)
            if (alive) return top
            deck.remove(top.card.key)
        }
    }

    private fun name(context: Context) = (context.applicationContext as EveApp).settings.assistantName

    private fun onMain(run: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run) }
}
