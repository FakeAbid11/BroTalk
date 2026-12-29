package com.fakeabid11.brotalk

import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Retry transient startup failures without keeping a background socket or timer alive. */
internal object PushRegistration {
    private val pending = Mutex()
    private var registered: Pair<CallSession, String>? = null

    private suspend fun currentToken(): String = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (continuation.isActive) {
                if (task.isSuccessful) continuation.resume(task.result)
                else continuation.resumeWithException(task.exception ?: IllegalStateException("Push unavailable"))
            }
        }
    }

    suspend fun register(session: CallSession, refreshedToken: String? = null) {
        boundedRetry(3, 30_000, longArrayOf(1_000, 4_000)) { attempt ->
            withTimeout(8_000) {
                pending.withLock {
                    if (!session.isCurrent()) throw CancellationException("Account changed")
                    val token = if (attempt == 0 && refreshedToken != null) refreshedToken else currentToken()
                    if (registered != (session to token)) {
                        Api.callAt(session.revision, "device", obj("token" to token))
                        registered = session to token
                    }
                }
            }
        }
    }
}
