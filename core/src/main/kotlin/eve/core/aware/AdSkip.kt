package eve.core.aware

import eve.core.routine.normText

/** 유튜브 광고 [건너뛰기] 버튼 알아보기. AI 없이 기기 안에서만 쓴다. */
object AdSkip {
    const val PKG = "com.google.android.youtube"

    /** 버튼 이름. 유튜브 업데이트로 바뀔 수 있어 글자([QUERIES])로도 찾는다. */
    val IDS = listOf("skip_ad_button", "modern_skip_ad_button", "skip_ad_button_container", "skip_ad_button_text", "modern_skip_ad_text")
        .map { "$PKG:id/$it" }
    val QUERIES = listOf("건너뛰기", "skip")
    /** "건너뛰기"만 적힌 버튼은 화면에 이런 표시가 있을 때만 광고로 본다. */
    val AD_QUERIES = listOf("광고", "스폰서", "sponsored")

    enum class Verdict { PRESS, WAIT, NO }

    private val AD_LABEL = Regex("""(이 )?광고(를)? ?건너뛰기|skip (this )?ads?""")
    private val PLAIN_LABEL = Regex("건너뛰기|skip")
    private val AD_MARK = Regex("""(광고|스폰서|sponsored)([ ·:•].{0,20})?""")

    private fun clean(s: String?) = normText(s)?.lowercase()

    /** 버튼 이름으로 찾은 것. [labels]는 버튼과 그 안의 글자. 초를 세는 중이면 기다린다. */
    fun byId(labels: List<String?>): Verdict =
        if (labels.any { l -> l?.any(Char::isDigit) == true }) Verdict.WAIT else Verdict.PRESS

    /** 글자로 찾은 것. 영상 제목·설명 같은 긴 글은 누르지 않는다. */
    fun byLabel(label: String?, adOnScreen: () -> Boolean): Verdict {
        val s = clean(label) ?: return Verdict.NO
        return if (AD_LABEL.matches(s) || PLAIN_LABEL.matches(s) && adOnScreen()) Verdict.PRESS else Verdict.NO
    }

    fun isAdMark(label: String?): Boolean = clean(label)?.let(AD_MARK::matches) == true

    /** 버튼을 감싼 영역인지. 훨씬 크면 광고주 링크일 수 있다. 좌표는 left, top, right, bottom. */
    fun wraps(inner: IntArray, outer: IntArray): Boolean =
        outer[2] - outer[0] <= 3 * (inner[2] - inner[0]) && outer[3] - outer[1] <= 3 * (inner[3] - inner[1])
}

/** 같은 버튼을 몇 번째 누르는지 센다. 번갈아 클릭 → 실제 터치, [max]번이면 버튼이 사라질 때까지 그만둔다. */
class AdSkipTries(private val max: Int = 6) {
    enum class How { CLICK, TOUCH, STOP }
    private var count = 0

    fun next(): How = when {
        count >= max -> How.STOP
        count++ % 2 == 0 -> How.CLICK
        else -> How.TOUCH
    }

    fun gone() { count = 0 }
}
