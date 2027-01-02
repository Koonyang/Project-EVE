package dev.eve.assistant

import android.content.Intent
import android.provider.AlarmClock
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** 가짜 AI 서버로 말하기부터 답, 도구 실행까지 이어 본다. */
@RunWith(RobolectricTestRunner::class)
class ChatControllerTest {
    private val server = MockWebServer()
    private val app: EveApp get() = ApplicationProvider.getApplicationContext()
    private val c get() = app.controller
    /** 화면·음성 쪽이 받은 것. */
    private val heard = mutableListOf<String>()

    @Before fun setUp() {
        FakeKeyStore.install()
        server.start()
        app.settings.baseUrl = server.url("/v1").toString()
        app.settings.apiKey = "k"
        app.settings.model = "m"
        app.settings.talkMemoryEnabled = false
        c.onDraft = { heard += "초안:$it" }
        c.onReply = { heard += "답:$it" }
    }

    @After fun tearDown() { runCatching { server.shutdown() } }

    private fun chunk(delta: String) = "data: {\"choices\":[{\"index\":0,\"delta\":$delta}]}\n\n"
    private val end = "data: [DONE]\n\n"
    private fun answer(vararg deltas: String) = sse(deltas.joinToString("") { chunk(it) } + end)
    private val failure = "data: {\"error\":{\"message\":\"x\"}}\n\n"
    private fun text(t: String) = "{\"content\":\"$t\"}"
    private fun call(name: String, args: String) =
        "{\"tool_calls\":[{\"index\":0,\"id\":\"c\",\"function\":{\"name\":\"$name\",\"arguments\":\"${args.replace("\"", "\\\"")}\"}}]}"

    private fun say(t: String) { c.send(t); waitUntil("답") { !c.busy.value } }

    @Test fun apiKeySurvivesEncryption() = assertEquals("k", app.settings.apiKey)

    @Test fun replyIsStreamedThenKept() {
        server.enqueue(answer(text("안녕"), text("하세요")))
        say("안녕")
        assertEquals(listOf("초안:안녕", "초안:안녕하세요", "답:안녕하세요"), heard)
        assertEquals(listOf("안녕", "안녕하세요"), c.messages.value.map { it.text })
        assertNull(c.draft.value)
    }

    /** 알람 하나처럼 뻔한 명령은 AI를 한 번만 부르고 앱이 답한다. */
    @Test fun simpleCommandAsksTheAiOnce() {
        server.enqueue(answer(text("잠깐만요"), call("set_alarm", """{"hour":7,"minute":30,"days":[2,3,4,5,6]}""")))
        say("평일 7시 반 알람")
        assertEquals(listOf("초안:잠깐만요", "초안:null", "답:평일 오전 7시 30분 알람 맞췄어요."), heard)
        assertEquals(1, server.requestCount)
        val i: Intent = shadowOf(app).nextStartedActivity
        assertEquals(AlarmClock.ACTION_SET_ALARM, i.action)
        assertEquals(7 to 30, i.getIntExtra(AlarmClock.EXTRA_HOUR, -1) to i.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
    }

    /** 모양이 뻔한 명령은 AI 없이 하고, 도구를 부른 기록은 남겨 다음 말을 잇게 한다. */
    @Test fun plainCommandNeedsNoAi() {
        say("오전 7시 30분 알람 맞춰줘")
        assertTrue("오전 7시 30분 알람 맞췄어요" in heard.single(), heard.toString())
        assertEquals(0, server.requestCount)
        assertEquals(AlarmClock.ACTION_SET_ALARM, shadowOf(app).nextStartedActivity.action)
        server.enqueue(answer(text("네")))
        say("고마워")
        assertTrue("알람을 07:30에 맞춤" in server.takeRequest().body.readUtf8())
    }

    @Test fun unknownAppIsLeftToTheAi() {
        server.enqueue(answer(text("그런 앱이 없어요")))
        say("와이파이 켜줘")
        assertEquals("답:그런 앱이 없어요", heard.last())
        assertEquals(1, server.requestCount)
        assertEquals(2, c.messages.value.size)
    }

    @Test fun volumeAnswerUsesTheRealLevel() {
        server.enqueue(answer(call("device_control", """{"action":"volume_set","value":0}""")))
        say("소리 0으로")
        assertEquals("답:소리 껐어요.", heard.last())
        assertEquals(1, server.requestCount)
    }

    /** 할 일이 둘이면 끝까지 AI가 이어서 한다. */
    @Test fun earlierWordsAreDroppedWhenMoreIsLeft() {
        server.enqueue(answer(text("잠깐만요"), call("set_timer", """{"seconds":60}""")))
        server.enqueue(answer(text("다 됐어요")))
        say("1분 타이머 맞추고 유튜브 켜줘")
        assertEquals(listOf("초안:잠깐만요", "초안:null", "초안:다 됐어요", "답:다 됐어요"), heard)
    }

    /** 도구 없이 "기억할게요"라고만 하면 화면에 보이기 전에 다시 시킨다. */
    @Test fun emptyClaimIsNeverShown() {
        server.enqueue(answer(text("고수 못 먹는 거 기억할게요.")))
        server.enqueue(answer(call("remember", """{"fact":"고수를 못 먹음"}""")))
        server.enqueue(answer(text("기억했어요.")))
        say("나 고수 못 먹어 기억해둬")
        assertTrue(heard.none { "기억할게요" in it }, heard.toString())
        assertEquals("답:기억했어요.", heard.last())
        assertTrue(c.memory.book.value.items.any { "고수" in it.text })
    }

    @Test fun brokenAnswerLeavesNoHalfReply() {
        server.enqueue(sse(chunk(text("반쯤")) + failure))
        server.enqueue(answer(text("네")))
        say("실패할 말")
        assertTrue(c.messages.value.last().isError)
        assertEquals("초안:null", heard.last())
        assertNull(c.draft.value)
        say("둘")
        server.takeRequest()
        val second = server.takeRequest().body.readUtf8()
        assertTrue("반쯤" !in second && "실패할 말" !in second, "실패한 말은 다음 요청에 남지 않는다")
    }

    /** 대화가 길어 앞을 잘라낸 차례에 실패해도, 그 차례의 말과 도구 호출만 깨끗이 빠진다. */
    @Test fun failureInLongTalkLeavesNothingBehind() {
        repeat(22) { server.enqueue(answer(text("응"))); say("말$it") }
        server.enqueue(answer(call("calculate", """{"expr":"1+1"}""")))
        server.enqueue(sse(failure))
        say("실패할 말 하고 또")
        assertTrue(c.messages.value.last().isError)
        server.enqueue(answer(text("네")))
        say("다음")
        repeat(24) { server.takeRequest() }
        val last = server.takeRequest().body.readUtf8()
        assertTrue("실패할 말" !in last && "\"tool_calls\"" !in last)
        assertTrue("말21" in last && "다음" in last)
    }

    /** 알람을 맞춘 뒤 답이 끊겨도 AI는 맞춘 걸 알고, 사용자에게도 보인다. 아니면 두 번 맞춘다. */
    @Test fun doneWorkSurvivesABrokenAnswer() {
        server.enqueue(answer(call("set_alarm", """{"hour":7,"minute":30}""")))
        server.enqueue(sse(failure))
        say("7시 반 알람 맞추고 응원해줘")
        val shown = c.messages.value.last()
        assertTrue(shown.isError && "알람을 07:30에 맞춤" in shown.text, shown.text)
        server.enqueue(answer(text("네")))
        say("다시 해줘")
        repeat(2) { server.takeRequest() }
        val next = server.takeRequest().body.readUtf8()
        assertTrue("7시 반 알람" in next && "알람을 07:30에 맞춤" in next, next)
    }

    @Test fun stopKeepsTheTalkClean() {
        server.enqueue(slowSse(chunk(text("느린")), chunk(text(" 답")) + end))
        c.send("파란 고래")
        waitUntil("첫 조각") { c.draft.value != null }
        c.stop()
        waitUntil("멈춤") { !c.busy.value }
        assertNull(c.draft.value)
        assertEquals(listOf("파란 고래", "멈췄어요."), c.messages.value.map { it.text })
        assertTrue(!c.messages.value.last().isError)
        server.enqueue(answer(text("네")))
        say("둘")
        server.takeRequest()
        assertTrue("파란 고래" !in server.takeRequest().body.readUtf8())
    }

    /** 확인 창에서 기다리다 멈추면 보내지 않는다. */
    @Test fun stopWhileAskingDoesNotSend() {
        shadowOf(app).grantPermissions(android.Manifest.permission.SEND_SMS)
        app.gate.setUiVisible(true)
        server.enqueue(answer(call("send_sms", """{"to":"01012345678","body":"늦어"}""")))
        c.send("문자")
        waitUntil("확인 창") { app.gate.pending.value != null }
        c.stop()
        waitUntil("멈춤") { !c.busy.value }
        app.gate.setUiVisible(false)
        assertNull(app.gate.pending.value)
        @Suppress("DEPRECATION")
        assertNull(shadowOf(android.telephony.SmsManager.getDefault()).lastSentMultipartTextMessageParams)
        assertTrue("멈췄어요." in c.messages.value.last().text)
    }

    /** 고쳐 말하면 직전 답이 도구까지 저장되고, 사이에 난 오류는 건너뛴다. 앱을 다시 켜도 남는다. */
    @Test fun correctionCollectsTheWrongAnswer() {
        server.enqueue(answer(call("set_alarm", """{"hour":7,"minute":0}""")))
        say("8시 알람")
        c.notice("잠깐 끊겼어요")
        server.enqueue(answer(text("고쳤어요")))
        say("아니 8시라니까")
        val m = dev.eve.assistant.data.MistakeStore(app, app.settings).book.value.items.single()
        assertEquals(listOf("8시 알람", "아니 8시라니까", "set_alarm", "m"), listOf(m.said, m.fix, m.steps.single().tool, m.model))
        assertTrue(m.auto && "7시" in m.reply)
    }

    @Test fun strangersCorrectionIsNotCollected() {
        server.enqueue(answer(text("일곱 시예요")))
        say("몇 시야")
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        server.enqueue(answer(text("네")))
        say("아니 틀렸잖아")
        assertTrue(c.mistakes.book.value.items.isEmpty())
    }

    @Test fun cancelledAnswerDoesNotLeakIntoNextOne() {
        server.enqueue(slowSse(chunk(text("느린")), chunk(text(" 답")) + end))
        server.enqueue(answer(text("새 답")))
        c.send("파란 고래")
        waitUntil("첫 조각") { c.draft.value != null }
        c.reset()
        waitUntil("취소") { !c.busy.value }
        assertNull(c.draft.value)
        heard.clear()
        say("둘")
        assertEquals(listOf("초안:새 답", "답:새 답"), heard)
        assertEquals(listOf("둘", "새 답"), c.messages.value.map { it.text })
        server.takeRequest()
        assertTrue("파란 고래" !in server.takeRequest().body.readUtf8(), "새 대화에 지난 말이 되살아나지 않는다")
    }

    @Test fun smsNeedsAYes() {
        shadowOf(app).grantPermissions(android.Manifest.permission.SEND_SMS)
        app.gate.setUiVisible(true)
        server.enqueue(answer(call("send_sms", """{"to":"01012345678","body":"늦어"}""")))
        server.enqueue(answer(text("안 보냈어요")))
        c.send("문자")
        waitUntil("확인 창") { app.gate.pending.value != null }
        assertTrue("늦어" in app.gate.pending.value!!.detail)
        app.gate.answer(false)
        waitUntil("답") { !c.busy.value }
        app.gate.setUiVisible(false)
        server.takeRequest()
        assertTrue(eve.core.CANCELLED in server.takeRequest().body.readUtf8())
        @Suppress("DEPRECATION")
        assertNull(shadowOf(android.telephony.SmsManager.getDefault()).lastSentMultipartTextMessageParams)
    }

    /** 잘못 들은 이름이면 비슷한 이름을 AI에 알려 되묻게 하고, 묻기 전엔 보내지 않는다. */
    @Test fun misheardNameIsAskedBack() {
        shadowOf(app).grantPermissions(android.Manifest.permission.SEND_SMS, android.Manifest.permission.READ_CONTACTS)
        org.robolectric.Robolectric.setupContentProvider(FakeContacts::class.java, "com.android.contacts")
        server.enqueue(answer(call("find_contact", """{"name":"최소율"}""")))
        server.enqueue(answer(call("send_sms", """{"to":"01011112222","body":"늦어"}""")))
        server.enqueue(answer(text("최서율 말이에요?")))
        say("최소율한테 늦는다고 보내줘")
        server.takeRequest()
        val second = server.takeRequest().body.readUtf8()
        assertTrue("최서율" in second && "01011112222" !in second, second.takeLast(500))
        @Suppress("DEPRECATION")
        assertNull(shadowOf(android.telephony.SmsManager.getDefault()).lastSentMultipartTextMessageParams)
        assertEquals("최서율 말이에요?", c.messages.value.last().text)
    }

    /** 잘못 들은 검색어를 AI가 고쳐 찾으면, 다음에 또 잘못 들었을 때 그 이름을 알려 준다. */
    @Test fun correctedSearchHelpsNextTime() {
        app.settings.talkMemoryEnabled = true
        fun hear(t: String) { c.send(eve.core.voice.Heard(t)); waitUntil("답") { !c.busy.value } }
        server.enqueue(answer(call("search_in_app", """{"app":"유튜브","query":"침착맨"}""")))
        server.enqueue(answer(text("침착맨으로 찾았어요")))
        hear("유튜브에서 침착멘 찾아줘")
        val first = server.takeRequest().body.readUtf8()
        assertTrue("실제 이름으로 고쳐서" in first && "→" !in first)
        assertTrue("침착맨" in app.vocabulary.hints(onDevice = false))
        server.takeRequest()
        server.enqueue(answer(text("네")))
        hear("침착멘 새 영상 뭐야")
        assertTrue("침착맨\\\"(전에 찾은 말)" in server.takeRequest().body.readUtf8())
    }

    /** 연락처 이름은 폰 안에서만 도는 인식기에만 준다. */
    @Test fun contactNamesStayOnThePhone() {
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        org.robolectric.Robolectric.setupContentProvider(FakeContacts::class.java, "com.android.contacts")
        app.vocabulary.refresh()
        waitUntil("연락처 읽기") { "최서율" in app.vocabulary.hints(onDevice = true) }
        assertTrue("최서율" !in app.vocabulary.hints(onDevice = false))
    }

    /** 잠긴 화면에서 누가 불렀는지 모르면 문자를 못 보내고 기억도 AI에 안 넘긴다. */
    @Test fun lockedPhoneKeepsSecrets() {
        c.memory.add("엄마 생일은 5월")
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        server.enqueue(answer(call("send_sms", """{"to":"01012345678","body":"늦어"}""")))
        server.enqueue(answer(text("못 해요")))
        say("엄마 생일")
        assertTrue("5월" !in server.takeRequest().body.readUtf8())
        assertTrue(eve.core.NEED_UNLOCK in server.takeRequest().body.readUtf8())
    }

    @Test fun lateResultIsSpokenOnlyWhenNotInterrupting() {
        app.gate.setUiVisible(true)
        try {
            assertTrue(c.announce("버즈가 나아요."))
            assertEquals("답:버즈가 나아요.", heard.last())
            assertEquals("버즈가 나아요.", c.messages.value.last().text)
            val before = c.messages.value.size

            c.handsFreeActive = true
            assertEquals(false, c.announce("x"), "이름 호출 대화 중")
            c.handsFreeActive = false

            c.voiceIdle = { false }
            assertEquals(false, c.announce("x"), "앞 답을 읽거나 들을 준비를 하는 중")
            c.voiceIdle = null

            val lock = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java))
            lock.setKeyguardLocked(true)
            assertEquals(false, c.announce("x"), "잠김")
            lock.setKeyguardLocked(false)

            server.enqueue(answer(text("네")))
            c.send("안녕")
            assertEquals(false, c.announce("x"), "답하는 중")
            waitUntil("답") { !c.busy.value }

            app.gate.setUiVisible(false)
            assertEquals(false, c.announce("x"), "화면 없음")
            assertEquals(before + 2, c.messages.value.size)
        } finally {
            app.gate.setUiVisible(false)
            c.handsFreeActive = false
        }
    }

    /** 들려준 결과는 이어서 물을 수 있게 기록에도 남는다. */
    @Test fun lateResultIsKnownToTheNextQuestion() {
        app.gate.setUiVisible(true)
        c.announce("버즈가 나아요.")
        app.gate.setUiVisible(false)
        server.enqueue(answer(text("통화요")))
        say("왜?")
        assertTrue("버즈가 나아요." in server.takeRequest().body.readUtf8())
    }
}
