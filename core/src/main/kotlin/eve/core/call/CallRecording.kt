package eve.core.call

/** 통화 상대. 모르는 번호·알 수 없음이면 처리하지 않는다. */
sealed interface Counterpart {
    data class Name(val name: String) : Counterpart
    data class Number(val digits: String) : Counterpart
    data object Unknown : Counterpart
}

/** 폰 기본 통화녹음 파일 알아보기(삼성 등). 파일명: "통화 녹음 홍길동_241215_143022.m4a" 류. */
object CallRecording {
    private val EXT = setOf("m4a", "amr", "3gp", "aac", "mp3", "wav", "ogg", "opus")
    private val DIR_HINTS = listOf("recordings/call", "call recordings", "callrecordings", "call/", "통화 녹음", "통화녹음", "record/call", "phonerecord")
    private val PREFIX = Regex("""^(?:통화\s*녹음|call\s*recording|callrecord)[\s_-]*""", RegexOption.IGNORE_CASE)
    private val STAMP = Regex("""[\s_-]*\(?\d{6,8}[\s_-]?\d{4,6}\)?$""")

    fun isCallRecording(relativePath: String?, displayName: String): Boolean {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        if (ext !in EXT) return false
        val path = relativePath.orEmpty().lowercase()
        return DIR_HINTS.any { it in path } || PREFIX.containsMatchIn(displayName)
    }

    fun counterpart(displayName: String): Counterpart {
        var s = displayName.substringBeforeLast('.').trim()
        s = PREFIX.replace(s, "")
        s = STAMP.replace(s, "").trim(' ', '_', '-')
        if (s.isEmpty()) return Counterpart.Unknown
        val digits = s.filter { it.isDigit() }
        val onlyNumber = s.all { it.isDigit() || it in "+-() " }
        return when {
            onlyNumber && digits.length >= 3 -> Counterpart.Number(digits)
            onlyNumber -> Counterpart.Unknown
            s.length > 40 -> Counterpart.Unknown
            else -> Counterpart.Name(s)
        }
    }
}
