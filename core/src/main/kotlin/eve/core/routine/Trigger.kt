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

/** AI가 부른 이름의 루틴. 이름이 조금 달라도 맞는 것이 하나뿐이면 그것으로 본다. */
fun routineNamed(name: String, routines: List<Routine>): Routine? {
    val key = clean(name)
    if (key.isEmpty()) return null
    fun words(r: Routine) = (r.triggers + r.name).map(::clean).filter { it.isNotEmpty() }
    return routines.firstOrNull { clean(it.name) == key }
        ?: routines.filter { r -> words(r).any { it == key } }.ifEmpty { routines.filter { r -> words(r).any { key.length >= 2 && key in it || it.length >= 2 && it in key } } }.singleOrNull()
}

fun noRoutine(name: String, routines: List<Routine>): String =
    eve.core.Near.pick("오류: '$name' 루틴이 없음", routines.map { it.name })

fun routineSummary(routines: List<Routine>): String =
    if (routines.isEmpty()) ""
    else "등록된 루틴(run_routine으로 실행): " + routines.joinToString("; ") { "${it.name}(부르는 말: ${it.triggers.joinToString(", ")})" }
