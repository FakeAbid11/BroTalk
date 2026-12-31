package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test

class CallNotificationTest {
    @Test fun sharingRetainsTheLiveMicStateAndStopWarningTakesPriority() {
        val state = CallNotificationState(CallSession("actor", 1), "id", "active", MicrophoneState.Muted, true, false)
        assertEquals("Microphone muted · Sharing your screen", state.description())
        assertEquals("Microphone on · Sharing your screen", state.copy(microphone = MicrophoneState.Live).description())
        assertEquals("Your screen may still be visible", state.copy(stopUnconfirmed = true).description())
    }

    @Test fun micActionsAreExplicitAndHiddenDuringTransitions() {
        assertEquals("MUTE", MicrophoneState.Live.notificationAction())
        assertEquals("UNMUTE", MicrophoneState.Muted.notificationAction())
        assertNull(MicrophoneState.Muting.notificationAction())
        assertNull(MicrophoneState.Unmuting.notificationAction())
    }
}
