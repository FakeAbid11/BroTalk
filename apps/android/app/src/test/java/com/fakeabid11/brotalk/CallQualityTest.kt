package com.fakeabid11.brotalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallQualityTest {
    private fun pair(id: String, seconds: Double) = RouteStat("candidate-pair", id,
        mapOf("state" to "succeeded", "nominated" to true, "currentRoundTripTime" to seconds))

    @Test fun activePairWinsOverAnOlderNominatedPair() {
        val transport = RouteStat("transport", "ice", mapOf("selectedCandidatePairId" to "now"))
        assertEquals(43, callPingMs(listOf(pair("old", .42), transport, pair("now", .0427))))
        assertNull(callPingMs(listOf(pair("old", .42), transport)))
        assertEquals(0, callPingMs(listOf(pair("direct", 0.0))))
    }

    @Test fun invalidAndMissingReadingsAreNotGuessed() {
        assertNull(callPingMs(emptyList()))
        assertNull(callPingMs(listOf(pair("old", Double.NaN))))
        assertNull(callPingMs(listOf(pair("old", -0.5))))
        val audio = RouteStat("remote-inbound-rtp", "audio", mapOf("kind" to "audio", "roundTripTime" to .20))
        assertEquals(200, callPingMs(listOf(audio)))
        assertNull(callQuality(emptyList()))
        assertEquals("Good · 99 ms", CallQuality(99, 0.0).label)
        assertEquals("Fair · 151 ms", CallQuality(151, 0.0).label)
        assertEquals("Poor · 301 ms", CallQuality(301, 0.0).label)
        val lossy = audio.copy(fields = audio.fields + ("fractionLost" to .06))
        assertEquals("Poor · 41 ms", callQuality(listOf(pair("active", .041), lossy))?.label)
    }
}
