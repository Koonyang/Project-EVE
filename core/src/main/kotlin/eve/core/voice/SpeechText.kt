package eve.core.voice

/** 소리 내어 읽기 전에 마크다운·링크 같은 '읽으면 어색한 것'을 걷어낸다. */
fun cleanForSpeech(text: String): String = text
    .replace(Regex("```[\\s\\S]*?```"), " ")
    .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
    .replace(Regex("https?://\\S+"), " 링크 ")
    .replace(Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+]|\\d+[.)])\\s+"), "")
    .replace(Regex("[*_`~#|]+"), "")
    .replace(Regex("[ \\t]+"), " ")
    .replace(Regex("\\s*\\n\\s*"), "\n")
    .trim()

/** 문장 사이. "3.5도"의 점은 뒤에 공백이 없으니 문장 끝이 아니다. 일본어·중국어 마침표는 공백 없이 이어진다. */
private val SENTENCE_GAP = Regex("(?<=[.!?…])\\s+|(?<=[。！？])(?![。！？])\\s*|\\n+")

/** 긴 글을 문장 경계에서 maxLen 이하 조각으로 나눈다(첫 조각을 빨리 말하기 위해). */
fun splitForSpeech(text: String, maxLen: Int = 200): List<String> {
    val sentences = text.split(SENTENCE_GAP).map { it.trim() }.filter { it.isNotEmpty() }
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    for (s in sentences) {
        var piece = s
        while (piece.length > maxLen) { // 문장 하나가 너무 길면 공백에서 자름
            val cut = piece.lastIndexOf(' ', maxLen).takeIf { it > maxLen / 2 } ?: maxLen
            if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
            out += piece.substring(0, cut).trim()
            piece = piece.substring(cut).trim()
        }
        if (cur.isNotEmpty() && cur.length + 1 + piece.length > maxLen) { out += cur.toString(); cur.clear() }
        if (piece.isNotEmpty()) { if (cur.isNotEmpty()) cur.append(' '); cur.append(piece) }
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}
