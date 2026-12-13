package com.fakeabid11.brotalk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

internal enum class MicrophoneState { Live, Muting, Muted, Unmuting }

/** All methods run on the call's main dispatcher. Capture stays gated during SDK work. */
internal interface MicrophoneEndpoint {
    fun silence(): Boolean
    suspend fun prepareUnmute(): Boolean
    fun openGate(): Boolean
    fun isLive(): Boolean
}

/** Shared native adapter ordering, injected so source/track/mixer behavior can be tested on the JVM. */
internal class GatedMicrophoneEndpoint(
    private val current: () -> Boolean,
    private val captureMuted: (Boolean) -> Unit,
    private val mixerEnabled: (Boolean) -> Unit,
    private val silenceTracks: () -> Boolean,
    private val enableTrack: suspend () -> Boolean,
    private val trackIsLive: () -> Boolean,
) : MicrophoneEndpoint {
    private var open = false
    override fun silence(): Boolean {
        open = false
        mixerEnabled(false)
        captureMuted(true)
        return silenceTracks()
    }
    override suspend fun prepareUnmute(): Boolean =
        current() && enableTrack() && current() && trackIsLive()

    override fun openGate(): Boolean {
        if (!current() || !trackIsLive()) return false
        mixerEnabled(true)
        captureMuted(false)
        open = true
        return true
    }
    override fun isLive() = current() && open && trackIsLive()
}

internal class MicrophoneController(
    scope: CoroutineScope,
    private val onState: (MicrophoneState) -> Unit,
    private val onError: (String) -> Unit,
    private val onUnsafe: () -> Unit,
) {
    var desiredMuted = false
        private set
    private var endpoint: MicrophoneEndpoint? = null
    private var revision = 0L
    private var closed = false
    private var applying = false
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val worker: Job = scope.launch {
        for (ignored in requests) {
            val current = endpoint ?: continue
            val version = revision
            val mute = desiredMuted
            applying = true
            try {
                if (mute) {
                    if (!silence(current)) continue
                    if (isCurrent(current, version)) onState(MicrophoneState.Muted)
                } else {
                    val prepared = withTimeout(8_000) { current.prepareUnmute() }
                    if (!isCurrent(current, version)) continue
                    check(prepared) { "The microphone did not become ready" }
                    check(current.openGate()) { "The microphone could not be enabled" }
                    onState(MicrophoneState.Live)
                }
            } catch (cancelled: CancellationException) {
                // A deadline is a failed unmute; cancellation of the owning call is not.
                if (cancelled !is kotlinx.coroutines.TimeoutCancellationException) throw cancelled
                if (isCurrent(current, version)) failMuted(current)
            } catch (_: Exception) {
                if (isCurrent(current, version)) failMuted(current)
            } finally {
                applying = false
            }
        }
    }

    fun replace(next: MicrophoneEndpoint?) {
        if (closed) return
        revision++
        val previous = endpoint
        endpoint = null
        if (previous != null && !silence(previous)) return
        if (next != null && !silence(next)) return
        endpoint = next
        onState(if (desiredMuted) MicrophoneState.Muting else MicrophoneState.Unmuting)
        requests.trySend(Unit)
    }

    fun toggle() = request(!desiredMuted)

    fun request(mute: Boolean) {
        if (closed) return
        desiredMuted = mute
        revision++
        onState(if (mute) MicrophoneState.Muting else MicrophoneState.Unmuting)
        val current = endpoint
        if (current != null && !silence(current)) return
        if (current == null && mute) onState(MicrophoneState.Muted)
        requests.trySend(Unit)
    }

    /** SDK publication events can be emitted by our own operation; do not restart that operation. */
    fun refresh(fromTrackEvent: Boolean = false) {
        if (closed || (fromTrackEvent && applying)) return
        // SDK events are asynchronous, so our own publication/unmute event may
        // arrive after applying ends. A healthy live track needs no operation.
        if (fromTrackEvent && !desiredMuted && runCatching { endpoint?.isLive() == true }.getOrDefault(false)) return
        request(desiredMuted)
    }

    private fun isCurrent(current: MicrophoneEndpoint, version: Long) =
        !closed && endpoint === current && revision == version

    private fun silence(current: MicrophoneEndpoint): Boolean {
        val safe = runCatching { current.silence() }.getOrDefault(false)
        if (!safe && !closed) {
            close()
            onUnsafe()
        }
        return safe
    }

    private fun failMuted(current: MicrophoneEndpoint) {
        desiredMuted = true
        revision++
        if (silence(current)) {
            onState(MicrophoneState.Muted)
            onError("Could not unmute. Your microphone is still muted. Tap Unmute to retry.")
        }
    }

    fun close() {
        if (closed) return
        closed = true
        revision++
        endpoint?.let { runCatching { it.silence() } }
        endpoint = null
        requests.close()
        worker.cancel()
    }
}
