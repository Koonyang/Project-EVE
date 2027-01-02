package eve.core

/**
 * AI가 도구를 부르지 않고 "맞췄어요", "기억해 둘게요"라고 말만 하는 것을 잡는다.
 * 가벼운 모델이 가끔 그래서, 사용자는 된 줄 알지만 실제로는 아무 일도 안 일어난다.
 */
object ClaimCheck {
    /** 대화 기록에는 남기지 않고 한 번만 덧붙이는 말. */
    const val NUDGE = "[앱이 보낸 확인] 방금 답은 했다고 하지만 이번에 도구를 호출하지 않아서 실제로는 아무 일도 일어나지 않았어. " +
        "사용자가 시킨 일이거나 네가 해 두겠다고 한 일이면 지금 알맞은 도구를 호출해. 앞 대화에서 이미 끝낸 일을 말한 거면 도구를 다시 부르지 말고 '이미'를 넣어 답해. " +
        "할 수 없는 일이면 못 한다고 솔직하게 말해. 이 확인은 언급하지 마."

    /** 도구를 불렀지만 실패했는데 했다고 할 때. */
    const val NUDGE_FAILED = "[앱이 보낸 확인] 방금 부른 도구가 실패해서 실제로는 아무 일도 일어나지 않았는데 답은 했다거나 해 두겠다고 해. " +
        "도구 결과에 적힌 까닭을 보고 고쳐서 지금 다시 호출해. 고칠 수 없으면 못 했다고 까닭과 함께 솔직하게 말해. 이 확인은 언급하지 마."

    const val NOT_DONE = "미안해요, 실제로는 못 했어요. 다시 한 번 말해 주세요."

    /** 찾아보기만 하는 도구. 이것만 불렀으면 "보냈어요"라고 할 수 없다. */
    internal val LOOKUPS = setOf(
        "find_contact", "recall_memory", "calendar_list", "web_search", "read_page", "calculate", "look_at_screen", "travel_time", "nearby_place",
        "query_log", "find_perk", "compare_barcode", "ticket_list", "daily_brief", "suggest_meal", "genshin_status", "silver_energy",
        "ride_left", "last_watched", "compass",
    )

    private val FAILED = listOf("오류", CANCELLED, NEED_UNLOCK, "권한 없음", "처리할 수 있는 앱 없음")

    /** 폰에 실제로 무언가 한 도구였는지. */
    fun acted(tool: String, result: String): Boolean = tool !in LOOKUPS && FAILED.none { result.startsWith(it) }

    /** 폰 조작이나 저장을 했다고(하겠다고) 말하는 답인지. */
    fun claims(userText: String, reply: String): Boolean =
        !ABOUT_PAST.containsMatchIn(userText.trim()) &&
            if (reply.length <= MAX_LENGTH) DONE.containsMatchIn(reply) && !NOT_CLAIM.containsMatchIn(reply)
            else reply.split(SENTENCE).any { PROMISE.containsMatchIn(it) && !NOT_CLAIM.containsMatchIn(it) }

    /** 다시 물어도 도구 없이 했다고 우기는지. "이미 맞춰 뒀어요"는 앞에서 한 일이라 믿는다. */
    fun stillClaims(userText: String, reply: String): Boolean = claims(userText, reply) && !Regex("이미|아까|앞에서|방금 전").containsMatchIn(reply)

    /** 긴 답은 이야기나 설명이라 "보냈어요"가 나와도 폰 조작이 아니다. "맞춰 둘게요"는 길어도 빌레가 하겠다는 말이라 [PROMISE]로 본다. */
    private const val MAX_LENGTH = 150

    private const val KEPT = "\\s?(뒀|두었|놨|놓았|드렸)"
    private const val DID = "맞췄|켰|껐|틀었|추가했|저장했|등록했|예약했|보냈|지웠|삭제했|취소했|옮겼|바꿨|변경했|설정했|기억했|재생했|실행했|열었|줄였|키웠|높였|낮췄|시작했|멈췄|잊었|띄웠"
    private const val WILL = "기억(할|해\\s?(둘|놓을|드릴))\\s?(게|께)" +
        "|(넣어|담아|저장해|추가해|등록해|적어|기록해|맞춰|챙겨)\\s?(둘|놓을|드릴)\\s?(게|께)"
    private val PROMISE = Regex(WILL)
    private val SENTENCE = Regex("(?<=[.!?\\n])")
    private val DONE = Regex(
        "(($DID)" +
            "|(맞춰|켜|꺼|틀어|추가해|저장해|등록해|예약해|보내|지워|옮겨|바꿔|설정해|기억해|줄여|키워|높여|낮춰)$KEPT)(어|습니다|답니다)" +
            "|(적어|기록해)$KEPT(어|습니다)|(적었|기록했)(어|습니다)" +
            "|$WILL",
    )
    /** "보냈어야", "맞췄어?", "알려주면 넣어 둘게"처럼 했다는 뜻이 아닌 것. "잊지 않게 기억해 둘게"나 "마시면 배 아프다는 거 기억해 둘게"는 하겠다는 말이다. */
    private val NOT_CLAIM = Regex("((주|주시|되)면|(시|하)면(?![^.!?]*[는은]\\s?(거|걸|것|점)))[^.!?]*(둘|놓을|드릴)\\s?(게|께)|(했|냈|췄|켰|껐|꿨|웠|겼|뒀)어(야|도|서)|(어|어요|습니까)\\?|(못|안)\\s?(했|$DID)|지\\s?(못|않(?!게|도록))|(보다|더|제일|가장)[^.]*적었")
    /** 이미 한 일을 묻거나 사용자가 겪은 일을 말하는 것. */
    private val ABOUT_PAST = Regex("\\?$|(했|됐|왔|갔|냈|췄|켰|껐|웠|겼|꿨|었|았|였)(어|지|나|니|냐|는데|거든|더라|다)(요)?[.!~]*$|뭐|몇|언제|누구|왜")
}
