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
        startWorker(messageRequests, messages, onError) { 60_000L }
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
        interval: () -> Long,
    ) = workers.launch {
        while (isActive) {
            try {
                withTimeout(10_000L) { refresh() }
            } catch (error: TimeoutCancellationException) {
                // Our request deadline is recoverable; parent lifecycle cancellation is not.
                currentCoroutineContext().ensureActive()
                onError(error)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onError(error)
            }
            // Do not drain this channel before fetching. A hint received during an old
            // response must cause one more fetch after it, even when many hints arrived.
            withTimeoutOrNull(interval()) { requests.receive() }
        }
    }
}
