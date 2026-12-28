package com.fakeabid11.brotalk

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.util.UUID

internal data class MessageCursor(val at: String, val id: String)
internal data class PendingMessage(val id: String, val body: String, val sending: Boolean = true, val error: String = "")

/** Confirmed cursor only advances on server fetches, never on sends or older history. */
internal class ConversationState {
    val messages = mutableStateOf<List<JSONObject>>(emptyList())
    val draft = mutableStateOf("")
    val more = mutableStateOf(true)
    val pending = mutableStateListOf<PendingMessage>()
    var confirmed: MessageCursor? = null
    var initialized = false
    var historyBusy = false
    var lastRead = ""
    fun merge(incoming: List<JSONObject>) {
        // Sync may confirm a send before its HTTP response, or after a timeout.
        // A later failure can only affect IDs that are still pending.
        if (pending.isNotEmpty() && incoming.isNotEmpty()) {
            val confirmedIds = incoming.mapTo(hashSetOf()) { it.text("id") }
            pending.removeAll { it.id in confirmedIds }
        }
        messages.value = (messages.value + incoming).associateBy { it.text("id") }.values
            .sortedWith(compareBy({ it.text("created_at") }, { it.text("id") }))
    }
    fun receive(incoming: List<JSONObject>) {
        merge(incoming)
        if (!initialized) { more.value = incoming.size == 50; initialized = true }
        incoming.lastOrNull()?.let { confirmed = MessageCursor(it.text("created_at"), it.text("id")) }
        if (confirmed == null) confirmed = MessageCursor("1970-01-01T00:00:00Z", "00000000-0000-0000-0000-000000000000")
    }
    fun beginSend(): PendingMessage? {
        val body = draft.value
        if (body.isBlank()) return null
        val item = PendingMessage(UUID.randomUUID().toString(), body)
        pending += item
        draft.value = ""
        return item
    }
    fun retry(id: String): PendingMessage? {
        val index = pending.indexOfFirst { it.id == id && !it.sending }
        if (index < 0) return null
        return pending[index].copy(sending = true, error = "").also { pending[index] = it }
    }
    fun sent(id: String, result: JSONObject) { pending.removeAll { it.id == id }; merge(listOf(result)) }
    fun failed(id: String, error: String) {
        val index = pending.indexOfFirst { it.id == id }
        if (index >= 0) pending[index] = pending[index].copy(sending = false, error = error)
    }
}

internal object Conversations {
    private val states = mutableMapOf<Pair<String, String>, ConversationState>()
    fun get(actor: String, peer: String) = states.getOrPut(actor to peer) { ConversationState() }
    fun clear() { states.clear() }
}

/** A query generation is invalidated immediately by edits and dialog dismissal. */
internal class SearchGeneration {
    private var generation = 0L
    fun invalidate(): Long = ++generation
    fun isCurrent(value: Long) = generation == value
}
