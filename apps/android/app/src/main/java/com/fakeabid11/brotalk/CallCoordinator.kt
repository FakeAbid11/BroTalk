package com.fakeabid11.brotalk

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import java.util.UUID

internal data class CallSession(val actor: String, val revision: Long) {
    fun isCurrent() = actor.isNotEmpty() && Api.session != null && Api.me == actor && Api.sessionRevision == revision
    companion object { fun capture() = CallSession(Api.me, Api.sessionRevision) }
}

internal interface OwnedCallMedia {
    val engine: CallEngine? get() = null
    fun start(transport: String)
    fun update(call: JSONObject)
    fun stop()
}

/** Service-owned actor. Network completions reenter its queue; End never waits on them. */
internal class CallCoordinator(
    private val scope: CoroutineScope,
    val session: CallSession,
    private val request: suspend (String, JSONObject) -> Any,
    private val makeMedia: (JSONObject) -> OwnedCallMedia,
    private val saveMarker: (String?) -> Unit,
    private val finished: () -> Unit,
    private val reportError: (String) -> Unit,
) {
    var call by mutableStateOf<JSONObject?>(null); private set
    var media by mutableStateOf<OwnedCallMedia?>(null); private set
    var closed by mutableStateOf(false); private set
    var ownedId: String = ""; private set
    private val commands = Channel<() -> Unit>(Channel.UNLIMITED)
    private var poll: Job? = null
    private var ringingDeadline: Job? = null
    private var operation: Job? = null
    private var generation = 0L
    private var remoteOwned = false
    private var startInFlight = false
    private var lastHeartbeat = 0L
    private val worker = scope.launch { for (command in commands) command() }

    private fun enqueue(block: () -> Unit) { commands.trySend(block) }
    fun begin(action: String, body: JSONObject) = enqueue {
        if (closed || operation != null || !session.isCurrent()) return@enqueue
        val version = ++generation
        // A caller generated this ID. An incoming call belongs here only after
        // acceptance succeeds; another device may win the same ringing call.
        ownedId = body.text("id")
        remoteOwned = action == "call_start"
        startInFlight = remoteOwned
        if (remoteOwned) ownedId.takeIf(String::isNotEmpty)?.let(saveMarker)
        operation = scope.launch {
            try {
                val result = withTimeout(10_000) { request(action, body) as JSONObject }
                enqueue {
                    startInFlight = false
                    remoteOwned = true
                    saveMarker(result.text("id"))
                    if (closed || version != generation || !session.isCurrent()) {
                        // A previous End can have succeeded while the call row was still absent.
                        cleanup(result.text("id"))
                    } else {
                        ownedId = result.text("id")
                        apply(result)
                        startPolling()
                        CallAlerts.actionSucceeded(result.text("id"))
                    }
                }
            } catch (cancelled: CancellationException) {
                enqueue {
                    if (session.isCurrent()) {
                        val reason = if (cancelled is TimeoutCancellationException) "The call request timed out" else "Call interrupted"
                        startupFailed(reason)
                    } else endNow(ownedId, notifyServer = false, preserveMarker = true)
                }
            } catch (error: Exception) {
                enqueue { startupFailed(error.message ?: "Call unavailable") }
            }
        }
    }

    private fun startPolling() {
        if (poll != null) return
        poll = scope.launch {
            while (isActive && !closed) {
                delay(2_000)
                if (!session.isCurrent()) { end(); break }
                val id = call?.text("id") ?: continue
                try {
                    val snapshot = withTimeout(6_000) { request("snapshot", JSONObject()) as JSONObject }
                    val updated = snapshot.optJSONArray("calls")?.objects()?.find { it.text("id") == id }
                    enqueue {
                        if (!closed && session.isCurrent() && call?.text("id") == id) {
                            if (updated == null) endNow(id, notifyServer = false) else apply(updated)
                        }
                    }
                    if (call?.text("status") == "active" && System.currentTimeMillis() - lastHeartbeat >= 20_000) {
                        lastHeartbeat = System.currentTimeMillis()
                        val heartbeat = withTimeout(6_000) { request("call_heartbeat", obj("id" to id)) as JSONObject }
                        enqueue { if (!closed && call?.text("id") == id && session.isCurrent()) apply(heartbeat) }
                    }
                } catch (cancelled: CancellationException) {
                    if (cancelled !is TimeoutCancellationException) throw cancelled
                } catch (_: Exception) { /* Keep media; the next owned-call poll retries. */ }
            }
        }
    }

    private fun apply(value: JSONObject) {
        if(call?.text("status")=="active" && value.text("status")=="ringing") return
        if (value.text("status") !in listOf("ringing", "active")) {
            endNow(value.text("id"), notifyServer = false); return
        }
        call = value
        if (value.text("status") == "ringing" && remoteOwned && ringingDeadline == null) {
            // An offline phone cannot learn that the remote ringing period
            // expired. Start one timer per call; old snapshots cannot renew it.
            val remaining = CallPolicy.ringingRemaining(value.text("created_at"))
            ringingDeadline = scope.launch {
                delay(remaining + 2_000L) // allow a final answer at the deadline
                enqueue {
                    if (!closed && call?.text("status") == "ringing" && media == null) endNow(ownedId)
                }
            }
        }
        if (value.text("status") == "active") {
            ringingDeadline?.cancel()
            ringingDeadline = null
            try {
                if (media == null) {
                    // Retain ownership before startup so a partial failure is still stopped.
                    media = makeMedia(value)
                    media?.start(value.text("transport"))
                }
                media?.update(value)
            } catch (error: Exception) {
                fail(error.message ?: "Could not open call media", value.text("id"))
            }
        }
    }

    fun update(value: JSONObject) = enqueue {
        if (!closed && session.isCurrent() && call?.text("id") == value.text("id")) apply(value)
    }

    fun end(id: String = ownedId) = enqueue { endNow(id) }
    fun sessionEnded() = enqueue {endNow(ownedId,notifyServer=false,preserveMarker=true)}

    private fun startupFailed(message: String) {
        val wasStarting = startInFlight
        startInFlight = false
        if (!session.isCurrent()) {
            endNow(ownedId, notifyServer = false, preserveMarker = true)
            return
        }
        if (closed) {
            // Even a failed response may have committed after the first End.
            if (wasStarting) cleanup(ownedId)
            return
        }
        if (remoteOwned) return fail(message, ownedId)
        // A rejected or interrupted answer confers no ownership. Release this
        // service, then let the next snapshot decide if Accept is still available.
        reportError(message)
        endNow(ownedId, notifyServer = false, releaseAnswer = true)
        CallAlerts.hint()
    }

    private fun fail(message: String, id: String) {
        if (closed) return
        reportError(message)
        endNow(id)
    }

    private fun endNow(id: String, notifyServer: Boolean = true, preserveMarker: Boolean = false, releaseAnswer: Boolean = false) {
        if (closed) return
        closed = true
        if (session.isCurrent() && !releaseAnswer) CallRuntime.notice = "Call ended"
        generation++
        poll?.cancel()
        ringingDeadline?.cancel()
        // Keep a pending Start response alive long enough to clean its returned ID.
        media?.stop()
        media = null
        call = null
        if (releaseAnswer) CallAlerts.actionFailed(id)
        else {
            if (id !in CallRuntime.dismissed) CallRuntime.dismissed += id
            CallAlerts.actionSucceeded(id)
        }
        if (notifyServer && remoteOwned && id.isNotEmpty()) cleanup(id)
        else if (!preserveMarker) saveMarker(null)
        finished()
    }

    private fun cleanup(id: String) {
        if (id.isEmpty()) return
        if (id !in CallRuntime.dismissed) CallRuntime.dismissed += id
        // Capture this before the request. A response to an early End must
        // never erase the recovery marker for a later successful Start.
        val finalAttempt = !startInFlight
        CallRuntime.cleanup(scope, session, id, request) { if (finalAttempt) saveMarker(null) }
    }

    /** Service destruction closes capture even when Android removes the task. */
    fun destroy() { end(); commands.close() }
}

/** UI bridge contains references only; capture and polling live in CallService. */
internal object CallRuntime {
    var coordinator by mutableStateOf<CallCoordinator?>(null)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    val dismissed = androidx.compose.runtime.mutableStateListOf<String>()
    internal var mediaFactory: ((Context, JSONObject, CallSession) -> OwnedCallMedia)? = null
    internal var foregroundObserver: (() -> Unit)? = null
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val markerLock = Any()

    fun request(context: Context, session: CallSession, action: String, body: JSONObject) {
        if (!session.isCurrent()) return
        error = ""
        notice = ""
        if (action == "call_start" && body.text("id").isEmpty()) body.put("id", UUID.randomUUID().toString())
        ContextCompat.startForegroundService(context, Intent(context, CallService::class.java)
            .setAction(action).putExtra("actor", session.actor).putExtra("revision", session.revision)
            .putExtra("operation", UUID.randomUUID().toString()).putExtra("body", body.toString()))
    }

    fun end(context: Context, id: String, session: CallSession = CallSession.capture()) {
        if (!session.isCurrent()) return
        dismissed += id
        notice = "Call ended"
        val owned = coordinator
        if (owned != null && owned.ownedId == id) owned.end(id)
        else {
            CallAlerts.actionSucceeded(id)
            // A ringing call shown here may have been answered on a different
            // device since the last snapshot. Decline never ends an active call.
            cleanup(cleanupScope, session, id, { _, body -> Api.callAt(session.revision, "call_decline", body) }) {}
        }
    }

    fun sessionEnded() { coordinator?.sessionEnded(); dismissed.clear();notice="";error="" }
    fun sessionChanged() { cleanupScope.launch { coordinator?.takeUnless { it.session.isCurrent() }?.sessionEnded() } }

    internal fun markers(context: Context): OwnedCallMarkers = synchronized(markerLock) {
        val preferences = context.getSharedPreferences("owned_call", Context.MODE_PRIVATE)
        val store = OwnedCallMarkers({preferences.getString("entries",null)}, {value->preferences.edit().putString("entries",value).commit()}, markerLock)
        val oldActor=preferences.getString("actor",null)
        val oldId=preferences.getString("id",null)
        if(oldActor!=null&&oldId!=null){store.add(OwnedCallMarker(oldActor,oldId));preferences.edit().remove("actor").remove("id").commit()}
        store
    }
    fun marker(context: Context, session: CallSession, id: String) {
        synchronized(markerLock){markers(context).add(OwnedCallMarker(session.actor,id))}
    }
    fun clearMarker(context: Context, session: CallSession, id: String) {
        synchronized(markerLock){markers(context).remove(OwnedCallMarker(session.actor,id))}
    }

    fun reconcileInterrupted(context: Context) {
        val session = CallSession.capture()
        if (!session.isCurrent()) return
        val pending=markers(context).all().filter {it.actor==session.actor&&it.id!=coordinator?.ownedId}
        pending.forEach {entry->
            dismissed += entry.id
            cleanup(cleanupScope, session, entry.id, { action, body -> Api.callAt(session.revision, action, body) }) {
                clearMarker(context,session,entry.id)
            }
        }
    }

    fun cleanup(scope: CoroutineScope, session: CallSession, id: String,
                request: suspend (String, JSONObject) -> Any, complete: () -> Unit) = scope.launch {
        withTimeoutOrNull(10_000) {
            repeat(3) { attempt ->
                if (!session.isCurrent()) return@withTimeoutOrNull
                try {
                    withTimeout(2_500) { request("call_end", obj("id" to id)) }
                    complete(); return@withTimeoutOrNull
                } catch (cancelled: CancellationException) {
                    if (cancelled !is TimeoutCancellationException) throw cancelled
                } catch (_: Exception) { }
                if (attempt < 2) delay(if (attempt == 0) 1_000 else 3_000)
            }
        }
    }
}
