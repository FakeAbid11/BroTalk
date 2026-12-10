package com.fakeabid11.brotalk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** Direct startup includes SDP and the initial signal; partial initialization must recover too. */
internal suspend fun establishCallTransport(
    preferFallback: Boolean,
    current: () -> Boolean,
    direct: suspend () -> Unit,
    fallback: suspend () -> Unit,
    terminal: (Exception) -> Unit,
) {
    try {
        if(preferFallback) fallback() else withTimeout(12_000) { direct() }
    } catch(cancelled: CancellationException) {
        if(!current()) terminal(cancelled)
        else if(cancelled is TimeoutCancellationException) fallback()
        else throw cancelled
    } catch(failure: Exception) {
        if(failure is SecurityException || !current()) terminal(failure) else fallback()
    }
}
