package com.fakeabid11.brotalk

import io.livekit.android.audio.AudioBufferCallback
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NoiseSuppressionTest {
    private class FakeDenoiser : MicrophoneDenoiser {
        var calls = 0
        var resets = 0
        var closes = 0
        var fail = false
        var duringProcess: (() -> Unit)? = null
        override fun process(buffer: ByteBuffer, bytesRead: Int): Boolean {
            calls++
            duringProcess?.invoke()
            if (fail) return false
            for (offset in 0 until bytesRead step 2) buffer.putShort(offset, 100)
            return true
        }
        override fun reset() { resets++ }
        override fun close() { closes++ }
    }
    private fun pcm(value: Short = 1000, size: Int = 960) =
        ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (offset in 0 until size step 2) putShort(offset, value)
        }
    private fun callback(block: (ByteBuffer) -> Unit) = object : AudioBufferCallback {
        override fun onBuffer(buffer: ByteBuffer, audioFormat: Int, channelCount: Int,
                              sampleRate: Int, bytesRead: Int, captureTimeNs: Long): Long {
            block(buffer)
            return 42L
        }
    }
    private fun process(filter: AudioBufferCallback, buffer: ByteBuffer) =
        filter.onBuffer(buffer, 2, 1, 48_000, buffer.capacity(), 17L)

    @Test fun captureRemainsGatedUntilDenoiserIsReady() {
        val dsp = FakeDenoiser()
        val earlyFrame = pcm()
        lateinit var filter: MicrophoneNoiseSuppression
        filter = MicrophoneNoiseSuppression(true, createDenoiser = {
            // Simulate a recorder frame observing the gate before creation completes.
            process(filter, earlyFrame)
            dsp
        })
        filter.setCaptureOpen(true)
        assertEquals(0, dsp.calls)
        for (index in 0 until earlyFrame.capacity()) assertEquals(0, earlyFrame.get(index).toInt())
        assertEquals(NoiseSuppressionStatus.Starting, filter.status)
        process(filter, pcm())
        assertEquals(1, dsp.calls)
        assertEquals(NoiseSuppressionStatus.Active, filter.status)
        filter.close()
    }

    @Test fun muteDuringDenoiserPreparationCancelsPendingOpen() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val dsp = FakeDenoiser()
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = {
            entered.countDown()
            assertTrue(release.await(2, TimeUnit.SECONDS))
            dsp
        })
        var openFailure: Throwable? = null
        val opener = Thread { try { filter.setCaptureOpen(true) } catch (error: Throwable) { openFailure = error } }
        opener.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val muter = Thread { filter.setCaptureOpen(false) }
        muter.start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (muter.state != Thread.State.BLOCKED && muter.isAlive && System.nanoTime() < deadline) Thread.yield()
        val closedGate = muter.state == Thread.State.BLOCKED
        release.countDown()
        opener.join(2000)
        muter.join(2000)
        assertFalse(opener.isAlive)
        assertFalse(muter.isAlive)
        assertTrue("Mute must close the capture gate before waiting for preparation", closedGate)
        assertNull(openFailure)
        val buffer = pcm()
        process(filter, buffer)
        assertEquals(0, dsp.calls)
        assertTrue(dsp.resets > 0)
        for (index in 0 until buffer.capacity()) assertEquals(0, buffer.get(index).toInt())
        filter.close()
    }

    @Test fun filtersMicrophoneBeforeMixingAndPreservesTimestamp() {
        val dsp = FakeDenoiser()
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = { dsp })
        filter.setCaptureOpen(true)
        filter.mixer = callback { buffer ->
            assertEquals(100, buffer.getShort(0).toInt())
            buffer.putShort(0, 300)
        }
        val buffer = pcm().apply { position(20) }
        assertEquals(42L, process(filter, buffer))
        assertEquals(300, buffer.getShort(0).toInt())
        assertEquals(20, buffer.position())
        assertEquals(NoiseSuppressionStatus.Active, filter.status)
        assertEquals(1, dsp.calls)
        filter.close()
    }

    @Test fun disablingAiBypassesDspButKeepsSharedAudio() {
        val dsp = FakeDenoiser()
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = { dsp })
        filter.setCaptureOpen(true)
        process(filter, pcm())
        filter.setEnabled(false)
        filter.mixer = callback { it.putShort(0, 3200) }
        val buffer = pcm()
        process(filter, buffer)
        assertEquals(1, dsp.calls)
        assertEquals(1, dsp.closes)
        assertEquals(1000, buffer.getShort(2).toInt())
        assertEquals(3200, buffer.getShort(0).toInt())
        assertEquals(NoiseSuppressionStatus.Disabled, filter.status)
        filter.close()
        assertEquals(1, dsp.closes)
    }

    @Test fun failedNativeLoadingFallsBackWithoutClaimingAi() {
        var creations = 0
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = {
            creations++
            throw UnsatisfiedLinkError("unavailable")
        })
        filter.setCaptureOpen(true)
        val buffer = pcm()
        repeat(3) { process(filter, buffer) }
        assertEquals(1, creations)
        assertEquals(1000, buffer.getShort(0).toInt())
        assertEquals(NoiseSuppressionStatus.Basic, filter.status)
        filter.close()
    }

    @Test fun unsupportedCaptureAndDspFailureRetainBasicMicrophone() {
        for (unsupported in listOf(true, false)) {
            val dsp = FakeDenoiser().apply { fail = true }
            val filter = MicrophoneNoiseSuppression(true, createDenoiser = { dsp })
            filter.setCaptureOpen(true)
            val buffer = pcm()
            filter.onBuffer(buffer, 2, if (unsupported) 2 else 1, 48_000, 960, 17)
            assertEquals(if (unsupported) 0 else 1, dsp.calls)
            assertEquals(1, dsp.closes)
            assertEquals(1000, buffer.getShort(0).toInt())
            assertEquals(NoiseSuppressionStatus.Basic, filter.status)
            filter.close()
        }
    }

    @Test fun muteSilencesDspHistoryAndMixer() {
        val dsp = FakeDenoiser()
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = { dsp })
        filter.setCaptureOpen(true)
        process(filter, pcm())
        filter.mixer = callback { fail("Muted mixer must not run") }
        filter.setCaptureOpen(false)
        val buffer = pcm()
        process(filter, buffer)
        assertEquals(1, dsp.calls)
        assertTrue(dsp.resets > 0)
        for (index in 0 until buffer.capacity()) assertEquals(0, buffer.get(index).toInt())
        filter.close()
    }

    @Test fun partialCaptureIsSilencedRatherThanSendingStaleBufferBytes() {
        val dsp = FakeDenoiser()
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = { dsp })
        filter.setCaptureOpen(true)
        filter.mixer = callback { fail("Partial buffers must not be mixed") }
        val buffer = pcm()
        filter.onBuffer(buffer, 2, 1, 48_000, 400, 17L)
        for (index in 0 until buffer.capacity()) assertEquals(0, buffer.get(index).toInt())
        assertEquals(0, dsp.calls)
        filter.close()
    }

    @Test fun oldTransportCallbacksCannotFilterOrMixCurrentAudio() {
        val dsps = mutableListOf<FakeDenoiser>()
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = { FakeDenoiser().also(dsps::add) })
        filter.setCaptureOpen(true)
        val oldCallback = filter.newCallback()
        process(oldCallback, pcm())
        filter.reset()
        assertEquals(1, dsps[0].closes)
        filter.setCaptureOpen(true)
        val currentCallback = filter.newCallback()
        filter.mixer = callback { it.putShort(0, 300) }
        val oldBuffer = pcm()
        process(oldCallback, oldBuffer)
        assertEquals(0, oldBuffer.getShort(0).toInt())
        assertEquals(0, dsps[1].calls)
        val currentBuffer = pcm()
        process(currentCallback, currentBuffer)
        assertEquals(1, dsps[1].calls)
        assertEquals(300, currentBuffer.getShort(0).toInt())
        filter.close()
    }

    @Test fun closingDuringProcessingSilencesFrameAndReleasesAfterCallback() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val dsp = FakeDenoiser().apply { duringProcess = {
            entered.countDown()
            assertTrue(release.await(2, TimeUnit.SECONDS))
            assertEquals(0, closes)
        } }
        val filter = MicrophoneNoiseSuppression(true, createDenoiser = { dsp })
        filter.setCaptureOpen(true)
        filter.mixer = callback { fail("Closing must block shared audio") }
        val buffer = pcm()
        var frameFailure: Throwable? = null
        val frame = Thread { try { process(filter, buffer) } catch (error: Throwable) { frameFailure = error } }
        frame.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val closer = Thread { closing.countDown(); filter.close() }
        closer.start()
        assertTrue(closing.await(2, TimeUnit.SECONDS))
        // Wait until close() has closed the volatile gate before releasing native work.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (closer.state != Thread.State.BLOCKED && closer.isAlive && System.nanoTime() < deadline) Thread.yield()
        val closedGate = closer.state == Thread.State.BLOCKED
        release.countDown()
        frame.join(2000)
        closer.join(2000)
        assertFalse(frame.isAlive)
        assertFalse(closer.isAlive)
        assertTrue("Close must close the capture gate before waiting for the DSP", closedGate)
        assertNull(frameFailure)
        assertEquals(1, dsp.closes)
        for (index in 0 until buffer.capacity()) assertEquals(0, buffer.get(index).toInt())
        filter.close()
        assertEquals(1, dsp.closes)
    }
}
