package com.fakeabid11.brotalk

import android.media.AudioFormat
import io.livekit.android.audio.AudioBufferCallback
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference

internal enum class NoiseSuppressionStatus { Starting, Active, Basic, Disabled }

internal interface MicrophoneDenoiser : AutoCloseable {
    fun process(buffer: ByteBuffer, bytesRead: Int): Boolean
    fun reset()
}

internal object RnNoiseNative {
    init { System.loadLibrary("brotalk_noise") }
    external fun create(): Long
    external fun process(handle: Long, buffer: ByteBuffer, bytesRead: Int): Boolean
    external fun reset(handle: Long)
    external fun destroy(handle: Long)
}

internal class NativeMicrophoneDenoiser : MicrophoneDenoiser {
    private var handle = RnNoiseNative.create().also { check(it != 0L) { "Noise filter unavailable" } }
    override fun process(buffer: ByteBuffer, bytesRead: Int) =
        handle != 0L && RnNoiseNative.process(handle, buffer, bytesRead)
    override fun reset() { if (handle != 0L) RnNoiseNative.reset(handle) }
    override fun close() {
        val old = handle
        handle = 0L
        if (old != 0L) RnNoiseNative.destroy(old)
    }
}

/** One callback owner: filter the microphone, then mix permitted shared audio. */
internal class MicrophoneNoiseSuppression(
    enabled: Boolean,
    private val onStatus: (NoiseSuppressionStatus) -> Unit = {},
    private val createDenoiser: () -> MicrophoneDenoiser = { NativeMicrophoneDenoiser() },
) : AudioBufferCallback, AutoCloseable {
    private val lock = Any()
    private class CaptureGate(val open: Boolean)
    private val captureGate = AtomicReference(CaptureGate(false))
    private val captureOpen get() = captureGate.get().open
    @Volatile private var closed = false
    @Volatile private var enabled = enabled
    @Volatile var mixer: AudioBufferCallback? = null
    private var denoiser: MicrophoneDenoiser? = null
    private var failed = false
    private var generation = 0L
    @Volatile var status = if (enabled) NoiseSuppressionStatus.Starting else NoiseSuppressionStatus.Disabled
        private set

    fun setEnabled(value: Boolean) {
        synchronized(lock) {
            if (closed || enabled == value) return
            enabled = value
            releaseDenoiser()
            failed = false
            publish(if (value) NoiseSuppressionStatus.Starting else NoiseSuppressionStatus.Disabled)
            if (captureOpen) prepareDenoiser()
        }
    }

    fun setCaptureOpen(value: Boolean) {
        // Mute immediately. An open request stays gated until the DSP is ready.
        val request = captureGate.updateAndGet { previous -> CaptureGate(value && previous.open && !closed) }
        synchronized(lock) {
            if (!value || closed) {
                denoiser?.reset()
                if (enabled && !failed) publish(NoiseSuppressionStatus.Starting)
            } else if (captureGate.get() === request) {
                prepareDenoiser()
                // A mute, reset, or close during preparation must cancel this open.
                if (!closed) captureGate.compareAndSet(request, CaptureGate(true))
            }
        }
    }

    /** A different transport must not inherit the previous microphone's speech tail. */
    fun reset() {
        captureGate.set(CaptureGate(false))
        mixer = null
        synchronized(lock) {
            generation++
            releaseDenoiser()
            failed = false
            publish(if (enabled) NoiseSuppressionStatus.Starting else NoiseSuppressionStatus.Disabled)
        }
    }

    /** A callback retained by an old recorder can never process a newer transport. */
    fun newCallback(): AudioBufferCallback {
        val owner = synchronized(lock) { generation }
        return object : AudioBufferCallback {
            override fun onBuffer(buffer: ByteBuffer, audioFormat: Int, channelCount: Int,
                                  sampleRate: Int, bytesRead: Int, captureTimeNs: Long) =
                processFrame(owner, buffer, audioFormat, channelCount, sampleRate, bytesRead, captureTimeNs)
        }
    }

    override fun onBuffer(buffer: ByteBuffer, audioFormat: Int, channelCount: Int,
                          sampleRate: Int, bytesRead: Int, captureTimeNs: Long): Long =
        processFrame(synchronized(lock) { generation }, buffer, audioFormat, channelCount, sampleRate, bytesRead, captureTimeNs)

    private fun processFrame(owner: Long, buffer: ByteBuffer, audioFormat: Int, channelCount: Int,
                             sampleRate: Int, bytesRead: Int, captureTimeNs: Long): Long = synchronized(lock) {
        if (closed || !captureOpen || owner != generation) {
            silence(buffer)
            return@synchronized captureTimeNs
        }
        if (bytesRead != buffer.capacity()) {
            // The ADM reports capacity after this callback; do not send stale buffer bytes.
            silence(buffer)
            return@synchronized captureTimeNs
        }
        if (enabled && !failed) {
            val valid = buffer.isDirect && audioFormat == AudioFormat.ENCODING_PCM_16BIT &&
                channelCount == 1 && sampleRate == 48_000 && bytesRead == 960
            try {
                val processed = valid && denoiser?.process(buffer, bytesRead) == true
                if (processed) publish(NoiseSuppressionStatus.Active) else fallbackToBasic()
            } catch (_: LinkageError) { fallbackToBasic() }
              catch (_: RuntimeException) { fallbackToBasic() }
        }
        // RNNoise never sees device audio. Preserve the screen capturer's timestamp.
        val timestamp = if (captureOpen && !closed) mixer?.onBuffer(buffer, audioFormat,
            channelCount, sampleRate, bytesRead, captureTimeNs) ?: captureTimeNs else captureTimeNs
        // RNNoise has history. Muting must silence its tail and any racing mixer result.
        if (!captureOpen || closed) silence(buffer)
        timestamp
    }

    private fun prepareDenoiser() {
        if (!enabled || failed || closed || denoiser != null) return
        try { denoiser = createDenoiser() }
        catch (_: LinkageError) { fallbackToBasic() }
        catch (_: RuntimeException) { fallbackToBasic() }
    }

    private fun fallbackToBasic() {
        failed = true
        releaseDenoiser()
        publish(NoiseSuppressionStatus.Basic)
    }

    private fun releaseDenoiser() {
        val previous = denoiser
        denoiser = null
        previous?.close()
    }

    private fun publish(next: NoiseSuppressionStatus) {
        if (status == next) return
        status = next
        onStatus(next)
    }

    private fun silence(buffer: ByteBuffer) {
        val limit = buffer.limit()
        buffer.limit(buffer.capacity())
        for (index in 0 until buffer.capacity()) buffer.put(index, 0)
        buffer.limit(limit)
    }

    override fun close() {
        closed = true
        captureGate.set(CaptureGate(false))
        mixer = null
        synchronized(lock) { releaseDenoiser() }
    }
}
