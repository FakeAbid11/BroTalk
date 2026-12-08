package com.fakeabid11.brotalk

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object Realtime {
    private val client = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).build()

    fun events(): Flow<RealtimeEvent> = RealtimeConnection(
        session = {
            val revision = Api.sessionRevision
            val saved = Api.session
            val user = saved?.optJSONObject("user")?.text("id").orEmpty()
            val token = saved?.text("access_token").orEmpty()
            if (user.isEmpty() || token.isEmpty() || revision != Api.sessionRevision) null
            else RealtimeSession(user, revision, token)
        },
        connect = { session ->
            val url = "${BuildConfig.SUPABASE_URL.replace("https://", "wss://")}/realtime/v1/websocket?apikey=${BuildConfig.SUPABASE_KEY}&vsn=1.0.0"
            OkHttpRealtimeSocket(client, url, "realtime:brotalk-${session.userId}")
        },
    ).events().buffer(Channel.BUFFERED)
}

private class OkHttpRealtimeSocket(client: OkHttpClient, url: String, private val topic: String) : RealtimeSocket {
    override val incoming = Channel<RealtimeSocketEvent>(64)

    private fun receive(event: RealtimeSocketEvent) {
        if (!incoming.trySend(event).isSuccess) incoming.close(IOException("Realtime event buffer unavailable"))
    }

    private val socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            receive(RealtimeSocketEvent.Opened)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            try {
                val message = JSONObject(text)
                val messageTopic = message.text("topic")
                if (messageTopic != topic && messageTopic != "phoenix") return
                val payload = message.optJSONObject("payload") ?: JSONObject()
                when (message.text("event")) {
                    "phx_reply" -> receive(RealtimeSocketEvent.Reply(message.text("ref"), payload.text("status") == "ok"))
                    "postgres_changes" -> {
                        val table = payload.optJSONObject("data")?.text("table").orEmpty()
                        if (table.isNotEmpty()) receive(RealtimeSocketEvent.Changed(table))
                    }
                    "phx_error", "phx_close" -> receive(RealtimeSocketEvent.Failed)
                    "system" -> if (payload.text("status").equals("error", ignoreCase = true)) receive(RealtimeSocketEvent.Failed)
                }
            } catch (_: Exception) {
                receive(RealtimeSocketEvent.Failed)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
            receive(RealtimeSocketEvent.Failed)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            receive(RealtimeSocketEvent.Failed)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            receive(RealtimeSocketEvent.Failed)
        }
    })

    override fun send(command: RealtimeCommand): Boolean {
        val payload = when (command) {
            is RealtimeCommand.Join -> obj(
                "access_token" to command.token,
                "config" to obj("postgres_changes" to JSONArray().put(obj("event" to "*", "schema" to "public"))),
            )
            is RealtimeCommand.Token -> obj("access_token" to command.token)
            is RealtimeCommand.Heartbeat -> JSONObject()
        }
        val event = when (command) {
            is RealtimeCommand.Join -> "phx_join"
            is RealtimeCommand.Token -> "access_token"
            is RealtimeCommand.Heartbeat -> "heartbeat"
        }
        return socket.send(obj(
            "topic" to if (command is RealtimeCommand.Heartbeat) "phoenix" else topic,
            "event" to event,
            "ref" to command.ref,
            "payload" to payload,
        ).toString())
    }

    override fun close() {
        socket.cancel()
        incoming.close()
    }
}
