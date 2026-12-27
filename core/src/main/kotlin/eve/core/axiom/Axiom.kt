package eve.core.axiom

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlin.coroutines.cancellation.CancellationException

/** 엑시옴(사용자가 운영하는 분석 서버)이 맡을 수 있는 기능. wire는 서버가 쓰는 이름. */
enum class AxiomFeature(val wire: String) {
    ROUTINE_SUGGEST("routine_suggest"),
    MEMORY_TIDY("memory_tidy"),
    DATA_QUERY("data_query"),
    BACKUP("backup"),
}

/** 기능별 엑시옴 의존 단계. 안정화되면 기능마다 PRIMARY로 올린다. */
@Serializable
enum class AxiomMode { OFF, ASSIST, PRIMARY }

@Serializable
data class AxiomHealth(val version: String, val features: Set<String> = emptySet())

@Serializable
data class AxiomJob(val kind: String, val schema: Int = 1, val payload: JsonElement)

/** status: pending | running | done | failed */
@Serializable
data class AxiomResult(val status: String, val result: JsonElement? = null)

@Serializable
data class AxiomQuery(val kind: String, val schema: Int = 1, val payload: JsonElement)

/** 서버는 살아 있지만 이 요청을 거절함(4xx). 다시 보내도 소용없으니 버린다. */
open class AxiomRejected(msg: String) : Exception(msg)

/** 보관함은 빌레 전용 키로만 열린다. */
class AxiomNeedsEveKey : AxiomRejected("엑시옴 키를 빌레 전용 키로 바꿔 주세요.")

class AxiomUnavailable(msg: String, cause: Throwable? = null) : Exception(msg, cause)

/** 보관함에 있는 백업 하나. createdAt은 서버가 준 UTC 시각(ISO). */
data class VaultItem(val id: String, val bytes: Long, val createdAt: String, val sha256: String? = null)

interface AxiomClient {
    suspend fun health(): AxiomHealth
    suspend fun submit(job: AxiomJob): String
    /** 아직 끝나지 않았으면 null. 끝났으면 status=done, 실패·형식 오류는 failed, 서버가 모르는 작업이면 gone. */
    suspend fun result(id: String): AxiomResult?
    suspend fun query(q: AxiomQuery): JsonElement
    /** 이미 암호화된 백업을 보관함에 올린다. */
    suspend fun vaultPut(sealed: ByteArray): VaultItem
    /** 최신순. */
    suspend fun vaultList(): List<VaultItem>
    /** 내용이 서버가 준 sha256과 다르면 AxiomUnavailable. */
    suspend fun vaultGet(id: String): ByteArray
    suspend fun deleteAll()
}

/** 엑시옴을 안 쓸 때(미설정·끔). 아무 기능도 지원하지 않는다. */
object NoopAxiomClient : AxiomClient {
    private fun off(): Nothing = throw AxiomUnavailable("엑시옴 꺼짐")
    override suspend fun health() = AxiomHealth("none", emptySet())
    override suspend fun submit(job: AxiomJob): String = off()
    override suspend fun result(id: String): AxiomResult? = off()
    override suspend fun query(q: AxiomQuery): JsonElement = off()
    override suspend fun vaultPut(sealed: ByteArray): VaultItem = off()
    override suspend fun vaultList(): List<VaultItem> = off()
    override suspend fun vaultGet(id: String): ByteArray = off()
    override suspend fun deleteAll() = off()
}

/**
 * 무료 서버는 한동안 안 쓰면 잠들고, 깨어나는 데 1분쯤 걸린다. 연결이 안 되면 쉬었다가 다시 물어본다.
 * 주소·요청이 틀린 경우(AxiomRejected)는 바로 던진다.
 */
suspend fun AxiomClient.healthAfterWaking(tries: Int = 3, waitMs: Long = 20_000): AxiomHealth {
    repeat(tries - 1) {
        try { return health() } catch (e: AxiomUnavailable) { delay(waitMs) }
    }
    return health()
}

/** 서버가 응답하지 않거나 기능을 모르면 OFF로 본다. */
fun effectiveMode(chosen: AxiomMode, health: AxiomHealth?, feature: AxiomFeature): AxiomMode =
    if (health == null || feature.wire !in health.features) AxiomMode.OFF else chosen

/**
 * 사용자가 기다리는 경로에서 엑시옴을 쓸 때. PRIMARY일 때만 원격을 시도하고,
 * 실패하거나 timeoutMs를 넘기면 곧바로 로컬 결과를 쓴다.
 */
suspend fun <T> withAxiom(mode: AxiomMode, timeoutMs: Long = 4000, remote: suspend () -> T, local: suspend () -> T): T {
    if (mode != AxiomMode.PRIMARY) return local()
    return try {
        withTimeout(timeoutMs) { remote() }
    } catch (e: TimeoutCancellationException) {
        local()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        local()
    }
}
