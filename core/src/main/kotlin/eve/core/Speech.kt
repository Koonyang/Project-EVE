package eve.core

val DEFAULT_STYLE_ENDINGS: List<String> = listOf("렴", "거라", "하라")

private val TRAILING = Regex("[\\s.,!?~…·]+$")

/** 말투 암호: 문장 끝(공백·문장부호 제외)이 등록한 어미로 끝나는지. */
fun matchesStyle(text: String, endings: List<String> = DEFAULT_STYLE_ENDINGS): Boolean {
    val t = text.replace(TRAILING, "")
    if (t.isEmpty()) return false
    return endings.map { it.trim() }.filter { it.isNotEmpty() }.any { t.endsWith(it) }
}

private val NEGATIVE = listOf(
    "아니", "아냐", "취소", "됐어", "그만", "싫어",
    "지 마", "지마", "지 말", "지말", "말아", "말자", "안 돼", "안돼", "안 되", "안되",
)
private val POSITIVE_EXACT = setOf("응", "어", "네", "예", "그래", "좋아", "ㅇㅇ", "해", "웅", "그래요", "네네")
private val POSITIVE_PREFIX = listOf("보내", "걸어", "실행", "그리하", "그렇게", "맞아")

/** 말로 확인 응답. 부정이 하나라도 있으면 false, 긍정이 있으면 true, 애매하면 null. */
fun parseYesNo(text: String): Boolean? {
    val t = text.trim()
    if (NEGATIVE.any { t.contains(it) }) return false
    if (t.split(Regex("\\s+")).any { it == "안" || it == "못" }) return false
    val tokens = t.split(Regex("\\s+")).map { it.replace(Regex("[^가-힣ㄱ-ㅎa-zA-Z]"), "") }.filter { it.isNotEmpty() }
    if (tokens.any { it in POSITIVE_EXACT || POSITIVE_PREFIX.any { p -> it.startsWith(p) } }) return true
    return null
}
