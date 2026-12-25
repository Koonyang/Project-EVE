package eve.core.eval

import eve.core.Agent
import eve.core.ChatApiException
import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.OpenAiChatClient
import eve.core.ThinkingEffort
import eve.core.ToolSpec
import java.io.File
import java.util.Locale
import kotlin.system.exitProcess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 문제 하나를 푼 결과. error는 AI를 못 불러 채점하지 못한 경우. */
class EvalResult(
    val case: EvalCase, val problems: List<String>, val reply: String, val firstMs: Long?, val totalMs: Long, val error: String? = null,
    val did: List<String> = emptyList(), val asks: Int = 0,
) {
    val passed: Boolean get() = error == null && problems.isEmpty()
}

/** 한 문제에 AI를 몇 번 불렀는지 센다(한도를 얼마나 쓰는지). */
private class CountingClient(private val inner: ChatClient) : ChatClient {
    var count = 0
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>) = inner.complete(messages, tools).also { count++ }
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit) =
        inner.complete(messages, tools, onText).also { count++ }
}

suspend fun runCase(case: EvalCase, ai: ChatClient): EvalResult {
    val client = CountingClient(ai)
    val phone = FakePhone()
    val history = mutableListOf<ChatMessage>()
    val start = System.nanoTime()
    fun ms() = (System.nanoTime() - start) / 1_000_000
    var first: Long? = null
    var reply = ""
    return try {
        for (turn in case.turns) {
            reply = Agent(
                client, phone, clock = { EVAL_NOW }, locale = Locale.KOREA,
                routines = "등록된 루틴(run_routine으로 실행): 원신 출석(부르는 말: 출석체크, 원신 출석)",
                screenAgent = true, screenAware = true,
                memoryBlock = "사용자에 대해 기억하는 것:\n- 엄마는 연락처에 '어머니'로 저장돼 있음\n- 커피를 좋아함",
                onDraft = { if (it != null && first == null) first = ms() },
            ).run(history, turn)
        }
        EvalResult(case, grade(case, phone.actions, reply), reply, first, ms(), did = phone.actions.map { it.toString() }, asks = client.count)
    } catch (e: ChatApiException) {
        EvalResult(case, emptyList(), reply, first, ms(), e.userMessage)
    }
}

/** 한도(429)나 과부하에 걸리면 기다렸다 다시 보낸다. 한도 때문에 점수가 깎이면 비교가 안 된다. */
class PatientClient(private val inner: ChatClient, private val tries: Int = 4, private val waitMs: (Int, Long?) -> Long = ::backoff) : ChatClient {
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>) = retry { inner.complete(messages, tools) }
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit) =
        retry { inner.complete(messages, tools, onText) }

    private suspend fun retry(ask: suspend () -> ChatMessage): ChatMessage {
        repeat(tries - 1) { n ->
            try {
                return ask()
            } catch (e: ChatApiException) {
                if (e.code !in setOf(429, 500, 502, 503, 504, 529)) throw e
                delay(waitMs(n, e.retryAfterSec))
            }
        }
        return ask()
    }
}

private fun backoff(n: Int, retryAfterSec: Long?): Long = ((retryAfterSec ?: (5L shl n)).coerceAtMost(60)) * 1000

fun report(model: String, results: List<EvalResult>): String = buildString {
    val graded = results.filter { it.error == null }
    fun List<Long>.median() = sorted().let { if (it.isEmpty()) "-" else "%.1f초".format(it[it.size / 2] / 1000.0) }
    appendLine("# $model: ${graded.count { it.passed }}/${graded.size}" + if (graded.isEmpty()) "" else " (${graded.count { it.passed } * 100 / graded.size}%)")
    appendLine("첫 글자 ${graded.mapNotNull { it.firstMs }.median()}, 끝까지 ${graded.map { it.totalMs }.median()} (가운데 값), AI 호출 ${graded.sumOf { it.asks }}번")
    if (graded.size < results.size) appendLine("AI 오류로 채점 못 함: ${results.size - graded.size}개")
    appendLine()
    graded.groupBy { it.case.group }.forEach { (g, r) -> appendLine("- $g ${r.count { it.passed }}/${r.size}, AI 호출 ${r.sumOf { it.asks }}번") }
    results.filter { !it.passed }.forEach { r ->
        appendLine("\n## ${r.case.id}\n말: ${r.case.turns.joinToString(" → ")}")
        r.error?.let { appendLine("- 오류: ${it.replace("\n", " ")}") }
        r.problems.forEach { appendLine("- $it") }
        if (r.error == null) appendLine("- 한 동작: ${r.did.joinToString().ifEmpty { "없음" }}")
        if (r.error == null) appendLine("- 답: ${r.reply.replace("\n", " ").take(200)}")
    }
}

/** 진짜 AI로 문제를 풀어 점수를 낸다. `./gradlew :core:eval` (환경 변수는 docs/eval.md). */
fun main() {
    fun env(k: String) = System.getenv(k)?.trim()?.takeIf { it.isNotEmpty() }
    val base = env("EVE_EVAL_URL")
    val key = env("EVE_EVAL_KEY")
    val models = env("EVE_EVAL_MODEL")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    if (base == null || key == null || models.isEmpty()) {
        System.err.println("EVE_EVAL_URL, EVE_EVAL_KEY, EVE_EVAL_MODEL이 필요해요. docs/eval.md 참고")
        exitProcess(2)
    }
    val only = env("EVE_EVAL_ONLY")
        ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
    val repeat = env("EVE_EVAL_REPEAT")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val picked = EVAL_CASES.filter { c -> only == null || only.any { it in c.id } }
    if (picked.isEmpty()) {
        System.err.println("EVE_EVAL_ONLY에 맞는 문제가 없어요. 한글이 깨졌다면 LC_ALL=C.UTF-8을 붙이고 ./gradlew --stop 뒤 다시 하세요")
        exitProcess(2)
    }
    val cases = List(repeat) { picked }.flatten()
    val parallel = env("EVE_EVAL_PARALLEL")?.toIntOrNull()?.coerceAtLeast(1) ?: 4
    val out = File("build/reports/eval").apply { mkdirs() }
    runBlocking {
        // 한도는 모델마다 따로라서 모델끼리는 동시에 돌린다.
        models.map { model -> launch {
            val gate = Semaphore(parallel)
            val client = PatientClient(OpenAiChatClient(base, key, model, effort = ThinkingEffort.of(env("EVE_EVAL_EFFORT")?.uppercase())))
            val text = report(model, cases.map { c -> async { gate.withPermit { runCase(c, client) } } }.awaitAll())
            println(text)
            File(out, model.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".md").writeText(text)
        } }.joinAll()
    }
    println("보고서: ${out.absolutePath}")
    exitProcess(0) // OkHttp 스레드가 끝날 때까지 기다리지 않는다
}
