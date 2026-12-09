package com.fakeabid11.brotalk

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallStartupTest {
    @Test fun failedInitialSignalFallsBackAfterPeerWasCreated() = runTest {
        var created = false
        var fallback = 0
        establishCallTransport(false, {true}, {
            created=true
            throw IllegalStateException("Initial offer send failed")
        }, { assertTrue(created);fallback++ }, {throw AssertionError(it)})
        assertEquals(1,fallback)
    }

    @Test fun stuckSdpCallbackHasStartupDeadline() = runTest {
        var fallback=0
        establishCallTransport(false,{true},{awaitCancellation()},{fallback++},{throw AssertionError(it)})
        assertEquals(1,fallback)
        assertEquals(12_000L,testScheduler.currentTime)
    }

    @Test fun revokedSessionTerminatesWithoutTryingAnotherTransport() = runTest {
        var ended=0
        establishCallTransport(false,{false},{throw CancellationException("session")},{fail("Unexpected fallback")},{ended++})
        assertEquals(1,ended)
    }
}
