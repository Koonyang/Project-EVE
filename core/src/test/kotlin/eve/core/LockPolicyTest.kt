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

    @Test fun interpretNeedsUnlock() {
        val a = Action.Interpret("영어")
        assertEquals(Decision.REQUIRE_UNLOCK, decide(a, SecurityContext(locked = true, voiceVerified = true, styleOk = true), false))
        assertEquals(Decision.ALLOW, decide(a, SecurityContext(), false))
    }

    @Test fun lockedDeviceControlAllowed() =
        assertEquals(ALLOW, decide(Action.DeviceControl(DeviceOp.FLASHLIGHT_ON, null, VolumeStream.MEDIA), noVoice, false))

    @Test fun lockedCalendarNeedsVoice() {
        val list = Action.CalendarList("2026-12-22", "2026-12-23")
        assertEquals(REQUIRE_UNLOCK, decide(list, noVoice, false))
        assertEquals(ALLOW, decide(list, voiceOnly, false))
    }

    @Test fun lockedWebAllowed() {
        assertEquals(ALLOW, decide(Action.WebSearch("날씨", eve.core.web.SearchKind.WEB), noVoice, false))
        assertEquals(ALLOW, decide(Action.ReadPage("https://a.com"), noVoice, false))
    }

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

class EffectiveSecurityTest {
    @Test fun lockedOutsideHandsFreeIsUnverified() {
        val eff = effectiveSecurity(SecurityContext(), keyguardLocked = true, handsFreeActive = false)
        kotlin.test.assertTrue(eff.locked)
        kotlin.test.assertFalse(eff.voiceVerified)
    }

    @Test fun staleVerifiedIgnoredOutsideHandsFree() {
        val stale = SecurityContext(locked = true, voiceVerified = true, styleOk = true)
        assertEquals(REQUIRE_UNLOCK, decide(Action.SendSms("1", "x"), effectiveSecurity(stale, true, false), true))
    }

    @Test fun handsFreeKeepsVerification() {
        val ctx = SecurityContext(locked = true, voiceVerified = true, styleOk = true)
        assertEquals(ctx, effectiveSecurity(ctx, keyguardLocked = true, handsFreeActive = true))
    }

    @Test fun liveUnlockWins() =
        kotlin.test.assertFalse(effectiveSecurity(SecurityContext(locked = true), keyguardLocked = false, handsFreeActive = true).locked)
}

class ActionGuardTest {
    private val sms = Action.SendSms("010", "늦어")

    @Test fun unlockThenStillConfirms() = kotlinx.coroutines.test.runTest {
        var ctx = SecurityContext(locked = true, voiceVerified = false)
        var asked = 0
        val guard = ActionGuard(
            security = { ctx },
            confirm = { _, _ -> asked++; true },
            unlocker = { Unlocker { ctx = ctx.copy(locked = false); true } },
        )
        assertEquals(null, guard.check(sms, isFavorite = true) { "t" to "d" })
        assertEquals(1, asked)
    }

    @Test fun unlockRefusedBlocks() = kotlinx.coroutines.test.runTest {
        val guard = ActionGuard({ SecurityContext(locked = true) }, { _, _ -> true }, { Unlocker { false } })
        assertEquals(NEED_UNLOCK, guard.check(sms, true) { "t" to "d" })
    }

    @Test fun noUnlockerBlocks() = kotlinx.coroutines.test.runTest {
        val guard = ActionGuard({ SecurityContext(locked = true) }, { _, _ -> true }, { null })
        assertEquals(NEED_UNLOCK, guard.check(sms, true) { "t" to "d" })
    }

    @Test fun confirmDeclinedCancels() = kotlinx.coroutines.test.runTest {
        val guard = ActionGuard({ SecurityContext() }, { _, _ -> false }, { null })
        assertEquals(CANCELLED, guard.check(sms, false) { "t" to "d" })
    }

    @Test fun allowedPassesWithoutAsking() = kotlinx.coroutines.test.runTest {
        val guard = ActionGuard({ SecurityContext() }, { _, _ -> error("asked") }, { null })
        assertEquals(null, guard.check(Action.SetTimer(5, null), false) { "t" to "d" })
    }

    @Test fun departureFollowsAppLaunchRules() {
        listOf(Action.RideWake("강남역"), Action.RideStop, Action.RideLeft, Action.NearbyPlace("약국"), Action.TravelTime("강남역", null), Action.DepartureAlert("강남역", "2026-12-23T15:00"), Action.DepartureCancel("강남역"),
            Action.TicketWatchStart("동서울", "속초", "2026-12-26", "18:00", "20:00"), Action.TicketWatchList, Action.TicketWatchStop("속초")).forEach { a ->
            assertEquals(Decision.ALLOW, decide(a, SecurityContext(), false))
            assertEquals(Decision.REQUIRE_UNLOCK, decide(a, SecurityContext(locked = true), false))
            assertEquals(Decision.REQUIRE_UNLOCK, decide(a, SecurityContext(locked = true, voiceVerified = true), false))
            assertEquals(Decision.CONFIRM, decide(a, SecurityContext(locked = true, voiceVerified = true, styleOk = true), false))
        }
    }
}
