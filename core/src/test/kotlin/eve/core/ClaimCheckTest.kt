package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ClaimCheckTest {
    @Test fun catchesEmptyClaims() {
        for ((q, a) in listOf(
            "나 고수 못 먹어 기억해둬" to "고수 못 먹는다고 기억해 둘게. 앞으로 메뉴 추천할 때 뺄게.",
            "소리 30퍼센트로" to "소리 크기를 30퍼센트로 맞췄어.",
            "일정 추가해" to "내일 저녁 6시에 강남역 동창회 일정 추가해 뒀어요.",
            "7시 알람" to "7시 알람 맞췄습니다.",
            "엄마한테 문자 보내줘" to "어머니께 문자 보냈어요!",
            "올리브영 5천 원 쿠폰 받았어 1월 5일까지야" to "올리브영 쿠폰, 1월 5일까지 쓸 수 있는 거 혜택 지갑에 넣어 둘게.",
            "땅콩 먹으면 목이 부어" to "땅콩 먹으면 목이 붓는다는 거 잊지 않게 잘 기억해 둘게.",
            "나 우유 마시면 배 아파" to "우유 드시면 배 아프시다는 거 잘 기억해 둘게.",
            "여섯 시에 못 일어날까 봐 걱정이야 도와줘" to "내일 아침 6시로 알람 맞춰둘게. " + "일찍 자는 게 제일 좋더라. 걱정하지 않아도 돼. ".repeat(6),
        )) assertTrue(ClaimCheck.claims(q, a), a)
    }

    @Test fun leavesOrdinaryTalkAlone() {
        for ((q, a) in listOf(
            "나 어제 문자 잘못 보냈어" to "아이고, 누구한테 잘못 보냈어요?",
            "아까 알람 맞췄어?" to "네, 7시로 맞췄어요.",
            "알람 맞춰줘" to "몇 시로 맞춰 드릴까요?",
            "문자 보내줘" to "연락처를 못 찾아서 못 했어요.",
            "문자 보내줘" to "취소하셔서 안 보냈어요.",
            "알람 맞춰줘" to "권한이 없어서 못 맞췄어요.",
            "나 우주패스 멤버십 있어" to "주요 혜택을 알려주면 혜택 지갑에 바로 담아둘게.",
            "나 우주패스 멤버십 있어" to "어떤 걸 쓰는지 알려주시면 정확히 넣어 둘게요!",
            "나 우주패스 멤버십 있어" to "말씀하시면 바로 담아 둘게요.",
            "안녕" to "안녕하세요! 오늘 하루 어땠어요?",
            "세종대왕 얘기해줘" to "세종대왕은 한글을 만들었어요. 집현전을 열었어요. " + "백성을 아꼈고 학문을 좋아했어요. ".repeat(8),
            "일찍 일어나는 법 알려줘" to "햇빛을 쬐면 좋아요. ".repeat(12) + "시간을 알려주시면 알람 맞춰 둘게요.",
        )) assertFalse(ClaimCheck.claims(q, a), a)
        assertFalse(ClaimCheck.stillClaims("7시 알람", "이미 7시로 맞춰 뒀어요."))
    }

    @Test fun lookupsAndFailuresAreNotActing() {
        assertTrue(ClaimCheck.acted("set_alarm", "알람을 07:00에 맞춤"))
        assertFalse(ClaimCheck.acted("find_contact", "어머니: 01011112222"))
        assertFalse(ClaimCheck.acted("send_sms", CANCELLED))
        assertFalse(ClaimCheck.acted("remember", NEED_UNLOCK))
        val names = ToolCatalog.specs.map { it.function.name }
        assertTrue(names.containsAll(ClaimCheck.LOOKUPS), "없는 도구 이름: ${ClaimCheck.LOOKUPS - names.toSet()}")
    }

    // ---- Agent와 함께 ----

    private class Script(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        val sent = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage { sent += messages; return queue.removeFirst() }
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit) =
            complete(messages, tools).also { r -> r.content?.let(onText) }
    }

    private fun say(t: String) = ChatMessage("assistant", t)
    private fun call(name: String, args: String) = ChatMessage("assistant", toolCalls = listOf(ToolCall("c", function = FunctionCall(name, args))))

    @Test fun emptyClaimIsSentBackAndDone() = runTest {
        val c = Script(say("고수 못 먹는 거 기억해 둘게요."), call("remember", """{"fact":"고수를 못 먹음"}"""), say("기억했어요."))
        val done = mutableListOf<Action>()
        val drafts = mutableListOf<String?>()
        val history = mutableListOf<ChatMessage>()
        assertEquals("기억했어요.", Agent(c, { done += it; "기억함" }, onDraft = { drafts += it }).run(history, "나 고수 못 먹어 기억해둬"))
        assertEquals(1, done.size)
        assertEquals(ClaimCheck.NUDGE, c.sent[1].last().content)
        assertFalse(drafts.contains("고수 못 먹는 거 기억해 둘게요."), "거짓말은 읽어 주지 않는다")
        assertTrue(history.none { it.content == ClaimCheck.NUDGE || it.content == "고수 못 먹는 거 기억해 둘게요." })
        assertTrue(c.sent[2].none { it.content == ClaimCheck.NUDGE })
    }

    /** 도구가 거절했는데 해 두겠다고 하면, 까닭을 보고 고쳐 다시 하게 한다. */
    @Test fun claimAfterFailedToolIsSentBack() = runTest {
        val save = call("set_alarm", """{"hour":7,"minute":0,"label":"회의"}""")
        val c = Script(save, say("7시 알람 맞춰 둘게."), save, say("7시 알람 맞췄어요."))
        var n = 0
        assertEquals("7시 알람 맞췄어요.", Agent(c, { if (n++ == 0) error("앱이 바쁨") else "설정함" }).run(mutableListOf(), "7시 회의 알람하고 알려줘"))
        assertEquals(2, n)
        assertEquals(ClaimCheck.NUDGE_FAILED, c.sent[2].last().content)
    }

    @Test fun stubbornClaimBecomesHonest() = runTest {
        val c = Script(say("7시 알람 맞췄어요."), say("네, 7시 알람 맞췄어요."))
        val history = mutableListOf<ChatMessage>()
        assertEquals(ClaimCheck.NOT_DONE, Agent(c, { "x" }).run(history, "7시 알람"))
        assertEquals(ClaimCheck.NOT_DONE, history.last().content)
        assertEquals(2, c.sent.size)
    }

    @Test fun earlierWorkIsBelieved() = runTest {
        val c = Script(say("7시로 맞췄어요."), say("이미 7시로 맞춰 뒀어요."))
        assertEquals("이미 7시로 맞춰 뒀어요.", Agent(c, { "x" }).run(mutableListOf(), "7시 알람 맞춰줘"))
    }

    @Test fun simpleCommandCallsTheAiOnce() = runTest {
        val c = Script(call("set_timer", """{"seconds":180}"""))
        val history = mutableListOf<ChatMessage>()
        val out = Agent(c, { QuickReply.Result.timer(it as Action.SetTimer) }).run(history, "라면 3분 타이머")
        assertEquals("3분 타이머 시작했어요.", out)
        assertEquals(1, c.sent.size)
        assertEquals(listOf("system", "user", "assistant", "tool", "assistant"), history.map { it.role })
    }

    @Test fun compoundCommandContinues() = runTest {
        val c = Script(call("set_timer", """{"seconds":600}"""), call("device_control", """{"action":"flashlight_on"}"""), say("둘 다 했어요."))
        val out = Agent(c, { if (it is Action.SetTimer) QuickReply.Result.timer(it) else "손전등 켬" }).run(mutableListOf(), "타이머 10분 맞추고 손전등 켜줘")
        assertEquals("둘 다 했어요.", out)
    }

    @Test fun lookingUpALogToDeleteItContinues() = runTest {
        val found = "어제 지출은 1건, 12,000원이에요."
        val c = Script(call("query_log", """{"kind":"spend","period":"yesterday"}"""), say("어제 택시비 지울까요?"))
        assertEquals("어제 택시비 지울까요?", Agent(c, { found }).run(mutableListOf(), "어제 택시비 적힌 거 회사 돈이니까 빼줘"))
        val only = Script(call("query_log", """{"kind":"spend","period":"yesterday"}"""))
        assertEquals(found, Agent(only, { found }).run(mutableListOf(), "어제 택시비 빼고 쓴 돈"))
    }

    @Test fun correctionStillReachesTheAi() = runTest {
        val c = Script(call("set_alarm", """{"hour":6,"minute":0}"""), say("6시로 바꿨어요."))
        val history = mutableListOf(ChatMessage("user", "7시 알람"), say("내일 오전 7시 알람 맞췄어요."))
        assertEquals("6시로 바꿨어요.", Agent(c, { QuickReply.Result.alarm(it as Action.SetAlarm) }).run(history, "아니 6시"))
    }

    @Test fun casualWhenRemembered() = runTest {
        val c = Script(call("set_timer", """{"seconds":60}"""))
        assertEquals("1분 타이머 시작했어.", Agent(c, { QuickReply.Result.timer(it as Action.SetTimer) }, memoryBlock = "- 반말로 말해 주길 원함").run(mutableListOf(), "1분 타이머"))
    }

    @Test fun lifeLogClaims() {
        assertTrue(ClaimCheck.claims("점심 9천 원", "식비 9,000원 적었어요."))
        assertTrue(ClaimCheck.claims("점심 9천 원", "점심값 적어 뒀어요!"))
        assertFalse(ClaimCheck.claims("이번 달 어때", "지난달보다 지출이 적었어요."))
    }
}
