package eve.core.voice

/** 고장 난 인식기를 뒤로 미뤄 두는 시간. */
const val RECOGNIZER_RETRY_MS = 5 * 60_000L

private val KNOWN = listOf(
    "com.google.android.googlequicksearchbox",
    "com.google.android.as",
    "com.google.android.tts",
    "com.samsung.android.bixby.agent",
)

/**
 * 써 볼 인식기 순서(패키지 이름). 사용자가 고른 것([chosen], 빈 문자열이면 자동)이 먼저,
 * 최근에 오류가 난 것([failedAt])은 맨 뒤.
 */
fun recognizerOrder(installed: List<String>, chosen: String, failedAt: Map<String, Long>, now: Long): List<String> =
    installed.distinct().sortedWith(
        compareBy(
            { pkg -> failedAt[pkg]?.let { now - it < RECOGNIZER_RETRY_MS } ?: false },
            { it != chosen },
            { KNOWN.indexOf(it).let { i -> if (i < 0) KNOWN.size else i } },
        )
    )

/** 말을 못 알아들은 게 아니라 인식기 자체가 안 되는 오류인지(SpeechRecognizer.ERROR_* 값). 마이크 오류(3)는 바꿔도 같다. */
fun isRecognizerFault(error: Int): Boolean = error !in setOf(3, 6, 7)

/** 인식기별 마지막 오류 시각. 언어마다 따로 적는다(일본어를 못 듣는 인식기가 한국어에서까지 밀리지 않게). */
class RecognizerFailures {
    private val at = mutableMapOf<String, MutableMap<String, Long>>()
    fun mark(pkg: String, language: String, now: Long) { at.getOrPut(language) { mutableMapOf() }[pkg] = now }
    fun of(language: String): Map<String, Long> = at[language].orEmpty()
}
