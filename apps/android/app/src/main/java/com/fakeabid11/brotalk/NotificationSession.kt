package com.fakeabid11.brotalk

/** Navigation survives a process restart; call actions remain tied to that process. */
internal data class SessionVersions(val revision: Long = 0, val loginGeneration: Long = 0) {
    fun restarted() = copy(revision = revision + 1)
    fun loginChanged() = SessionVersions(revision + 1, loginGeneration + 1)
}

internal fun notificationMatchesSession(
    actor: String?,
    revision: Long,
    loginGeneration: Long?,
    callAction: Boolean,
    currentActor: String,
    current: SessionVersions,
): Boolean {
    // Older app versions created navigation intents without account metadata.
    if (actor == null) return true
    if (currentActor.isEmpty() || actor != currentActor) return false
    return when {
        callAction -> revision == current.revision
        loginGeneration != null -> loginGeneration == current.loginGeneration
        else -> true
    }
}
