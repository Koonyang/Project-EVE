package eve.core.axiom

import eve.core.EveJson
import eve.core.memory.MemoryTopic
import eve.core.routine.Routine
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 엑시옴이 낸 제안. 사용자가 승인해야 반영된다. */
@Serializable
sealed interface SuggestionBody {
    @Serializable @SerialName("routine")
    data class NewRoutine(val name: String, val triggers: List<String>, val packageName: String?) : SuggestionBody

    /** AI 화면 조작이 성공한 경로. 승인하면 단계까지 채운 루틴으로 바로 저장. */
    @Serializable @SerialName("learned_routine")
    data class LearnedRoutine(
        val name: String,
        val triggers: List<String>,
        val packageName: String,
        val steps: List<eve.core.routine.RoutineStep>,
        /** 기존 루틴을 고친 경로로 바꿀 때 그 루틴 id. */
        val replaceId: String? = null,
    ) : SuggestionBody {
        fun toRoutine(id: () -> String = { UUID.randomUUID().toString() }) =
            eve.core.routine.Routine(replaceId ?: id(), name, triggers, packageName, steps)
    }

    /** 자주 막히는 루틴. 승인하면 그 루틴 편집 화면을 열어 다시 녹화. */
    @Serializable @SerialName("fix_routine")
    data class FixRoutine(val routineId: String) : SuggestionBody

    @Serializable @SerialName("memory_merge")
    data class MemoryMerge(val removeIds: List<String>, val text: String, val topic: MemoryTopic) : SuggestionBody
}

@Serializable
data class Suggestion(val id: String, val title: String, val reason: String, val body: SuggestionBody, val createdAt: Long) {
    val key: String
        get() = (if (body is SuggestionBody.MemoryMerge) "memory:" else "routine:") + title.filterNot { it.isWhitespace() }.lowercase()
}

@Serializable
data class SuggestionBook(val active: List<Suggestion> = emptyList(), val dismissed: Map<String, Long> = emptyMap())

object Suggestions {
    const val SNOOZE_MS = 30L * 24 * 3600 * 1000

    fun offer(book: SuggestionBook, s: Suggestion, now: Long): SuggestionBook {
        if (book.active.any { it.key == s.key }) return book
        val until = book.dismissed[s.key]
        if (until != null && now < until) return book
        return book.copy(active = book.active + s, dismissed = book.dismissed - s.key)
    }

    fun dismiss(book: SuggestionBook, id: String, now: Long): SuggestionBook {
        val s = book.active.firstOrNull { it.id == id } ?: return book
        return book.copy(active = book.active - s, dismissed = book.dismissed + (s.key to now + SNOOZE_MS))
    }

    fun accept(book: SuggestionBook, id: String): Pair<SuggestionBook, Suggestion?> {
        val s = book.active.firstOrNull { it.id == id } ?: return book to null
        return book.copy(active = book.active - s) to s
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
    private fun JsonObject.strList(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
    private fun items(result: JsonElement?, field: String): List<JsonObject> =
        ((result as? JsonObject)?.get(field) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    fun parseRoutineResult(result: JsonElement?, now: Long): List<Suggestion> = items(result, "suggestions").mapNotNull { o ->
        val name = o.str("name") ?: return@mapNotNull null
        Suggestion(UUID.randomUUID().toString(), "'$name' 루틴 만들까요?", o.str("reason").orEmpty(),
            SuggestionBody.NewRoutine(name, o.strList("triggers"), o.str("packageName")), now)
    }

    fun parseMemoryTidyResult(result: JsonElement?, now: Long): List<Suggestion> = items(result, "merges").mapNotNull { o ->
        val text = o.str("text") ?: return@mapNotNull null
        val topic = o.str("topic")?.let { t -> MemoryTopic.entries.firstOrNull { it.name.equals(t, ignoreCase = true) } } ?: return@mapNotNull null
        Suggestion(UUID.randomUUID().toString(), "기억 정리: $text", o.str("reason").orEmpty(),
            SuggestionBody.MemoryMerge(o.strList("removeIds"), text, topic), now)
    }

    /** 이미 있는 루틴과 같은 앱·이름이면 새로 만들자고 하지 않는다. appLabel은 패키지 → 앱 이름. */
    fun withoutExisting(found: List<Suggestion>, routines: List<Routine>, appLabel: (String) -> String?): List<Suggestion> {
        fun norm(s: String) = s.filterNot { it.isWhitespace() }.lowercase()
        val names = routines.flatMap { r -> r.triggers + r.name + listOfNotNull(appLabel(r.packageName)) }.map(::norm).toSet()
        val packages = routines.map { it.packageName }.filter { it.isNotEmpty() }.toSet()
        return found.filterNot { s ->
            val b = s.body as? SuggestionBody.NewRoutine ?: return@filterNot false
            norm(b.name) in names || b.packageName in packages
        }
    }

    fun encode(book: SuggestionBook): String = EveJson.encodeToString(SuggestionBook.serializer(), book)

    fun decode(json: String): SuggestionBook = runCatching { EveJson.decodeFromString(SuggestionBook.serializer(), json) }.getOrDefault(SuggestionBook())
}
