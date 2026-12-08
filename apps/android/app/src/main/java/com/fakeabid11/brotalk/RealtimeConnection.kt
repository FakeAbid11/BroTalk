package com.fakeabid11.brotalk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

sealed interface RealtimeEvent {
    data object Subscribed : RealtimeEvent
    data class Changed(val table: String) : RealtimeEvent
    data object Disconnected : RealtimeEvent
}

internal data class RealtimeSession(val userId: String, val revision: Long, val token: String)

internal sealed interface RealtimeCommand {
    val ref: String
    data class Join(override val ref: String, val token: String) : RealtimeCommand
    data class Token(override val ref: String, val token: String) : RealtimeCommand
    data class Heartbeat(override val ref: String) : RealtimeCommand
}

internal sealed interface RealtimeSocketEvent {
    data object Opened : RealtimeSocketEvent
    data class Reply(val ref: String, val successful: Boolean) : RealtimeSocketEvent
    data class Changed(val table: String) : RealtimeSocketEvent
    data object Failed : RealtimeSocketEvent
}

internal interface RealtimeSocket {
    val incoming: ReceiveChannel<RealtimeSocketEvent>
    fun send(command: RealtimeCommand): Boolean
    fun close()
}

/** All protocol state belongs to the collecting coroutine, never an OkHttp callback thread. */
internal class RealtimeConnection(
    private val session: () -> RealtimeSession?,
    private val connect: (RealtimeSession) -> RealtimeSocket,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    fun events(): Flow<RealtimeEvent> = channelFlow {
        val owner = session() ?: return@channelFlow
        fun currentSession(): RealtimeSession? = session()?.takeIf {
            it.userId == owner.userId && it.revision == owner.revision
        }
        var retryMillis = 1_000L
        while (currentCoroutineContext().isActive) {
            val current = currentSession() ?: return@channelFlow
            try {
                val socket = connect(current)
                try {
                    var sequence = 0
                    var joinRef: String? = null
                    var joined = false
                    var joinDeadline = nowMillis() + 10_000
                    var nextHeartbeat = Long.MAX_VALUE
                    var heartbeatRef: String? = null
                    var heartbeatDeadline = Long.MAX_VALUE
                    var token = current.token
                    fun sendCommand(command: RealtimeCommand) {
                        if (!socket.send(command)) throw IOException("Realtime send failed")
                    }

                    while (currentCoroutineContext().isActive) {
                        // A short tick also propagates changed tokens without waiting for a heartbeat.
                        val event = withTimeoutOrNull(500) { socket.incoming.receive() }
                        val latest = currentSession() ?: return@channelFlow
                        val now = nowMillis()
                        when (event) {
                            RealtimeSocketEvent.Opened -> {
                                if (joinRef != null) throw IOException("Duplicate realtime opening")
                                token = latest.token
                                joinRef = (++sequence).toString()
                                sendCommand(RealtimeCommand.Join(joinRef, token))
                                joinDeadline = now + 10_000
                            }
                            is RealtimeSocketEvent.Reply -> {
                                if (!event.successful) throw IOException("Realtime request rejected")
                                if (event.ref == joinRef && !joined) {
                                    joined = true
                                    retryMillis = 1_000
                                    nextHeartbeat = now + 25_000
                                    send(RealtimeEvent.Subscribed)
                                } else if (event.ref == heartbeatRef) {
                                    heartbeatRef = null
                                    heartbeatDeadline = Long.MAX_VALUE
                                }
                            }
                            is RealtimeSocketEvent.Changed -> if (joined) send(RealtimeEvent.Changed(event.table))
                            RealtimeSocketEvent.Failed -> throw IOException("Realtime connection closed")
                            null -> Unit
                        }
                        if (!joined && now >= joinDeadline) throw IOException("Realtime join timed out")
                        if (heartbeatRef != null && now >= heartbeatDeadline) throw IOException("Realtime heartbeat timed out")
                        if (joined && latest.token != token) {
                            token = latest.token
                            sendCommand(RealtimeCommand.Token((++sequence).toString(), token))
                        }
                        if (joined && heartbeatRef == null && now >= nextHeartbeat) {
                            heartbeatRef = (++sequence).toString()
                            sendCommand(RealtimeCommand.Heartbeat(heartbeatRef))
                            heartbeatDeadline = now + 10_000
                            nextHeartbeat = now + 25_000
                        }
                    }
                } finally {
                    socket.close()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (currentSession() == null) return@channelFlow
                send(RealtimeEvent.Disconnected)
                delay(retryMillis)
                retryMillis = (retryMillis * 2).coerceAtMost(15_000)
            }
        }
    }
}
