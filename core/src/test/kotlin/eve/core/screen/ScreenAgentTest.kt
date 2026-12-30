package eve.core.screen

import eve.core.ChatApiException
import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.FunctionCall
import eve.core.ToolCall
import eve.core.ToolSpec
import eve.core.routine.UiNode
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ScreenAgentTest {
    private class FakeClient(vararg replies: Any) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        val requests = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            requests += messages
            return when (val r = queue.removeFirst()) {
                is Exception -> throw r
                else -> r as ChatMessage
            }
        }
    }

    private class FakeDevice(
        val screens: (Int) -> UiNode,
        val shot: String? = null,
    ) : ScreenDevice {
        var captures = 0
        val performed = mutableListOf<ScreenAction>()
        override suspend fun capture() = ScreenCapture(screens(captures++), "앱", 1000, 1000)
        override suspend fun screenshotJpegBase64() = shot
        override suspend fun perform(action: ScreenAction, item: ScreenItem?): Boolean { performed += action; return true }
    }

    private fun node(text: String?, clickable: Boolean = true, password: Boolean = false, cls: String = "Button") =
        UiNode(text, null, null, cls, clickable, false, password, intArrayOf(0, 0, 10, 10))

    private fun screen(vararg c: UiNode) = UiNode(null, null, null, "Frame", false, false, false, intArrayOf(0, 0, 1000, 1000), c.toList())
    private fun buttons(vararg labels: String) = screen(*labels.map { node(it) }.toTypedArray())

    private fun call(name: String, args: String = "{}") =
        ChatMessage("assistant", null, toolCalls = listOf(ToolCall("c", function = FunctionCall(name, args))))

    private fun agent(client: ChatClient, device: ScreenDevice, confirm: Boolean = true, maxSteps: Int = 15, sleeps: MutableList<Long> = mutableListOf()) =
        ScreenAgent(client, device, confirmRisk = { confirm }, maxSteps = maxSteps, sleep = { sleeps += it })

    private val three = buttons("출석체크", "보상", "닫기")

    @Test fun tapThenDone() = runTest {
        val c = FakeClient(call("tap", """{"index":1}"""), call("done", """{"summary":"출석했어요"}"""))
        val d = FakeDevice({ if (it == 0) three else buttons("완료", "확인", "닫기") })
        assertEquals("출석했어요", agent(c, d).run("출석체크"))
        assertEquals(listOf<ScreenAction>(ScreenAction.Tap(1)), d.performed)
        assertEquals(2, c.requests.size)
    }

    @Test fun recordsTraceOnlyWhenDone() = runTest {
        val c = FakeClient(call("tap", """{"index":1}"""), call("wait", """{"seconds":1}"""), call("done", """{"summary":"끝"}"""))
        val a = agent(c, FakeDevice({ three }))
        a.run("x")
        assertTrue(a.finished)
        assertEquals(listOf<ScreenAction>(ScreenAction.Tap(1), ScreenAction.Wait(1)), a.trace.map { it.action })
        assertEquals("출석체크", a.trace[0].item!!.label)

        val f = agent(FakeClient(call("fail", """{"reason":"못해"}""")), FakeDevice({ three }))
        f.run("x")
        assertTrue(!f.finished)
        assertEquals(ScreenOutcome.AI_FAILED, f.outcome)
    }

    @Test fun plainTextEndsLoop() = runTest {
        assertEquals("했어요", agent(FakeClient(ChatMessage("assistant", "했어요")), FakeDevice({ three })).run("x"))
    }

    @Test fun badIndexReportedAndContinues() = runTest {
        val c = FakeClient(call("tap", """{"index":99}"""), call("done", """{"summary":"끝"}"""))
        agent(c, FakeDevice({ three })).run("x")
        assertTrue(c.requests[1].last().content!!.contains("99번 없음"))
    }

    @Test fun riskyDeclinedStops() = runTest {
        val d = FakeDevice({ buttons("결제하기", "취소", "닫기") })
        val out = agent(FakeClient(call("tap", """{"index":1}""")), d, confirm = false).run("x")
        assertEquals("'결제하기' 안 누르고 멈췄어요", out)
        assertTrue(d.performed.isEmpty())
    }

    @Test fun riskyConfirmedTaps() = runTest {
        val d = FakeDevice({ buttons("결제하기", "취소", "닫기") })
        agent(FakeClient(call("tap", """{"index":1}"""), call("done", """{"summary":"끝"}""")), d, confirm = true).run("x")
        assertEquals(1, d.performed.size)
    }

    @Test fun passwordTypeRefused() = runTest {
        val s = screen(node("pw", password = true, cls = "EditText"), node("a"), node("b"), node("c"))
        val c = FakeClient(call("type_text", """{"index":1,"text":"1234"}"""), call("done", """{"summary":"끝"}"""))
        val d = FakeDevice({ s })
        agent(c, d).run("x")
        assertTrue(d.performed.isEmpty())
        assertTrue(c.requests[1].last().content!!.contains("비밀번호 칸은 입력 안 해요"))
    }

    @Test fun maxSteps() = runTest {
        val c = FakeClient(*Array(3) { call("wait", """{"seconds":1}""") })
        val d = FakeDevice({ buttons("a$it", "b", "c") })
        assertEquals("3단계 안에 못 끝냈어요. 마지막으로 한 일: wait 1", agent(c, d, maxSteps = 3).run("x"))
    }

    @Test fun stuckDetected() = runTest {
        val c = FakeClient(*Array(3) { call("tap", """{"index":1}""") })
        assertEquals(SCREEN_STUCK, agent(c, FakeDevice({ three })).run("x"))
    }

    @Test fun retry429Once() = runTest {
        val sleeps = mutableListOf<Long>()
        val c = FakeClient(ChatApiException("한도", code = 429, retryAfterSec = 2), call("done", """{"summary":"끝"}"""))
        assertEquals("끝", agent(c, FakeDevice({ three }), sleeps = sleeps).run("x"))
        assertEquals(listOf(2000L), sleeps)
    }

    @Test fun rateLimitedTwice() = runTest {
        val c = FakeClient(ChatApiException("한도", code = 429), ChatApiException("한도", code = 429))
        val sleeps = mutableListOf<Long>()
        assertEquals(SCREEN_RATE_LIMITED, agent(c, FakeDevice({ three }), sleeps = sleeps).run("x"))
        assertEquals(listOf(5000L), sleeps)
    }

    @Test fun screenshotWhenFewButtons() = runTest {
        val c = FakeClient(call("done", """{"summary":"끝"}"""))
        agent(c, FakeDevice({ buttons("시작") }, shot = "IMG")).run("x")
        assertEquals("IMG", c.requests[0].last().imageJpegBase64)
    }

    @Test fun needScreenshotForcesImage() = runTest {
        val c = FakeClient(call("need_screenshot"), call("done", """{"summary":"끝"}"""))
        agent(c, FakeDevice({ buttons("a", "b", "c", "d", "e") }, shot = "IMG")).run("x")
        assertNull(c.requests[0].last().imageJpegBase64)
        assertEquals("IMG", c.requests[1].last().imageJpegBase64)
    }

    @Test fun noScreenshotNoButtonsStops() = runTest {
        val c = FakeClient()
        val out = agent(c, FakeDevice({ screen(node("글자", clickable = false)) }, shot = null)).run("x")
        assertEquals(SCREEN_NO_SCREENSHOT, out)
        assertTrue(c.requests.isEmpty())
    }

    @Test fun imageRejected() = runTest {
        val c = FakeClient(ChatApiException("400", code = 400))
        assertEquals(SCREEN_IMAGE_UNSUPPORTED, agent(c, FakeDevice({ buttons("a") }, shot = "IMG")).run("x"))
    }

    @Test fun plain400PassesThrough() = runTest {
        val c = FakeClient(ChatApiException("400", code = 400))
        assertFailsWith<ChatApiException> { agent(c, FakeDevice({ three })).run("x") }
    }

    @Test fun historyKeepsLastTen() = runTest {
        val c = FakeClient(*Array(12) { call("tap", """{"index":2}""") }, call("done", """{"summary":"끝"}"""))
        agent(c, FakeDevice({ buttons("s$it", "b", "c") })).run("x")
        val last = c.requests.last()
        assertEquals(2, last.size)
        val recent = last[1].content!!.substringAfter("최근 행동:\n").substringBefore("\n현재 화면:")
        assertEquals(10, recent.lines().size)
    }
}

class ScreenAgentReviewTest {
    private class Client(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        var calls = 0
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage { calls++; return queue.removeFirst() }
    }

    private class Device(val root: UiNode, val shot: String? = null) : ScreenDevice {
        override suspend fun capture() = ScreenCapture(root, "앱", 1000, 1000)
        override suspend fun screenshotJpegBase64() = shot
        override suspend fun perform(action: ScreenAction, item: ScreenItem?) = true
    }

    private fun node(text: String?, clickable: Boolean = true, children: List<UiNode> = emptyList()) =
        UiNode(text, null, null, "Button", clickable, false, false, intArrayOf(0, 0, 10, 10), children)

    private fun screen(vararg c: UiNode) = UiNode(null, null, null, "Frame", false, false, false, intArrayOf(0, 0, 1000, 1000), c.toList())

    private fun call(name: String, args: String = "{}") =
        ChatMessage("assistant", null, toolCalls = listOf(ToolCall("c", function = FunctionCall(name, args))))

    @Test fun longLabelRiskStillConfirmed() = runTest {
        val card = node(null, children = listOf(node("가".repeat(70), clickable = false), node("바로 구매", clickable = false)))
        val asked = mutableListOf<String>()
        val out = ScreenAgent(Client(call("tap", """{"index":1}""")), Device(screen(card, node("a"), node("b"))),
            confirmRisk = { asked += it; false }).run("x")
        assertEquals(1, asked.size)
        assertTrue(out.contains("안 누르고 멈췄어요"))
    }

    @Test fun needScreenshotUnavailableStops() = runTest {
        val c = Client(call("need_screenshot"))
        val out = ScreenAgent(c, Device(screen(node("a"), node("b"), node("c")), shot = null), confirmRisk = { true }).run("x")
        assertEquals(SCREEN_NO_SCREENSHOT, out)
        assertEquals(1, c.calls)
    }

    @Test fun unlabeledButtonsDoNotCountWithoutScreenshot() = runTest {
        val c = Client()
        val out = ScreenAgent(c, Device(screen(node(null), node(null)), shot = null), confirmRisk = { true }).run("x")
        assertEquals(SCREEN_NO_SCREENSHOT, out)
        assertEquals(0, c.calls)
    }
}

class ScreenAgentEmptyReplyTest {
    @Test fun emptyReplyIsNotSuccess() = runTest {
        val client = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>) = ChatMessage("assistant", "  ")
        }
        val root = UiNode(null, null, null, "Frame", false, false, false, intArrayOf(0, 0, 1000, 1000),
            listOf("a", "b", "c").map { UiNode(it, null, null, "Button", true, false, false, intArrayOf(0, 0, 10, 10)) })
        val device = object : ScreenDevice {
            override suspend fun capture() = ScreenCapture(root, "앱", 1000, 1000)
            override suspend fun screenshotJpegBase64(): String? = null
            override suspend fun perform(action: ScreenAction, item: ScreenItem?) = true
        }
        assertEquals(SCREEN_EMPTY_REPLY, ScreenAgent(client, device, confirmRisk = { true }).run("x"))
    }
}

/** 한 번 물어 여러 동작을 받는 경우. */
class ScreenAgentBatchTest {
    private class Client(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        val asked = mutableListOf<String>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            asked += messages.last().content.orEmpty()
            return queue.removeFirst()
        }
    }

    /** 동작을 하나 할 때마다 다음 화면으로 넘어간다(마지막 화면에서 멈춤). */
    private class Device(vararg val screens: UiNode, val shot: String? = null, val ok: Boolean = true) : ScreenDevice {
        val done = mutableListOf<Pair<ScreenAction, String?>>()
        private fun now() = screens[done.size.coerceAtMost(screens.lastIndex)]
        override suspend fun capture() = ScreenCapture(now(), "앱", 1000, 1000)
        override suspend fun screenshotJpegBase64() = shot
        override suspend fun perform(action: ScreenAction, item: ScreenItem?): Boolean { done += action to item?.label; return ok }
    }

    private fun node(text: String?, cls: String = "Button", password: Boolean = false) =
        UiNode(text, null, null, cls, true, false, password, intArrayOf(0, 0, 10, 10))
    private fun input(text: String) = node(text, "EditText")
    private fun screen(vararg c: UiNode) = UiNode(null, null, null, "Frame", false, false, false, intArrayOf(0, 0, 1000, 1000), c.toList())
    private fun calls(vararg c: Pair<String, String>) =
        ChatMessage("assistant", null, toolCalls = c.mapIndexed { i, (n, a) -> ToolCall("c$i", function = FunctionCall(n, a)) })
    private fun tap(i: Int) = "tap" to """{"index":$i}"""
    private fun type(i: Int, t: String) = "type_text" to """{"index":$i,"text":"$t"}"""
    private val end = calls("done" to """{"summary":"끝"}""")
    private fun agent(c: Client, d: Device, confirm: suspend (String) -> Boolean = { true }) = ScreenAgent(c, d, confirm, sleep = {})

    private val form = screen(input("검색어"), node("검색"), node("홈"), node("메뉴"))

    @Test fun typeAndTapInOneCall() = runTest {
        // 입력하니 지우기 버튼이 생겨 번호가 밀렸다. 번호가 아니라 글자로 다시 찾는다.
        val typed = screen(input("우유"), node("지우기"), node("검색"), node("홈"), node("메뉴"))
        val c = Client(calls(type(1, "우유"), tap(2)), end)
        val d = Device(form, typed, screen(node("결과"), node("b"), node("c")))
        val a = agent(c, d)
        assertEquals("끝", a.run("x"))
        assertEquals(listOf("검색어", "검색"), d.done.map { it.second })
        assertEquals(2, c.asked.size)
        assertEquals(listOf("검색어", "검색"), a.trace.map { it.item!!.label })
    }

    @Test fun differentScreenDropsRest() = runTest {
        // 같은 글자 버튼이 있어도 다른 화면(갑자기 뜬 팝업)이면 누르지 않는다.
        val popup = screen(node("앱을 종료할까요?"), node("취소"), node("검색"))
        val c = Client(calls(tap(3), tap(2)), end)
        val d = Device(form, popup)
        agent(c, d).run("x")
        assertEquals(listOf<ScreenAction>(ScreenAction.Tap(3)), d.done.map { it.first })
        assertTrue("남은 동작은 안 함: tap 2" in c.asked[1])
    }

    @Test fun ambiguousOrMissingTargetDropsRest() = runTest {
        for (next in listOf(screen(input("우유"), node("검색"), node("검색"), node("홈"), node("메뉴")), screen(input("우유"), node("홈"), node("메뉴")))) {
            val d = Device(form, next)
            agent(Client(calls(type(1, "우유"), tap(2)), end), d).run("x")
            assertEquals(1, d.done.size)
        }
        // 처음 화면에서부터 글자가 없거나 겹치면 뒤에 이어 하지 않는다.
        val twins = screen(node("홈"), node("담기"), node("담기"), node(null))
        for (i in listOf(2, 4)) {
            val d = Device(twins)
            agent(Client(calls(tap(1), tap(i)), end), d).run("x")
            assertEquals(1, d.done.size)
        }
    }

    @Test fun doneInBatchIsCheckedOnNewScreen() = runTest {
        val c = Client(calls(tap(2), "done" to """{"summary":"성급함"}"""), end)
        assertEquals("끝", agent(c, Device(form)).run("x"))
        assertEquals(2, c.asked.size)
    }

    @Test fun riskyInBatchStillAsks() = runTest {
        val s = screen(node("쿠폰"), node("결제하기"), node("홈"))
        val asked = mutableListOf<String>()
        val d = Device(s)
        val out = agent(Client(calls(tap(1), tap(2))), d) { asked += it; false }.run("x")
        assertEquals(listOf("결제하기"), asked)
        assertEquals("'결제하기' 안 누르고 멈췄어요", out)
        assertEquals(1, d.done.size)
    }

    @Test fun nothingFollowsRiskyTap() = runTest {
        val s = screen(node("쿠폰"), node("결제하기"), node("홈"))
        val d = Device(s)
        agent(Client(calls(tap(2), tap(1)), end), d).run("x")
        assertEquals(1, d.done.size)
    }

    @Test fun passwordInBatchRefused() = runTest {
        val s = screen(input("아이디"), node("pw", "EditText", password = true), node("로그인"), node("홈"))
        val c = Client(calls(type(1, "me"), type(2, "1234")), end)
        val d = Device(s)
        agent(c, d).run("x")
        assertEquals(1, d.done.size)
        assertTrue("비밀번호 칸은 입력 안 해요" in c.asked[1])
    }

    @Test fun coordinatesOnlyFirst() = runTest {
        val d = Device(form, shot = "IMG")
        agent(Client(calls(tap(3), "tap_xy" to """{"x":5,"y":5,"label":"그림"}"""), end), d).run("x")
        assertEquals(1, d.done.size)
    }

    @Test fun failureStopsBatchAndBatchIsCapped() = runTest {
        val f = Device(form, ok = false)
        agent(Client(calls(tap(2), tap(3)), end), f).run("x")
        assertEquals(1, f.done.size)
        val many = Device(form)
        agent(Client(calls(tap(2), tap(3), tap(4), tap(2), tap(3), tap(4)), end), many).run("x")
        assertEquals(4, many.done.size)
    }

    @Test fun repeatedBatchIsStuck() = runTest {
        val c = Client(*Array(3) { calls(tap(2), tap(3)) })
        assertEquals(SCREEN_STUCK, agent(c, Device(form)).run("x"))
    }
}
