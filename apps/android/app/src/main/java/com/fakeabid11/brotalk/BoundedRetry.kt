package com.fakeabid11.brotalk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Each transport has one attempt budget, including the time spent backing off. */
internal suspend fun <T> boundedRetry(
    attempts: Int,
    deadlineMillis: Long,
    delays: LongArray,
    retryable: (Exception) -> Boolean = { true },
    operation: suspend (Int) -> T,
): T = withTimeout(deadlineMillis) {
    require(attempts > 0)
    var last: Exception? = null
    repeat(attempts) { attempt ->
        try { return@withTimeout operation(attempt) }
        catch (error: Exception) {
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (!retryable(error)) throw error
            last = error
        }
        if (attempt + 1 < attempts) delay(delays.getOrElse(attempt) { delays.lastOrNull() ?: 0 })
    }
    throw last ?: IllegalStateException("No connection attempt completed")
}
