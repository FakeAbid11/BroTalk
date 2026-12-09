package com.fakeabid11.brotalk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundSyncTest {
    @Test fun pollingDiscoversIncomingCallAndAcceptanceWithoutLiveEvents() = runTest {
        var remote = "none"
        var displayed = "none"
        var mediaStarts = 0
        val fetchedAt = mutableListOf<Long>()
        val sync = ForegroundSync(this, snapshot = {
            fetchedAt += testScheduler.currentTime
            if (displayed != "active" && remote == "active") mediaStarts++
            displayed = remote
        }, messages = {}, onError = { throw AssertionError(it) }, ringing = { displayed == "ringing" })
        try {
            runCurrent()
            remote = "ringing"
            advanceTimeBy(4_999)
            runCurrent()
            assertEquals("none", displayed)
            advanceTimeBy(1)
            runCurrent()
            assertEquals("ringing", displayed)
            remote = "active"
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals("active", displayed)
            assertEquals(1, mediaStarts)
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(listOf(0L, 5_000L, 7_000L, 12_000L), fetchedAt)
            assertEquals(1, mediaStarts)
        } finally { sync.close() }
    }

    @Test fun actionDuringStaleResponseSchedulesOneFollowUpWithoutOverlap() = runTest {
        val releaseFirst = CompletableDeferred<Unit>()
        var remote = "ringing"
        var fetches = 0
        var inFlight = 0
        var maxInFlight = 0
        val displayed = mutableListOf<String>()
        val sync = ForegroundSync(this, snapshot = {
            fetches++
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                val captured = remote
                if (fetches == 1) releaseFirst.await()
                displayed += captured
            } finally { inFlight-- }
        }, messages = {}, onError = { throw AssertionError(it) }, ringing = { true })
        try {
            runCurrent()
            remote = "active"
            repeat(30) { sync.requestSnapshot() }
            runCurrent()
            assertEquals(1, fetches)
            releaseFirst.complete(Unit)
            runCurrent()
            assertEquals(listOf("ringing", "active"), displayed)
            assertEquals(2, fetches)
            assertEquals(1, maxInFlight)
            advanceTimeBy(1_999)
            runCurrent()
            assertEquals(2, fetches)
        } finally { sync.close() }
    }

    @Test fun blockedChatCannotDelayCallUpdatesAndHasItsOwnDeadline() = runTest {
        var snapshots = 0
        var messageAttempts = 0
        var messageCancelled = false
        val failures = mutableListOf<Throwable>()
        val sync = ForegroundSync(this, snapshot = { snapshots++ }, messages = {
            messageAttempts++
            try { awaitCancellation() } finally { messageCancelled = true }
        }, onError = { failures += it }, ringing = { false })
        try {
            runCurrent()
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(2, snapshots)
            assertEquals(1, messageAttempts)
            assertFalse(messageCancelled)
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(3, snapshots)
            assertTrue(messageCancelled)
            assertTrue(failures.single() is TimeoutCancellationException)
        } finally { sync.close() }
    }

    @Test fun timedOutSnapshotRetriesAtNextInterval() = runTest {
        var attempts = 0
        var firstCancelled = false
        val failures = mutableListOf<Throwable>()
        val sync = ForegroundSync(this, snapshot = {
            attempts++
            if (attempts == 1) {
                try { awaitCancellation() } finally { firstCancelled = true }
            }
        }, messages = {}, onError = { failures += it }, ringing = { true })
        try {
            runCurrent()
            advanceTimeBy(10_000)
            runCurrent()
            assertTrue(firstCancelled)
            assertEquals(1, attempts)
            assertTrue(failures.single() is TimeoutCancellationException)
            advanceTimeBy(1_999)
            runCurrent()
            assertEquals(1, attempts)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(2, attempts)
        } finally { sync.close() }
    }

    @Test fun networkFailurePreservesDisplayedCallAndRetryCanObserveAcceptance() = runTest {
        var attempts = 0
        var displayed = "ringing"
        val failures = mutableListOf<Throwable>()
        val sync = ForegroundSync(this, snapshot = {
            attempts++
            if (attempts == 1) throw IllegalStateException("Offline")
            displayed = "active"
        }, messages = {}, onError = { failures += it }, ringing = { displayed == "ringing" })
        try {
            runCurrent()
            assertEquals("ringing", displayed)
            assertEquals("Offline", failures.single().message)
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals("active", displayed)
            assertEquals(2, attempts)
        } finally { sync.close() }
    }

    @Test fun chatFallbackDoesNotRunOnEveryCallPoll() = runTest {
        var snapshots = 0
        var messages = 0
        val sync = ForegroundSync(this, snapshot = { snapshots++ }, messages = { messages++ },
            onError = { throw AssertionError(it) }, ringing = { false })
        try {
            runCurrent()
            advanceTimeBy(59_999)
            runCurrent()
            assertEquals(12, snapshots)
            assertEquals(1, messages)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(2, messages)
            sync.requestMessages()
            runCurrent()
            assertEquals(2, messages)
            advanceTimeBy(250)
            runCurrent()
            assertEquals(3, messages)
            assertEquals(13, snapshots)
        } finally { sync.close() }
    }

    @Test fun messageHintsAreCoalescedAndNeverExceedFourPagesPerSecond() = runTest {
        var messages = 0
        val sync = ForegroundSync(this, snapshot = {}, messages = { messages++ }, onError = { throw AssertionError(it) }, ringing = { false })
        try {
            runCurrent()
            repeat(100) { sync.requestMessages() }
            advanceTimeBy(249)
            runCurrent()
            assertEquals(1, messages)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(2, messages)
            repeat(100) { sync.requestMessages() }
            advanceTimeBy(250)
            runCurrent()
            assertEquals(3, messages)
        } finally { sync.close() }
    }

    @Test fun failedMessagePageBacksOffDespiteContinuousHints() = runTest {
        val times = mutableListOf<Long>()
        val sync = ForegroundSync(this, snapshot = {}, messages = {
            times += testScheduler.currentTime
            throw IllegalStateException("offline")
        }, onError = {}, ringing = { false })
        try {
            runCurrent()
            repeat(100) { sync.requestMessages() }
            advanceTimeBy(999)
            runCurrent()
            assertEquals(listOf(0L), times)
            advanceTimeBy(2_001)
            runCurrent()
            assertEquals(listOf(0L, 1_000L, 3_000L), times)
        } finally { sync.close() }
    }

    @Test fun lifecycleCancellationCancelsBothRequestsAndNeverRetries() = runTest {
        val lifecycle = Job(coroutineContext[Job])
        val foreground = CoroutineScope(coroutineContext + lifecycle)
        var started = 0
        var cancelled = 0
        val failures = mutableListOf<Throwable>()
        val fetch: suspend () -> Unit = {
            started++
            try { awaitCancellation() } finally { cancelled++ }
        }
        val sync = ForegroundSync(foreground, fetch, fetch, { failures += it }, { true })
        runCurrent()
        assertEquals(2, started)
        lifecycle.cancel()
        runCurrent()
        assertEquals(2, cancelled)
        sync.requestSnapshot()
        sync.requestMessages()
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(2, started)
        assertTrue(failures.isEmpty())
        sync.close()
    }
}
