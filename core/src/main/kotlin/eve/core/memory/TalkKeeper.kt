package eve.core.memory

import eve.core.ChatClient
import eve.core.ChatMessage
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 요약 목록 보관소(앱에서는 암호화 파일). null을 쓰면 지운다. */
interface TalkStore {
    fun read(): String?
    fun write(json: String?)
}

/**
 * 지금 대화를 따라가다가 끝나면(새 대화 또는 [idleMs] 동안 조용함) 뒤에서 요약해 보관한다.
 * 대화 원문은 메모리에만 있다. 요약에 실패하면 조용히 넘어간다.
 */
class TalkKeeper(
    private val store: TalkStore,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val client: () -> ChatClient?,
    private val now: () -> Long = System::currentTimeMillis,
    private val idleMs: Long = 180_000,
) {
    private class Talk(val startedAt: Long) {
        val id = UUID.randomUUID().toString()
        /** 아직 요약하지 않은 최신 대화. */
        var pending: List<String>? = null
        var endedAt = startedAt
        var blocked = false
        /** 요약 요청 번호. 늦게 끝난 옛 요청이 새 요약을 덮지 않게 한다. */
        var asked = 0
        var saved = 0
    }

    @Volatile private var talk = Talk(now())
    /** 지울 때마다 올린다. 그 전에 시작한 요약은 늦게 와도 버린다(이미 끝난 대화도 포함). */
    private var wipes = 0
    private var timer: Job? = null
    private val _book = MutableStateFlow(Talks.prune(Talks.decode(store.read()), now()))
    val book: StateFlow<TalkBook> = _book.asStateFlow()

    /** 사용자가 말했다. 잠금 상태에서 본인으로 확인되지 않은 말이 섞이면 이 대화는 요약하지 않는다. */
    @Synchronized fun heard(trusted: Boolean) {
        if (!trusted) block()
    }

    /** AI가 답했다. 조용해지면 요약하도록 시계를 다시 맞춘다. */
    @Synchronized fun answered(history: List<ChatMessage>) {
        if (!enabled() || talk.blocked || !Talks.worthKeeping(history)) return
        talk.pending = Talks.transcript(history)
        talk.endedAt = now()
        timer?.cancel()
        val t = talk
        timer = scope.launch {
            delay(idleMs)
            summarize(t)
        }
    }

    /** 새 대화를 시작했다. */
    @Synchronized fun end() {
        timer?.cancel()
        summarize(talk)
        talk = Talk(now())
    }

    /** 잊으라고 한 내용이 든 요약을 지우고 지운 개수를 돌려준다. 지금 대화에도 그 내용이 있으니 더는 요약하지 않는다. */
    @Synchronized fun forget(texts: List<String>): Int {
        wipes++
        block()
        val before = _book.value.items.size
        save(texts.fold(Talks.removeIds(_book.value, setOf(talk.id))) { b, t -> Talks.forget(b, t) })
        return before - _book.value.items.size
    }

    @Synchronized fun removeIds(ids: Set<String>) {
        wipes++
        if (talk.id in ids) block()
        save(Talks.removeIds(_book.value, ids))
    }

    @Synchronized fun clear() {
        wipes++
        block()
        save(TalkBook())
    }

    fun promptBlock(): String = if (enabled()) Talks.promptBlock(_book.value, talk.id, now()) else ""

    fun recall(query: String): TalkRecall =
        if (enabled()) Talks.recall(_book.value, query, talk.id, now()) else TalkRecall(false, emptyList())

    private fun block() {
        talk.blocked = true
        talk.pending = null
        timer?.cancel()
    }

    @Synchronized private fun summarize(t: Talk) {
        val turns = t.pending?.takeIf { it.isNotEmpty() } ?: return
        t.pending = null
        if (t.blocked || !enabled()) return
        val ai = client() ?: return
        val previous = _book.value.items.firstOrNull { it.id == t.id }?.text
        val seq = ++t.asked
        val endedAt = t.endedAt
        val startedWipes = wipes
        scope.launch {
            val text = try {
                Talks.parse(ai.complete(Talks.request(turns, previous), emptyList()).content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (text != null) keep(t, seq, startedWipes, TalkSummary(t.id, t.startedAt, endedAt, text))
        }
    }

    @Synchronized private fun keep(t: Talk, seq: Int, startedWipes: Int, s: TalkSummary) {
        if (t.blocked || startedWipes != wipes || !enabled() || seq <= t.saved) return
        t.saved = seq
        save(Talks.upsert(_book.value, s, now()))
    }

    private fun save(b: TalkBook) {
        _book.value = b
        store.write(if (b.items.isEmpty()) null else Talks.encode(b))
    }
}
