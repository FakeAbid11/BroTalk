package com.fakeabid11.brotalk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ScreenShareControllerTest {
    private val events = mutableListOf<Boolean>()
    private var failRelease = false
    private var failAnnouncement = false
    private var releases = 0
    private val controller = ScreenShareController(
        release = { releases++; check(!failRelease) },
        announce = { events += it; check(!it || !failAnnouncement) },
    )

    private suspend fun begin(): ScreenShare {
        val id = controller.choose(720, 60, true)!!
        controller.start(id, { null }) {}
        return requireNotNull(controller.active)
    }

    @Test fun failedAnnouncementAndFailedCleanupKeepStopAvailableUntilRetrySucceeds() = runTest {
        failAnnouncement = true
        failRelease = true
        val active = begin()
        assertTrue(controller.stopUnconfirmed)
        assertFalse(controller.busy)
        assertTrue(controller.error.contains("Stop sharing"))
        assertEquals(listOf(true), events)
        failRelease = false
        controller.stop(active)
        assertNull(controller.active)
        assertFalse(controller.stopUnconfirmed)
        assertEquals("", controller.error)
        assertEquals(listOf(true, false), events)
    }

    @Test fun failedReplacementCleanupDoesNotStartTheNewProjectionOrHideTheOldOne() = runTest {
        val old = begin()
        failRelease = true
        controller.start(controller.choose(1080, 30, false)!!, { null }) { fail() }
        assertSame(old, controller.active)
        assertTrue(controller.stopUnconfirmed)
        controller.stop(old)
        assertSame(old, controller.active)
        assertEquals(listOf(true), events)
        failRelease = false
        controller.stop(old)
        assertNull(controller.active)
        assertEquals(listOf(true, false), events)
    }

    @Test fun partialReplacementKeepsTheNewStopActionWhenCleanupFails() = runTest {
        val old = begin()
        lateinit var partial: ScreenShare
        controller.start(controller.choose(0, 30, false)!!, { null }) {
            partial = it
            failRelease = true
            error("Device audio failed after video was published")
        }
        controller.stop(old)
        assertSame(partial, controller.active)
        assertTrue(controller.stopUnconfirmed)
        assertFalse(controller.busy)
        failRelease = false
        controller.stop(partial)
        assertNull(controller.active)
        assertEquals("", controller.error)
        assertEquals(listOf(true, false), events)
    }

    @Test fun cancelKeepsTheOldShareAndReplacementReusesSettingsButHasItsOwnIdentity() = runTest {
        val old = begin()
        controller.cancel(controller.choose(0, 30, false)!!)
        assertSame(old, controller.active)
        assertFalse(controller.busy)
        val selection = controller.choose(1080, 30, false)!!
        assertNull(controller.choose(720, 30, false))
        controller.start(selection, { null }) { next ->
            assertEquals(720, next.width)
            assertEquals(60, next.fps)
            assertTrue(next.deviceAudio)
        }
        val replacement = controller.active
        assertNotNull(replacement)
        assertNotSame(old, replacement)
        controller.start(selection, { null }) { fail() }
        controller.stop(old)
        assertSame(replacement, controller.active)
        assertEquals(1, releases)
        assertEquals(listOf(true), events)
    }

    @Test fun expiredPickerCannotReplaceNewerRequestOrReopenStoppedShare() = runTest {
        val old = begin()
        val expired = controller.choose(1080, 30, true)!!
        controller.stop(old)
        assertFalse(controller.busy)
        assertTrue(controller.error.contains("expired"))
        val next = controller.choose(0, 30, false)!!
        controller.start(expired, { null }) { fail() }
        controller.cancel(expired)
        assertTrue(controller.busy)
        controller.start(next, { null }) {}
        assertEquals("", controller.error)
        assertEquals(0, controller.active?.width)
    }

    @Test fun reconnectDiscardsPickerAndLatePublicationWithoutTouchingNewTransport() = runTest {
        val expired = controller.choose(720, 60, true)!!
        controller.reset(reconnecting = true)
        controller.start(expired, { null }) { fail() }
        assertFalse(controller.busy)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val job = launch {
            controller.start(controller.choose(720, 60, true)!!, { null }) {
                started.complete(Unit)
                finish.await()
                error("Obsolete publication")
            }
        }
        started.await()
        controller.reset(reconnecting = true)
        finish.complete(Unit)
        job.join()
        assertEquals(0, releases)
        assertTrue(events.isEmpty())
        assertFalse(controller.busy)
        assertNull(controller.active)
        assertTrue(controller.error.contains("Choose a screen again"))
        begin()
        assertEquals("", controller.error)
    }

    @Test fun startupFailureClearsOnRetryAndCancellationPropagates() = runTest {
        controller.start(controller.choose(0, 30, false)!!, { null }) { error("Capture failed") }
        assertNull(controller.active)
        assertTrue(controller.error.contains("Choose a screen again"))
        begin()
        assertEquals("", controller.error)
        try {
            controller.start(controller.choose(0, 30, false)!!, { null }) { throw CancellationException() }
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            assertFalse(controller.busy)
            assertNull(controller.active)
        }
    }
}
