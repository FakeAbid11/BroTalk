package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test

class CallNotificationTest {
    @Test fun micActionsAreExplicitAndHiddenDuringTransitions() {
        assertEquals("MUTE", MicrophoneState.Live.notificationAction())
        assertEquals("UNMUTE", MicrophoneState.Muted.notificationAction())
        assertNull(MicrophoneState.Muting.notificationAction())
        assertNull(MicrophoneState.Unmuting.notificationAction())
    }
}
