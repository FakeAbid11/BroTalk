package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class CallPolicyTest {
    private val now=Instant.parse("2026-12-08T06:00:00Z").toEpochMilli()
    @Test fun delayedNotificationsCannotRingAnExpiredCall() {
        assertTrue(CallPolicy.canRing("ringing","2026-12-08T05:59:20Z",now))
        assertFalse(CallPolicy.canRing("ringing","2026-12-08T05:59:00Z",now))
        assertFalse(CallPolicy.canRing("ended","2026-12-08T06:00:00Z",now))
    }
    @Test fun clockSkewAndInvalidTimestampsFailSafely() {
        assertTrue(CallPolicy.canRing("ringing","2026-12-08T06:00:03Z",now))
        assertFalse(CallPolicy.canRing("ringing","2026-12-08T06:01:00Z",now))
        assertFalse(CallPolicy.canRing("ringing","invalid",now))
    }
}
