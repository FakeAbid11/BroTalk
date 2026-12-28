package com.fakeabid11.brotalk

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

internal data class PendingMessage(
    val id: String, val body: String, val replyTo: String? = null,
    val sending: Boolean = true, val error: String = "",
) {
    fun request(peer: String) = obj("peer" to peer, "id" to id, "body" to body).apply {
        replyTo?.let { put("reply_to", it) }
    }
}

internal data class Quote(val sender: String, val body: String, val revision: Long, val deleted: Boolean)
internal val JSONObject.isDeleted get() = !isNull("deleted_at")

private val chronological = compareBy<JSONObject>({ Instant.parse(it.getString("created_at")) }, { it.text("id") })

internal class ConversationState {
    val messages = mutableStateOf<List<JSONObject>>(emptyList())
    val draft = mutableStateOf("")
    val replyTo = mutableStateOf<String?>(null)
    val more = mutableStateOf(false)
    val pending = mutableStateListOf<PendingMessage>()
    var confirmed: Long? = null
        private set
    var historyBusy = false
    var lastRead = ""
    private val quotes = mutableStateMapOf<String, Quote>()
    private val deferredHistory = mutableMapOf<String, JSONObject>()

    fun quote(id: String?) = id?.let { quotes[it] }

    // Keep one live preview per original, even if the original is outside the loaded page.
    private fun updateQuote(row: JSONObject) {
        val id = row.text("id")
        val revision = row.optLong("revision")
        if ((quotes[id]?.revision ?: -1L) >= revision) return
        val body = if (row.isDeleted) "Message deleted" else row.getString("body").let {
            if (it.length <= 160) it else {
                val count = minOf(160, Character.codePointCount(it, 0, it.length))
                it.substring(0, Character.offsetByCodePoints(it, 0, count))
            }
        }
        quotes[id] = Quote(row.text("sender"), body, revision, row.isDeleted)
    }

    fun merge(incoming: List<JSONObject>, incremental: Boolean = false) {
        if (incoming.isEmpty()) return
        // Sync can confirm a send before the HTTP response or after a timeout.
        val confirmedIds = incoming.mapTo(hashSetOf()) { it.text("id") }
        pending.removeAll { it.id in confirmedIds }
        val loaded = messages.value.associateByTo(mutableMapOf()) { it.text("id") }
        val oldest = messages.value.firstOrNull()
        for (row in incoming) {
            val id = row.text("id")
            val preview = row.optJSONObject("reply")
            if (preview != null) updateQuote(preview)
            updateQuote(row)
            // Don't retain old quoted text inside each reply after an edit or deletion.
            val clean = if (preview == null) row else JSONObject().apply {
                for (key in row.keys()) if (key != "reply") put(key, row.get(key))
            }
            val existing = loaded[id] ?: deferredHistory[id]
            val latest = if (existing != null && existing.optLong("revision") > clean.optLong("revision")) existing else clean
            // An older edit must not move the "Earlier messages" boundary past unseen history.
            // Retain it until its history page arrives, including in-flight, stale fetches.
            if (incremental && more.value && oldest != null && chronological.compare(latest, oldest) < 0) {
                deferredHistory[id] = latest
            } else {
                deferredHistory.remove(id)
                loaded[id] = latest
            }
        }
        messages.value = loaded.values.sortedWith(chronological)
    }

    /** Only the sync worker can advance the revision. Sends, mutations and history can race it. */
    fun receive(incoming: List<JSONObject>) {
        val cursor = confirmed
        merge(incoming, incremental = cursor != null)
        if (cursor == null) {
            more.value = incoming.size == 50
            confirmed = incoming.firstOrNull()?.getLong("sync_revision") ?: 0L
        } else {
            confirmed = maxOf(cursor, incoming.maxOfOrNull { it.getLong("revision") } ?: cursor)
        }
    }

    fun beginSend(): PendingMessage? {
        val body = draft.value
        val target = replyTo.value
        if (body.isBlank() || (target != null && quote(target)?.deleted != false)) return null
        val item = PendingMessage(UUID.randomUUID().toString(), body, target)
        pending += item
        draft.value = ""
        replyTo.value = null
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
