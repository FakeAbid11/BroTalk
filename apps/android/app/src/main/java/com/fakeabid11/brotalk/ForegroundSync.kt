package com.fakeabid11.brotalk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** One instance belongs to one signed-in foreground lifecycle. */
internal class ForegroundSync(
    scope: CoroutineScope,
    snapshot: suspend () -> Unit,
    messages: suspend () -> Unit,
    onError: (Throwable) -> Unit,
    ringing: () -> Boolean,
) {
    private val lifetime = SupervisorJob(scope.coroutineContext[Job])
    private val workers = CoroutineScope(scope.coroutineContext + lifetime)
    private val snapshotRequests = Channel<Unit>(Channel.CONFLATED)
    private val messageRequests = Channel<Unit>(Channel.CONFLATED)

    init {
        startWorker(snapshotRequests, snapshot, onError) { if (ringing()) 2_000L else 5_000L }
        startWorker(messageRequests, messages, onError, messagePump = true) { 60_000L }
    }

    fun requestSnapshot() {
        if (lifetime.isActive) snapshotRequests.trySend(Unit)
    }

    fun requestMessages() {
        if (lifetime.isActive) messageRequests.trySend(Unit)
    }

    fun close() {
        workers.cancel()
        snapshotRequests.cancel()
        messageRequests.cancel()
    }

    private fun startWorker(
        requests: Channel<Unit>,
        refresh: suspend () -> Unit,
        onError: (Throwable) -> Unit,
        messagePump: Boolean = false,
        interval: () -> Long,
    ) = workers.launch {
        var failures = 0
        while (isActive) {
            var failed = false
            try {
                withTimeout(10_000L) { refresh() }
                failures = 0
            } catch (error: TimeoutCancellationException) {
                // Our request deadline is recoverable; parent lifecycle cancellation is not.
                currentCoroutineContext().ensureActive()
                onError(error)
                failed = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onError(error)
                failed = true
            }
            if (messagePump && failed) {
                delay((1_000L shl failures.coerceAtMost(5)).coerceAtMost(30_000L))
                failures++
                continue
            }
            if (messagePump) delay(250)
            // Do not drain this channel before fetching. A hint received during an old
            // response must cause one more fetch after it, even when many hints arrived.
            withTimeoutOrNull((interval() - if (messagePump) 250L else 0L).coerceAtLeast(1)) { requests.receive() }
        }
    }
}
