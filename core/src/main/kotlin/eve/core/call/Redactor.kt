package eve.core.call

/**
 * 통화 받아쓰기에서 민감정보를 가린다. 기기 밖(AI)으로 나가기 전에 반드시 거친다.
 * 날짜·시각·금액은 남겨야 할 일을 뽑을 수 있으므로 일부러 건드리지 않는다.
 */
object Redactor {
    private val RRN = Regex("""(?<!\d)\d{6}\s*-\s*[1-4]\d{6}(?!\d)""")
    private val CARD = Regex("""(?<![\d-])\d{4}(?:[\s-]?\d{4}){3}(?![\d-])""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val PHONE = Regex("""(?<![\d-])(?:(?:\+?82[\s-]?)?0?1[016789][\s-]?\d{3,4}[\s-]?\d{4}|0\d{1,2}[\s-]?\d{3,4}[\s-]?\d{4})(?![\d-])""")
    private val SECRET = Regex("""(비밀\s*번호|비번|암호|인증\s*번호|인증\s*코드|OTP|otp|PIN|pin|핀\s*번호|보안\s*코드|CVC|cvc)(\s*(?:은|는|이|가|:)?\s*)([0-9A-Za-z공영일이삼사오육륙칠팔구\s-]{2,20})""")
    private val DATE = Regex("""\d{4}[-./]\d{1,2}[-./]\d{1,2}""")
    /** 남은 긴 숫자열(계좌 등): 숫자 7개 이상이 공백·하이픈으로만 이어진 것. */
    private val LONG_DIGITS = Regex("""\d(?:[\s-]?\d){6,}""")
    /** 말로 부른 번호("공일공 일이삼사 …"). */
    private val SPOKEN_DIGITS = Regex("""[공영일이삼사오육륙칠팔구](?:\s?[공영일이삼사오육륙칠팔구]){6,}""")

    fun redact(text: String): String {
        var t = text
        t = SECRET.replace(t) { m -> m.groupValues[1] + m.groupValues[2] + "[가림] " }
        t = RRN.replace(t, "[주민번호]")
        t = CARD.replace(t, "[카드번호]")
        t = EMAIL.replace(t, "[이메일]")
        t = PHONE.replace(t, "[전화번호]")
        // 날짜는 잠시 빼 두었다가 돌려놓는다.
        val dates = mutableListOf<String>()
        t = DATE.replace(t) { m -> dates += m.value; "\u0000${dates.size - 1}\u0000" }
        t = LONG_DIGITS.replace(t, "[번호]")
        t = SPOKEN_DIGITS.replace(t, "[번호]")
        t = Regex("\u0000(\\d+)\u0000").replace(t) { m -> dates[m.groupValues[1].toInt()] }
        return t
    }
}
