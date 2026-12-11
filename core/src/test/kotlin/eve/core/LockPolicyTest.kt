package eve.core

import eve.core.Decision.ALLOW
import eve.core.Decision.CONFIRM
import eve.core.Decision.REQUIRE_UNLOCK
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class LockPolicyTest {
    private val alarm = Action.SetAlarm(7, 0, null, null)
    private val sms = Action.SendSms("010", "늦어")
    private val call = Action.Call("010")
    private val find = Action.FindContact("엄마")
    private val open = Action.OpenApp("유튜브")
    private val search = Action.SearchInApp("유튜브", "x")

    private val unlocked = SecurityContext()
    private val noVoice = SecurityContext(locked = true, voiceVerified = false, styleOk = true)
    private val voiceOnly = SecurityContext(locked = true, voiceVerified = true, styleOk = false)
    private val voiceStyle = SecurityContext(locked = true, voiceVerified = true, styleOk = true)
    private val rulesOff = voiceStyle.copy(rulesEnabled = false)

    @Test fun unlockedSmsStillConfirms() = assertEquals(CONFIRM, decide(sms, unlocked, true))
    @Test fun unlockedOpenAllowed() = assertEquals(ALLOW, decide(open, unlocked, false))

    @Test fun noVoiceAlarmAllowed() = assertEquals(ALLOW, decide(alarm, noVoice, false))
    @Test fun unverifiedNeverSendsSms() = assertEquals(REQUIRE_UNLOCK, decide(sms, noVoice, true))
    @Test fun noVoiceFindNeedsUnlock() = assertEquals(REQUIRE_UNLOCK, decide(find, noVoice, false))

    @Test fun voiceOnlyFavoriteSmsConfirms() = assertEquals(CONFIRM, decide(sms, voiceOnly, true))
    @Test fun voiceOnlyOtherCallNeedsUnlock() = assertEquals(REQUIRE_UNLOCK, decide(call, voiceOnly, false))
    @Test fun voiceOnlyOpenNeedsUnlock() = assertEquals(REQUIRE_UNLOCK, decide(open, voiceOnly, false))
    @Test fun voiceOnlyFindAllowed() = assertEquals(ALLOW, decide(find, voiceOnly, false))

    @Test fun voiceStyleFavoriteSmsAllowed() = assertEquals(ALLOW, decide(sms, voiceStyle, true))
    @Test fun voiceStyleOtherCallConfirms() = assertEquals(CONFIRM, decide(call, voiceStyle, false))
    @Test fun voiceStyleSearchConfirms() = assertEquals(CONFIRM, decide(search, voiceStyle, false))

    @Test fun rulesOffLockedSmsNeedsUnlock() = assertEquals(REQUIRE_UNLOCK, decide(sms, rulesOff, true))
    @Test fun rulesOffLockedTimerAllowed() = assertEquals(ALLOW, decide(Action.SetTimer(60, null), rulesOff, false))
}
