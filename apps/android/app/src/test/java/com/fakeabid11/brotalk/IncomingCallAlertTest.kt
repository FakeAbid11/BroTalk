package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class IncomingCallAlertTest {
    private val now = Instant.parse("2026-12-08T12:00:00Z").toEpochMilli()
    private val call = IncomingCall("call-1", "caller", "me", "ringing", "2026-12-08T12:00:00Z")

    @Test fun duplicatePushAndSnapshotsKeepOneIncomingCall() {
        val state = IncomingCallAlertState()
        state.reconcile(listOf(call), "me", now)
        state.receive(call, "me", now)
        state.reconcile(listOf(call), "me", now + 1000)
        assertEquals(call, state.current(now + 1000))
        state.receive(call.copy(id = "unrelated", callee = "someone-else"), "me", now)
        assertEquals(call, state.current(now))
    }

    @Test fun successfulAnswerRemainsQuietUntilTheSnapshotCatchesUp() {
        val state = IncomingCallAlertState()
        state.reconcile(listOf(call), "me", now)
        state.begin(call.id)
        assertNull(state.current(now))
        state.finish(call.id, true)
        state.reconcile(listOf(call), "me", now + 1000)
        state.receive(call, "me", now + 2000)
        assertNull(state.current(now + 2000))
    }

    @Test fun failedActionOrDeniedPermissionCanResumeOnlyAnUnexpiredCall() {
        val state = IncomingCallAlertState()
        state.reconcile(listOf(call), "me", now)
        state.begin(call.id)
        state.finish(call.id, false)
        assertEquals(call, state.current(now + 1000))
        state.begin(call.id)
        state.finish(call.id, false)
        assertNull(state.current(now + 45000))
    }

    @Test fun terminalSnapshotRejectsDelayedRingingPushes() {
        for (status in listOf("active", "declined", "ended", "missed")) {
            val state = IncomingCallAlertState()
            state.reconcile(listOf(call), "me", now)
            state.reconcile(listOf(call.copy(status = status)), "me", now + 1000)
            state.receive(call, "me", now + 2000)
            assertNull(state.current(now + 2000))
        }
    }

    @Test fun notificationUsesRemainingDeadlineAndLogoutClearsTheCall() {
        assertEquals(5000L, call.remaining(now + 40000))
        assertEquals(0L, call.remaining(now + 45000))
        assertEquals(0L, call.copy(createdAt = "invalid").remaining(now))
        val state = IncomingCallAlertState()
        state.reconcile(listOf(call), "me", now)
        state.clear()
        assertNull(state.current(now))
    }

    @Test fun aNewBackgroundPushReplacesAnExpiredCall() {
        val state = IncomingCallAlertState()
        state.receive(call, "me", now)
        val later = call.copy(id = "call-2", createdAt = "2026-12-08T12:01:00Z")
        state.receive(later, "me", now + 60000)
        assertEquals(later, state.current(now + 60000))
    }

    @Test fun foregroundSoundFollowsPhoneModesAndBackgroundOwnership() {
        assertEquals(AlertOutput(true, true), alertOutput(true, true, PhoneRingMode.Normal, false, true))
        assertEquals(AlertOutput(false, true), alertOutput(true, true, PhoneRingMode.Vibrate, false, true))
        assertEquals(AlertOutput(false, false), alertOutput(true, true, PhoneRingMode.Silent, false, true))
        assertEquals(AlertOutput(false, false), alertOutput(true, true, PhoneRingMode.Normal, true, true))
        assertEquals(AlertOutput(false, true), alertOutput(true, true, PhoneRingMode.Normal, false, false))
        assertEquals(AlertOutput(false, false), alertOutput(false, true, PhoneRingMode.Normal, false, true))
        assertEquals(AlertOutput(false, false), alertOutput(true, false, PhoneRingMode.Normal, false, true))
    }
}
