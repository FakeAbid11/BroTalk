package com.fakeabid11.brotalk

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.messaging.FirebaseMessaging
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class PushState { Pending, Registered, Retrying, Failed }

// Persist only the login generation. Fetch the latest token when the job runs,
// so an old job cannot replay a rotated token or adopt a subsequent login.
internal object PushRegistration {
    val status = MutableStateFlow(-1L to PushState.Pending)
    private const val work = "brotalk-push-registration"

    fun schedule(context: Context, replace: Boolean = false) {
        val snapshot = Api.sessionSnapshot()
        if (snapshot.value == null || (BuildConfig.DEBUG && Api.requestOverride != null)) return
        val generation = snapshot.loginGeneration
        if (!replace && status.value == (generation to PushState.Registered)) return
        val request = OneTimeWorkRequestBuilder<PushRegistrationWorker>()
            .setInputData(workDataOf("login" to generation))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        if (replace || status.value.first != generation || status.value.second == PushState.Failed)
            status.value = generation to PushState.Pending
        WorkManager.getInstance(context).enqueueUniqueWork("$work-$generation",
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    suspend fun currentToken(): String = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (continuation.isActive) {
                if (task.isSuccessful) continuation.resume(task.result)
                else continuation.resumeWithException(task.exception ?: IllegalStateException("Push unavailable"))
            }
        }
    }

}

internal suspend fun registerPush(
    current: () -> Boolean,
    token: suspend () -> String,
    submit: suspend (String) -> Unit,
): Boolean {
    if (!current()) return false
    val latest = token()
    if (!current()) return false
    submit(latest)
    return current()
}

class PushRegistrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Api.init(applicationContext)
        val snapshot = Api.sessionSnapshot()
        val generation = inputData.getLong("login", -1)
        fun current() = snapshot.value != null && generation == snapshot.loginGeneration &&
            Api.sessionRevision == snapshot.revision && !isStopped
        var stage = "token"
        try {
            val registered = withTimeout(12_000) {
                registerPush(::current, PushRegistration::currentToken) { token ->
                    stage = "device"
                    Api.callAt(snapshot.revision, "device", obj("token" to token))
                }
            }
            if (registered && current()) PushRegistration.status.value = generation to PushState.Registered
            return Result.success()
        } catch (error: Exception) {
            if (!current()) return Result.success()
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            val retry = runAttemptCount < 3
            PushRegistration.status.value = generation to if (retry) PushState.Retrying else PushState.Failed
            Log.w("BroTalk", "Push registration: stage=$stage attempt=${runAttemptCount + 1} timeout=${error is TimeoutCancellationException}")
            return if (retry) Result.retry() else Result.failure()
        }
    }
}
