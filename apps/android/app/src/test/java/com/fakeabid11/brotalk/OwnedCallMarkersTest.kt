package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test

class OwnedCallMarkersTest {
    @Test fun newCallAndAccountCannotOverwriteEarlierFailedCleanup() {
        var saved: String?=null
        val store=OwnedCallMarkers({saved},{saved=it})
        store.add(OwnedCallMarker("a","old"))
        store.add(OwnedCallMarker("a","new"))
        store.add(OwnedCallMarker("b","other"))
        store.remove(OwnedCallMarker("a","new"))
        assertEquals(listOf(OwnedCallMarker("a","old"),OwnedCallMarker("b","other")),store.all())
        assertFalse(saved!!.contains("token"))
    }

    @Test fun repeatSaveIsIdempotentAndRemovalRequiresExactAccountAndId() {
        var saved: String?=null
        val store=OwnedCallMarkers({saved},{saved=it})
        repeat(3){store.add(OwnedCallMarker("a","call"))}
        store.remove(OwnedCallMarker("b","call"))
        assertEquals(listOf(OwnedCallMarker("a","call")),store.all())
        store.remove(OwnedCallMarker("a","call"))
        assertTrue(store.all().isEmpty())
    }
}
