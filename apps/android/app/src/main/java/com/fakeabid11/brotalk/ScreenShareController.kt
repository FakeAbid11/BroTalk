package com.fakeabid11.brotalk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

// Identity distinguishes successive projections with identical settings.
internal class ScreenShare(val width: Int, val fps: Int, val deviceAudio: Boolean)

/** Owned by the call service. Never store a MediaProjection consent Intent here. */
internal class ScreenShareController(
    private val release: suspend () -> Unit,
    private val announce: suspend (Boolean) -> Unit,
) {
    private class Selection(val next: ScreenShare, val replacing: ScreenShare?) {
        val id = UUID.randomUUID().toString()
    }

    private val changes = Mutex()
    private var generation = 0
    private var pending by mutableStateOf<Selection?>(null)
    private var working by mutableStateOf(false)
    val busy get() = pending != null || working
    var active by mutableStateOf<ScreenShare?>(null)
        private set
    var error by mutableStateOf("")
        private set
    var stopUnconfirmed by mutableStateOf(false)
        private set

    fun choose(width: Int, fps: Int, deviceAudio: Boolean): String? {
        if (busy) return null
        val previous = active
        val next = if (previous == null) ScreenShare(width, fps, deviceAudio)
            else ScreenShare(previous.width, previous.fps, previous.deviceAudio)
        val request = Selection(next, previous)
        pending = request
        return request.id
    }

    fun cancel(id: String, message: String? = null) {
        if (pending?.id != id) return
        pending = null
        if (message != null && !stopUnconfirmed) error = message
    }

    // Invalidate outstanding picker results and SDK completions before tearing down
    // this transport. The mutex also prevents overlapping old/new capture operations.
    fun reset(reconnecting: Boolean = false) {
        generation++
        error = when {
            !reconnecting -> ""
            active != null -> "Screen sharing stopped while switching connections. Start sharing again."
            busy -> "The call connection changed. Choose a screen again."
            else -> ""
        }
        pending = null
        active = null
        stopUnconfirmed = false
    }

    suspend fun start(
        id: String,
        checkReady: () -> String?,
        capture: suspend (ScreenShare) -> Unit,
    ): Unit = changes.withLock {
        val request = pending
        if (request == null || request.id != id) return@withLock
        pending = null
        val problem = checkReady()
        if (problem != null || request.replacing !== active) {
            if (!stopUnconfirmed) error = problem ?: "Screen selection expired. Choose a screen again."
            return@withLock
        }
        val version = generation
        working = true
        try {
            // Keep the previous projection through consent. A successful switch
            // preserves the peer's stage without a false/true announcement pair.
            val needsAnnouncement = request.replacing == null || stopUnconfirmed
            if (request.replacing != null && !releaseCapture(request.replacing, version)) return@withLock
            try {
                capture(request.next)
                if (version != generation) return@withLock
                active = request.next
                if (needsAnnouncement) announce(true)
                if (version == generation) error = ""
            } catch (failure: Exception) {
                // Publishing can partially succeed even if capture or signaling throws.
                withContext<Unit>(NonCancellable) {
                    if (version == generation && releaseCapture(request.next, version)) {
                        finish(version, "Couldn’t start screen sharing. Choose a screen again.")
                    }
                }
                if (failure is CancellationException) throw failure
            }
        } finally {
            working = false
        }
    }

    suspend fun stop(expected: ScreenShare): Unit = changes.withLock {
        if (active !== expected) return@withLock
        val version = generation
        working = true
        try {
            if (releaseCapture(expected, version)) finish(version, "")
        } finally {
            working = false
        }
    }

    private suspend fun releaseCapture(expected: ScreenShare, version: Int): Boolean {
        try {
            release()
        } catch (failure: Exception) {
            if (version == generation) {
                active = expected
                stopUnconfirmed = true
                error = "Your screen may still be visible. Try Stop sharing again or end the call."
            }
            if (failure is CancellationException) throw failure
            return false
        }
        if (version != generation) return false
        stopUnconfirmed = false
        return true
    }

    private suspend fun finish(version: Int, message: String) {
        active = null
        error = if (pending != null) "Screen selection expired. Choose a screen again." else message
        pending = null
        try {
            announce(false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (version == generation && error.isEmpty()) {
                error = "Sharing stopped, but your friend’s screen indicator may take time to update."
            }
        }
    }
}
