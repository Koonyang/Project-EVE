package eve.core.aware

import eve.core.call.CallFollowUps

/** 알림 글에서 사람 이름(보낸 사람, 단톡방 참여자, 방 이름)을 자리표시로 바꾼다. */
object NoticeText {
    fun scrub(text: String, names: List<String>): String =
        names.map { it.trim() }.filter { it.length >= 2 }.distinct().sortedByDescending { it.length }
            .fold(text) { t, n -> t.replace(n, CallFollowUps.PARTY) }
}

/** 같은 알림 다시 올림, 같은 발신자 광고 반복을 한 번만 제안. 해시만 메모리에 둔다. */
class NoticeDedup {
    private val messages = ScreenThrottle(maxSeen = 200)
    private val spamSenders = ScreenThrottle(maxSeen = 200)

    fun seenMessage(pkg: String, title: String, body: String): Boolean = messages.seen("$pkg\u0000$title\u0000$body")

    fun seenSpamSender(pkg: String, title: String): Boolean = spamSenders.seen("$pkg\u0000$title")
}
