package dev.eve.assistant.axiom

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import eve.core.EveJson
import eve.core.axiom.AxiomClient
import eve.core.axiom.AxiomSyncState
import eve.core.axiom.CircuitBreaker
import eve.core.axiom.HttpAxiomClient
import eve.core.axiom.NoopAxiomClient
import eve.core.axiom.Outbox
import eve.core.axiom.OutboxItem
import eve.core.axiom.Suggestion
import eve.core.axiom.SuggestionBook
import eve.core.axiom.Suggestions
import eve.core.axiom.UsageEvent
import eve.core.axiom.pruneUsage
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer

/** 엑시옴 연동 상태를 앱 내부 파일에 둔다. 어느 파일이 깨져도 빈 값으로 시작한다. */
class AxiomRepository(context: Context, private val settings: SecureSettings) {
    private val dir = context.applicationContext.filesDir

    private val usageSer = ListSerializer(UsageEvent.serializer())

    private fun file(name: String) = File(dir, name)
    private fun read(name: String): String? = file(name).takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }
    /** 실패해도(디스크 가득 등) 앱을 죽이지 않는다. */
    private fun write(name: String, text: String) {
        runCatching {
            val tmp = file("$name.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file(name))) { file(name).delete(); tmp.renameTo(file(name)) }
        }
    }

    // --- 클라이언트: 설정이 바뀌면 새로 만든다. 브레이커 상태는 같은 설정 동안 유지.
    private var clientKey: Pair<String, String>? = null
    private var cached: AxiomClient = NoopAxiomClient

    @get:Synchronized
    val client: AxiomClient
        get() {
            if (!settings.axiomConfigured) return NoopAxiomClient
            val key = settings.axiomUrl to settings.axiomKey
            if (key != clientKey) {
                clientKey = key
                cached = CircuitBreaker(HttpAxiomClient(key.first, key.second), System::currentTimeMillis)
            }
            return cached
        }

    // --- 사용 로그
    @Synchronized fun appendUsage(e: UsageEvent) {
        val list = pruneUsage(usage() + e, System.currentTimeMillis())
        write("axiom_usage.json", EveJson.encodeToString(usageSer, list))
    }

    @Synchronized fun usage(): List<UsageEvent> =
        read("axiom_usage.json")?.let { runCatching { EveJson.decodeFromString(usageSer, it) }.getOrNull() }.orEmpty()

    @Synchronized fun clearUsage() { runCatching { file("axiom_usage.json").delete() } }

    // --- 실패 기록(폰에만 저장, 엑시옴 없어도 제안은 폰에서 만든다)
    @Synchronized fun failures(): List<eve.core.axiom.FailureEvent> =
        read("failures.json")?.let(eve.core.axiom.Failures::decode).orEmpty()

    @Synchronized fun recordFailure(e: eve.core.axiom.FailureEvent, routines: List<eve.core.routine.Routine>) {
        val now = System.currentTimeMillis()
        val list = eve.core.axiom.Failures.add(failures(), e, now)
        write("failures.json", eve.core.axiom.Failures.encode(list))
        eve.core.axiom.Failures.suggest(list, routines, now).forEach(::offer)
    }

    /** 제안을 받아들여 고쳤으면 그 기록을 지워 같은 제안이 바로 다시 뜨지 않게 한다. */
    @Synchronized fun clearRoutineFailures(name: String) =
        write("failures.json", eve.core.axiom.Failures.encode(eve.core.axiom.Failures.clearRoutine(failures(), name)))

    @Synchronized fun clearAppFailures(pkg: String) =
        write("failures.json", eve.core.axiom.Failures.encode(eve.core.axiom.Failures.clearApp(failures(), pkg)))

    /** '연결 테스트'용: 연속 실패로 걸린 차단을 풀고 바로 다시 시도한다. */
    fun resetBreaker() = (client as? CircuitBreaker)?.reset()

    // --- outbox
    @Synchronized fun outbox(): List<OutboxItem> = read("axiom_outbox.json")?.let(Outbox::decode).orEmpty()
    @Synchronized fun enqueue(item: OutboxItem) = write("axiom_outbox.json", Outbox.encode(Outbox.enqueue(outbox(), item)))
    /** 보내기 전 대기열에서 이 종류의 작업을 뺀다(예: 사용 기록 끄면 routine_suggest). */
    @Synchronized fun dropQueued(kind: String) = write("axiom_outbox.json", Outbox.encode(outbox().filterNot { it.kind == kind }))
    @Synchronized fun removeFromOutbox(id: String) = write("axiom_outbox.json", Outbox.encode(outbox().filterNot { it.id == id }))

    // --- 동기화 상태
    @Synchronized fun state(): AxiomSyncState =
        read("axiom_state.json")?.let(AxiomSyncState::decode) ?: AxiomSyncState()

    @Synchronized fun updateState(f: (AxiomSyncState) -> AxiomSyncState) {
        val s = f(state())
        write("axiom_state.json", s.encode())
        _status.value = s
    }

    private val _status = MutableStateFlow(state())
    val status: StateFlow<AxiomSyncState> = _status.asStateFlow()

    // --- 제안
    private val _suggestions = MutableStateFlow(read("axiom_suggestions.json")?.let(Suggestions::decode) ?: SuggestionBook())
    val suggestions: StateFlow<SuggestionBook> = _suggestions.asStateFlow()

    @Synchronized private fun saveSuggestions(b: SuggestionBook) {
        write("axiom_suggestions.json", Suggestions.encode(b))
        _suggestions.value = b
    }

    @Synchronized fun offer(s: Suggestion) = saveSuggestions(Suggestions.offer(_suggestions.value, s, System.currentTimeMillis()))
    @Synchronized fun dismiss(id: String) = saveSuggestions(Suggestions.dismiss(_suggestions.value, id, System.currentTimeMillis()))
    @Synchronized fun accept(id: String): Suggestion? {
        val (b, s) = Suggestions.accept(_suggestions.value, id)
        saveSuggestions(b)
        return s
    }
}
