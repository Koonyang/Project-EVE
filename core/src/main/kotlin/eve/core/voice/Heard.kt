package eve.core.voice

import eve.core.stripWakeName

/** 음성 인식 결과. [text]는 인식기가 1순위로 본 말, [others]는 나머지 후보. */
data class Heard(val text: String, val others: List<String> = emptyList()) {
    /** 모든 후보에서 앞에 붙은 호출 이름을 뗀다. 이름만 들었으면 [text]가 빈 글이 된다. */
    fun withoutName(name: String): Heard {
        val said = stripWakeName(text, name)
        return Heard(said, others.map { stripWakeName(it, name) }.filter { it.isNotEmpty() && it != said }.distinct())
    }

    /** AI에 이번 요청에만 덧붙이는 안내. [near]는 소리가 비슷한, 폰이 아는 이름([KnownNames.near]). */
    fun note(near: List<NearName> = emptyList()): String = buildString {
        append("방금 사용자 말은 음성 인식으로 받은 글이라 비슷한 소리로 잘못 적혔을 수 있어. ")
        if (others.isNotEmpty()) append("인식기의 다른 후보: ${others.joinToString(", ") { "\"$it\"" }}. ")
        append("대화 흐름과 연락처·앱·루틴 이름에 맞는 뜻으로 이해해. ")
        if (near.isNotEmpty()) append(
            "소리가 비슷한 이름: ${near.joinToString(", ") { "\"${it.said}\" → \"${it.known.name}\"(${it.known.kind})" }}. 문맥에 맞을 때만 그 이름으로 봐. ",
        )
        append("검색어에 든 사람·채널·노래·작품·상품·장소 이름이 낯설거나 어색하면 들린 대로 찾지 말고, 소리가 비슷한 실제 이름으로 고쳐서 찾아. ")
        append("실제 이름이 확실하지 않으면 web_search로 먼저 확인하고, 고쳐서 찾았으면 무엇으로 찾았는지 말해. ")
        append("뜻이 갈려서 할 일이 달라지면 실행하지 말고 짧게 되물어.")
    }
}

/** 인식기가 준 후보 목록(좋은 순서)에서 빈 것·겹치는 것을 뺀다. 남는 게 없으면 null. */
fun heardFrom(candidates: List<String>?): Heard? {
    val list = candidates.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    return list.firstOrNull()?.let { Heard(it, list.drop(1)) }
}
