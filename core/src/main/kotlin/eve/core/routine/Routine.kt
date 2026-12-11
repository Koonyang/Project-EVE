package eve.core.routine

import eve.core.EveJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** 버튼 찾기 우선순위. 앞일수록 정확. */
enum class MatchLevel { ID_TEXT, TEXT, DESC, ID }

@Serializable
data class RoutineStep(
    val text: String? = null,
    val contentDesc: String? = null,
    val viewId: String? = null,
    val className: String? = null,
    val level: MatchLevel,
    val occurrence: Int = 0,
)

fun RoutineStep.label(): String = text ?: contentDesc ?: viewId?.substringAfterLast('/') ?: "?"

@Serializable
data class Routine(
    val id: String,
    val name: String,
    val triggers: List<String>,
    val packageName: String,
    val steps: List<RoutineStep>,
)

private val listSerializer = ListSerializer(Routine.serializer())

fun encodeRoutines(list: List<Routine>): String = EveJson.encodeToString(listSerializer, list)

fun decodeRoutines(json: String): List<Routine> =
    if (json.isBlank()) emptyList() else runCatching { EveJson.decodeFromString(listSerializer, json) }.getOrDefault(emptyList())
