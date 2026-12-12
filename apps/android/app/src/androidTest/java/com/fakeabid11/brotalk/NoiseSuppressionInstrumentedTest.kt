package com.fakeabid11.brotalk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/** Executes the APK's real native DSP; it does not open the microphone. */
@RunWith(AndroidJUnit4::class)
class NoiseSuppressionInstrumentedTest {
    private fun frame() = ByteBuffer.allocateDirect(960).order(ByteOrder.LITTLE_ENDIAN)

    @Test fun nativeSilenceRemainsSilentAndCloseIsIdempotent() {
        val denoiser = NativeMicrophoneDenoiser()
        val buffer = frame()
        repeat(10) {
            assertTrue(denoiser.process(buffer, 960))
            for (index in 0 until 960) assertEquals(0, buffer.get(index).toInt())
        }
        denoiser.close()
        denoiser.close()
        assertFalse(denoiser.process(buffer, 960))
    }

    @Test fun nativeRejectsInvalidBuffersWithoutOverwritingThem() {
        val denoiser = NativeMicrophoneDenoiser()
        try {
            val buffer = frame().apply { putShort(0, 1234) }
            assertFalse(denoiser.process(buffer, 958))
            assertEquals(1234, buffer.getShort(0).toInt())
            assertFalse(denoiser.process(ByteBuffer.allocateDirect(16), 960))
            assertFalse(denoiser.process(ByteBuffer.allocate(960), 960))
        } finally { denoiser.close() }
    }

    @Test fun nativeResetRemovesPreviousSpeechHistory() {
        val first = NativeMicrophoneDenoiser()
        val fresh = NativeMicrophoneDenoiser()
        val buffer = frame()
        val comparison = frame()
        try {
            repeat(20) {
                for (offset in 0 until 960 step 2) buffer.putShort(offset, if (offset % 4 == 0) 12000 else -9000)
                assertTrue(first.process(buffer, 960))
            }
            first.reset()
            repeat(5) { iteration ->
                for (offset in 0 until 960 step 2) {
                    val sample = ((offset * 29 + iteration * 137) % 4000 - 2000).toShort()
                    buffer.putShort(offset, sample)
                    comparison.putShort(offset, sample)
                }
                assertTrue(first.process(buffer, 960))
                assertTrue(fresh.process(comparison, 960))
                for (offset in 0 until 960) assertEquals(comparison.get(offset), buffer.get(offset))
            }
        } finally { first.close(); fresh.close() }
    }

    @Test fun nativeAttenuatesDeterministicStationaryNoise() {
        val denoiser = NativeMicrophoneDenoiser()
        val buffer = frame()
        val random = Random(1234)
        var inputEnergy = 0.0
        var outputEnergy = 0.0
        try {
            repeat(120) { iteration ->
                for (offset in 0 until 960 step 2) {
                    val sample = random.nextInt(-2000, 2001).toShort()
                    buffer.putShort(offset, sample)
                    if (iteration >= 20) inputEnergy += sample.toDouble() * sample
                }
                assertTrue(denoiser.process(buffer, 960))
                if (iteration >= 20) for (offset in 0 until 960 step 2) {
                    val sample = buffer.getShort(offset).toDouble()
                    outputEnergy += sample * sample
                }
            }
            assertTrue("RNNoise must reduce steady background noise after warmup", outputEnergy < inputEnergy * .90)
        } finally { denoiser.close() }
    }
}
