package eve.core.routine

private val noise = Regex("[\\s\\p{P}\\p{S}]+")

private fun clean(s: String) = s.replace(noise, "").lowercase()

/** 부르는 말이 들어 있는 루틴. 가장 긴 부르는 말이 걸린 루틴이 하나일 때만 반환(동률이면 AI가 판단). */
fun matchRoutine(utterance: String, routines: List<Routine>): Routine? {
    val u = clean(utterance)
    if (u.isEmpty()) return null
    val scored = routines.mapNotNull { r ->
        r.triggers.map(::clean).filter { it.isNotEmpty() && u.contains(it) }.maxOfOrNull { it.length }?.let { r to it }
    }
    val best = scored.maxOfOrNull { it.second } ?: return null
    return scored.filter { it.second == best }.singleOrNull()?.first
}

fun routineSummary(routines: List<Routine>): String =
    if (routines.isEmpty()) ""
    else "등록된 루틴(run_routine으로 실행): " + routines.joinToString("; ") { "${it.name}(부르는 말: ${it.triggers.joinToString(", ")})" }
