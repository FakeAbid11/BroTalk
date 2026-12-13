package com.fakeabid11.brotalk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MicrophoneControllerTest {
    private class Endpoint : MicrophoneEndpoint {
        var gated = false
        var trackEnabled = true
        var mixerAttached = true
        var canSilence = true
        var canPrepare = true
        var canOpen = true
        var preparation: CompletableDeferred<Unit>? = null
        var preparations = 0
        var openings = 0
        var throwOnPrepare = false
        var publicationExists = true
        val operations = mutableListOf<String>()
        val transmitting get() = trackEnabled && (!gated || mixerAttached)
        private val adapter = GatedMicrophoneEndpoint(
            current = { true },
            captureMuted = { muted ->
                operations += "capture:$muted"
                if (!muted) {
                    assertTrue("Filter callback must be enabled before microphone capture opens", mixerAttached)
                    openings++
                    check(canOpen) { "Native capture gate failed" }
                }
                gated = muted
            },
            mixerEnabled = { enabled -> operations += "mixer:$enabled"; mixerAttached=enabled },
            silenceTracks = {
                operations += "track:false"
                if (canSilence) trackEnabled=false
                !trackEnabled
            },
            enableTrack = {
                preparations++
                preparation?.await()
                if (throwOnPrepare) error("SDK publication failed")
                operations += "track:true"
                trackEnabled=canPrepare
                canPrepare
            },
            trackIsLive = { publicationExists && trackEnabled },
        )
        override fun silence() = adapter.silence()
        override suspend fun prepareUnmute() = adapter.prepareUnmute()
        override fun openGate() = adapter.openGate()
        override fun isLive() = adapter.isLive()
    }

    @Test fun normalMuteClosesCaptureAndMixerBeforeReportingMutedAndUnmuteRestoresAudio() = runTest {
        val states = mutableListOf<MicrophoneState>()
        val endpoint = Endpoint()
        val control = MicrophoneController(this, states::add, { fail(it) }, { fail("Unsafe") })
        try {
            control.replace(endpoint)
            assertFalse(endpoint.transmitting)
            runCurrent()
            assertTrue(endpoint.transmitting)
            assertEquals(MicrophoneState.Live, states.last())
            control.request(true)
            assertFalse(endpoint.transmitting)
            assertEquals(listOf("mixer:false", "capture:true", "track:false"), endpoint.operations.takeLast(3))
            assertEquals(MicrophoneState.Muting, states.last())
            runCurrent()
            assertEquals(MicrophoneState.Muted, states.last())
            control.request(false)
            assertFalse(endpoint.transmitting)
            runCurrent()
            assertTrue(endpoint.transmitting)
            assertEquals(listOf("track:true", "mixer:true", "capture:false"), endpoint.operations.takeLast(3))
            assertEquals(MicrophoneState.Live, states.last())
        } finally { control.close() }
    }

    @Test fun muteDuringPendingUnmuteCannotOpenTheGateWhenSdkEventuallyEnablesTheTrack() = runTest {
        val states = mutableListOf<MicrophoneState>()
        val endpoint = Endpoint().apply { preparation = CompletableDeferred() }
        val control = MicrophoneController(this, states::add, { fail(it) }, { fail("Unsafe") })
        try {
            control.replace(endpoint)
            runCurrent()
            control.request(true)
            endpoint.preparation!!.complete(Unit)
            runCurrent()
            assertFalse(endpoint.transmitting)
            assertFalse(endpoint.trackEnabled)
            assertEquals(0, endpoint.openings)
            assertEquals(MicrophoneState.Muted, states.last())
        } finally { control.close() }
    }

    @Test fun aStaleTimeoutDoesNotKillTheWorkerOrLoseTheNewMuteRequest() = runTest {
        val states = mutableListOf<MicrophoneState>()
        val endpoint = Endpoint().apply { preparation = CompletableDeferred() }
        val control = MicrophoneController(this, states::add, { fail(it) }, { fail("Unsafe") })
        try {
            control.replace(endpoint)
            runCurrent()
            control.request(true)
            advanceTimeBy(8_000)
            runCurrent()
            assertEquals(MicrophoneState.Muted, states.last())
            assertFalse(endpoint.transmitting)
            endpoint.preparation = null
            control.request(false)
            runCurrent()
            assertEquals(MicrophoneState.Live, states.last())
            assertTrue(endpoint.transmitting)
        } finally { control.close() }
    }

    @Test fun replacementKeepsMuteAndLateOldPreparationCannotEnableEitherConnection() = runTest {
        val states = mutableListOf<MicrophoneState>()
        val first = Endpoint().apply { preparation = CompletableDeferred() }
        val replacement = Endpoint()
        val control = MicrophoneController(this, states::add, { fail(it) }, { fail("Unsafe") })
        try {
            control.replace(first)
            runCurrent()
            control.request(true)
            control.replace(replacement)
            first.preparation!!.complete(Unit)
            runCurrent()
            assertFalse(first.transmitting)
            assertFalse(replacement.transmitting)
            assertEquals(0, first.openings)
            assertEquals(0, replacement.openings)
            assertEquals(MicrophoneState.Muted, states.last())
        } finally { control.close() }
    }

    @Test fun reconnectAndUnexpectedTrackEnableReapplyMuteWithoutOpeningCapture() = runTest {
        val endpoint = Endpoint()
        val control = MicrophoneController(this, {}, { fail(it) }, { fail("Unsafe") })
        try {
            control.request(true)
            control.replace(endpoint)
            runCurrent()
            endpoint.trackEnabled = true
            control.refresh(fromTrackEvent = true)
            assertFalse(endpoint.transmitting)
            runCurrent()
            assertFalse(endpoint.trackEnabled)
            control.replace(null)
            control.replace(endpoint)
            runCurrent()
            assertFalse(endpoint.transmitting)
            assertEquals(0, endpoint.openings)
        } finally { control.close() }
    }

    @Test fun delayedOwnPublicationEventsDoNotStartAMuteUnmuteLoop() = runTest {
        val endpoint = Endpoint()
        val control = MicrophoneController(this, {}, { fail(it) }, { fail("Unsafe") })
        try {
            control.replace(endpoint)
            runCurrent()
            repeat(3) {
                control.refresh(fromTrackEvent = true)
                runCurrent()
                assertTrue(endpoint.transmitting)
            }
            assertEquals(1, endpoint.preparations)
            assertEquals(1, endpoint.openings)
        } finally { control.close() }
    }

    @Test fun aSuccessfulSdkResultWithoutALivePublicationCannotOpenCapture() = runTest {
        val endpoint = Endpoint().apply { publicationExists=false }
        val states = mutableListOf<MicrophoneState>()
        val errors = mutableListOf<String>()
        val control = MicrophoneController(this, states::add, errors::add, { fail("Unsafe") })
        try {
            control.replace(endpoint)
            runCurrent()
            assertFalse(endpoint.transmitting)
            assertEquals(0, endpoint.openings)
            assertEquals(MicrophoneState.Muted, states.last())
            assertEquals(1, errors.size)
        } finally { control.close() }
    }

    @Test fun losingPublicationDuringReconnectStillClosesRetainedTrackAndMixer() = runTest {
        val endpoint = Endpoint()
        val control = MicrophoneController(this, {}, { fail(it) }, { fail("Unsafe") })
        try {
            control.replace(endpoint)
            runCurrent()
            assertTrue(endpoint.mixerAttached)
            endpoint.publicationExists = false
            control.replace(null)
            assertFalse(endpoint.trackEnabled)
            assertFalse(endpoint.mixerAttached)
            assertFalse(endpoint.transmitting)
            endpoint.publicationExists = true
            control.replace(endpoint)
            runCurrent()
            assertTrue(endpoint.transmitting)
        } finally { control.close() }
    }

    @Test fun failedOrTimedOutUnmuteRemainsMutedAndCanBeRetried() = runTest {
        for (failure in listOf("false", "throw", "timeout", "gate")) {
            val states = mutableListOf<MicrophoneState>()
            val errors = mutableListOf<String>()
            val endpoint = Endpoint().apply {
                canPrepare = failure != "false"
                throwOnPrepare = failure == "throw"
                canOpen = failure != "gate"
                if (failure == "timeout") preparation = CompletableDeferred()
            }
            val control = MicrophoneController(this, states::add, errors::add, { fail("Unsafe") })
            try {
                control.replace(endpoint)
                runCurrent()
                if (failure == "timeout") { advanceTimeBy(8_000); runCurrent() }
                assertEquals(MicrophoneState.Muted, states.last())
                assertFalse(endpoint.transmitting)
                assertTrue(control.desiredMuted)
                assertEquals(1, errors.size)
                endpoint.canPrepare = true
                endpoint.throwOnPrepare = false
                endpoint.canOpen = true
                endpoint.preparation = null
                control.toggle()
                runCurrent()
                assertEquals(MicrophoneState.Live, states.last())
            } finally { control.close() }
        }
    }

    @Test fun muteFailureRequiresImmediateCallShutdownAndNeverClaimsMuted() = runTest {
        val states = mutableListOf<MicrophoneState>()
        val endpoint = Endpoint()
        var stopped = false
        val control = MicrophoneController(this, states::add, { fail(it) }, { stopped = true })
        try {
            control.replace(endpoint)
            runCurrent()
            endpoint.canSilence = false
            control.request(true)
            assertTrue(stopped)
            assertFalse(endpoint.mixerAttached)
            assertTrue(endpoint.gated)
            assertEquals(MicrophoneState.Muting, states.last())
            control.request(false)
            runCurrent()
            assertEquals(1, endpoint.openings)
        } finally { control.close() }
    }

    @Test fun endingDuringSdkWorkCannotOpenTheMicrophoneLater() = runTest {
        val endpoint = Endpoint().apply { preparation = CompletableDeferred() }
        val control = MicrophoneController(this, {}, { fail(it) }, { fail("Unsafe") })
        control.replace(endpoint)
        runCurrent()
        control.close()
        endpoint.preparation!!.complete(Unit)
        runCurrent()
        assertFalse(endpoint.transmitting)
        assertEquals(0, endpoint.openings)
    }
}
