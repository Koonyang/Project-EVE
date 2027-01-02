package eve.core.aware

/** 기기 안에서만 하는 1차 패턴 검사. 여기서 걸리지 않으면 AI를 부르지 않는다. */
object AwarePatterns {
    private const val OTP_WORD = """(인증\s*번호|인증\s*코드|승인\s*번호|확인\s*코드|코드|OTP|otp|[Vv]erification\s*code|[Cc]ode|본인\s*확인)"""
    /** 낱말 뒤 숫자, 또는 숫자 뒤 낱말(가까이). */
    private val OTP = Regex("""$OTP_WORD\D{0,12}\d{4,8}|(?<!\d)\d{4,8}(?!\d)\D{0,20}$OTP_WORD""")

    private val DATE = Regex(
        """\d{1,2}\s*월\s*\d{1,2}\s*일|(?<![\d.])\d{1,2}\s*[/.]\s*\d{1,2}(?![\d./])|오늘|내일|모레|글피|""" +
            """(이번|다음|담|다다음)\s*주|[월화수목금토일]요일|\(\s*[월화수목금토일]\s*\)""")
    private val TIME = Regex(
        """(?<!\d)([01]?\d|2[0-3])\s*:\s*[0-5]\d(?!\d)|\d{1,2}\s*시(?!간)|(오전|오후|아침|점심|저녁|밤|새벽)\s*\d{1,2}""")
    private val ADDRESS = Regex("""[가-힣]{1,6}(시|도|구|군)\s+[가-힣0-9]{1,10}(로|길|동|읍|면)\s*\d{1,4}""")
    private val PHONE = Regex("""(?<![\d-])(0\d{1,2}[\s-]?\d{3,4}[\s-]?\d{4}|1[5-8]\d{2}[\s-]?\d{4})(?![\d-])""")
    private val NUMBER_ONLY = Regex("""^[\s+#()\-\d]{3,}$""")

    fun isOtp(text: String): Boolean = OTP.containsMatchIn(text)

    /** 법에 따라 광고 문자 맨 앞에 붙는 표시. 통신사가 붙이는 [Web발신]은 건너뛴다. */
    private val AD = Regex("""^\s*(\[[^\]\n]{1,12}]\s*)?[(\[]\s*광고\s*[)\]]""")

    fun isMarkedAd(text: String): Boolean = AD.containsMatchIn(text)

    /** 날짜와 시간이 함께 있어야 일정으로 본다. */
    fun hasSchedule(text: String): Boolean = DATE.containsMatchIn(text) && TIME.containsMatchIn(text)

    fun hasActionableHint(text: String): Boolean =
        !isOtp(text) && (hasSchedule(text) || ADDRESS.containsMatchIn(text) || PHONE.containsMatchIn(text))

    /** 알림 제목이 이름이 아니라 번호인지(저장 안 된 발신자). */
    fun looksLikeNumber(s: String): Boolean = NUMBER_ONLY.matches(s.trim()) && s.count { it.isDigit() } >= 3
}
