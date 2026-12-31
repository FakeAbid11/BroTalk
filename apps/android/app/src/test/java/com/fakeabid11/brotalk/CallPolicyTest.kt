package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class CallPolicyTest {
    @Test fun negotiatedSectionsKeepCameraAndScreenSeparateFromUnassociatedSenders() {
        assertEquals(listOf(2,4,0,3),CallPolicy.negotiatedMediaIndices(listOf("2",null,"0","3","1")))
    }
    @Test fun incompleteOrAmbiguousOffersCannotBindTheWrongCamera() {
        for(mids in listOf(listOf("0","1",null,"3"),listOf("0","1","1","2","3"))) {
            assertThrows(IllegalArgumentException::class.java) { CallPolicy.negotiatedMediaIndices(mids) }
        }
    }

    @Test fun screenQualityPreservesOrientationWithoutUpscaling() {
        assertEquals(Pair(720,1600),CallPolicy.captureDimensions(1080,2400,720))
        assertEquals(Pair(1600,720),CallPolicy.captureDimensions(2400,1080,720))
        assertEquals(Pair(1080,2400),CallPolicy.captureDimensions(1080,2400,1440))
        assertEquals(Pair(1080,2400),CallPolicy.captureDimensions(1080,2400,0))
    }

    private val now=Instant.parse("2026-12-08T06:00:00Z").toEpochMilli()
    @Test fun outgoingRingingHasABoundedOfflineLifetime() {
        assertEquals(5000L, CallPolicy.ringingRemaining("2026-12-08T05:59:20Z", now))
        assertEquals(0L, CallPolicy.ringingRemaining("2026-12-08T05:59:00Z", now))
        assertEquals(45000L, CallPolicy.ringingRemaining("2026-12-08T06:01:00Z", now))
        assertEquals(45000L, CallPolicy.ringingRemaining("invalid", now))
    }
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
