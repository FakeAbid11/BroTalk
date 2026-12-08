package com.fakeabid11.brotalk

import java.time.Instant

internal data class IncomingCall(
    val id: String,
    val caller: String,
    val callee: String,
    val status: String,
    val createdAt: String,
) {
    fun remaining(now: Long): Long {
        if (!CallPolicy.canRing(status, createdAt, now)) return 0
        return (Instant.parse(createdAt).toEpochMilli() + 45000 - now).coerceIn(0, 45000)
    }
}

internal enum class PhoneRingMode { Normal, Vibrate, Silent }
internal data class AlertOutput(val sound: Boolean, val vibration: Boolean)

internal fun alertOutput(foreground: Boolean, ringing: Boolean, mode: PhoneRingMode, doNotDisturb: Boolean, hasRingtone: Boolean): AlertOutput {
    if (!foreground || !ringing || doNotDisturb || mode == PhoneRingMode.Silent) return AlertOutput(false, false)
    return AlertOutput(mode == PhoneRingMode.Normal && hasRingtone, true)
}

/** Remembers handled IDs so a delayed push or pre-action snapshot cannot ring again. */
internal class IncomingCallAlertState {
    private var candidate: IncomingCall? = null
    private val pending = mutableSetOf<String>()
    private val handled = linkedSetOf<String>()

    fun reconcile(calls: List<IncomingCall>, me: String, now: Long) {
        calls.filter { it.callee == me && it.status != "ringing" }.forEach { markHandled(it.id) }
        candidate = calls.firstOrNull { it.callee == me && it.id !in handled && it.remaining(now) > 0 }
        pending.retainAll(calls.map { it.id }.toSet())
    }

    fun receive(call: IncomingCall, me: String, now: Long) {
        if (call.callee != me) return
        val current = candidate
        if (call.status != "ringing" || call.remaining(now) == 0L) {
            markHandled(call.id)
            if (candidate?.id == call.id) candidate = null
        } else if (call.id !in handled && (current == null || current.remaining(now) == 0L || current.id in handled || current.id == call.id)) {
            candidate = call
        }
    }

    fun begin(id: String) { pending += id }
    fun finish(id: String, success: Boolean) {
        pending -= id
        if (success) markHandled(id)
    }
    fun current(now: Long): IncomingCall? = candidate?.takeIf { it.id !in handled && it.id !in pending && it.remaining(now) > 0 }
    fun hasCandidate(now: Long): Boolean = candidate?.let { it.id !in handled && it.remaining(now) > 0 } == true
    fun clear() { candidate = null; pending.clear(); handled.clear() }

    private fun markHandled(id: String) {
        handled += id
        while (handled.size > 64) handled.remove(handled.first())
    }
}
