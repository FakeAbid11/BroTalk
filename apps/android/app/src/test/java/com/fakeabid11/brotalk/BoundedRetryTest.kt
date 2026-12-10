package com.fakeabid11.brotalk

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BoundedRetryTest {
    @Test fun transientFailureGetsExactlyThreeAttemptsAndStatedDelays() = runTest {
        val times = mutableListOf<Long>()
        val error = runCatching { boundedRetry<Unit>(3, 30_000, longArrayOf(1_000, 3_000)) {
            times += testScheduler.currentTime
            throw IllegalStateException("offline")
        } }.exceptionOrNull()
        assertEquals("offline", error?.message)
        assertEquals(listOf(0L, 1_000L, 4_000L), times)
    }

    @Test fun overallDeadlineIncludesHungAttemptAndDelays() = runTest {
        var attempts = 0
        val result = runCatching { boundedRetry<Unit>(3, 30_000, longArrayOf(1_000, 3_000)) { attempts++;awaitCancellation() } }
        assertTrue(result.exceptionOrNull() is TimeoutCancellationException)
        assertEquals(30_000L, testScheduler.currentTime)
        assertEquals(1, attempts)
    }

    @Test fun permissionFailureIsTerminalAndNeverBacksOff() = runTest {
        var attempts = 0
        val error = runCatching { boundedRetry<Unit>(3, 30_000, longArrayOf(1_000, 3_000), { it !is SecurityException }) {
            attempts++;throw SecurityException("permission revoked")
        } }.exceptionOrNull()
        assertTrue(error is SecurityException)
        assertEquals(1, attempts)
        assertEquals(0L, testScheduler.currentTime)
    }
}
