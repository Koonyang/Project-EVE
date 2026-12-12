package eve.core.routine

import eve.core.EveJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** 버튼 찾기 우선순위. 앞일수록 정확. POINT는 화면 정보가 없어 좌표로만 누르는 단계. */
enum class MatchLevel { ID_TEXT, TEXT, DESC, ID, POINT }

@Serializable
data class RoutineStep(
    val text: String? = null,
    val contentDesc: String? = null,
    val viewId: String? = null,
    val className: String? = null,
    val level: MatchLevel,
    val occurrence: Int = 0,
    /** 녹화 때 누른 위치(화면 0~1000 비율). POINT 단계는 이걸로 누른다. */
    val x: Int? = null,
    val y: Int? = null,
    /** 누른 화면의 앱. 루틴 앱과 다를 때(외부 플레이어 등)만 의미 있음. */
    val pkg: String? = null,
)

fun RoutineStep.label(): String =
    text ?: contentDesc ?: viewId?.substringAfterLast('/') ?: if (x != null && y != null) "화면 위치 ($x, $y)" else "?"

/** 재생이 막혔을 때 AI에게 넘길 목표. from은 0부터 센 막힌 단계. */
fun fallbackGoal(r: Routine, from: Int): String {
    val rest = r.steps.drop(from).mapIndexed { i, s ->
        val what = if (s.level == MatchLevel.POINT) s.label() + "(가로·세로 0~1000 비율, 화면 정보 없는 버튼)" else "'${s.label()}'"
        "${i + 1}) $what"
    }
    return "'${r.name}' 루틴을 이어서 끝내 줘. 앱은 이미 열려 있고 중간까지 진행됐어. 남은 순서대로 눌러: ${rest.joinToString(", ")}. " +
        "보이는 화면이 이미 뒤 단계면 거기서부터 해."
}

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
