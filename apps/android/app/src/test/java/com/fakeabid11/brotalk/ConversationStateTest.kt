package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test

class ConversationStateTest {
    private fun message(id: String, second: Int, revision: Int = second) = obj(
        "id" to id, "body" to "Text $id", "sender" to "actor",
        "revision" to revision, "sync_revision" to revision,
        "created_at" to "2026-12-10T00:00:${second.toString().padStart(2, '0')}Z",
    )

    @Test fun retryPreservesIdAndNewDraftAfterFailure() {
        val state = ConversationState()
        state.draft.value = "original"
        val sent = state.beginSend()!!
        state.draft.value = "new draft"
        state.failed(sent.id, "offline")
        val retried = state.retry(sent.id)!!
        assertEquals(sent.id, retried.id)
        assertEquals("original", retried.body)
        assertEquals("new draft", state.draft.value)
        assertNull(state.retry(sent.id))
    }

    @Test fun serverConfirmationWinsOnEitherSideOfTimeout() {
        for (syncFirst in listOf(true, false)) {
            val state = ConversationState()
            state.draft.value = "sent once"
            val item = state.beginSend()!!
            state.draft.value = "unsent draft"
            val server = message(item.id, 1)
            if (syncFirst) state.receive(listOf(server))
            state.failed(item.id, "timeout")
            if (!syncFirst) state.receive(listOf(server))
            assertTrue(state.pending.isEmpty())
            assertNull(state.retry(item.id))
            assertEquals("unsent draft", state.draft.value)
            assertEquals(listOf(item.id), state.messages.value.map { it.text("id") })
            assertEquals(1L, state.confirmed)
        }
    }

    @Test fun sendAndHistoryDoNotAdvanceConfirmedCatchupCursor() {
        val state = ConversationState()
        state.receive(listOf(message("a", 10)))
        state.sent("pending", message("z", 30))
        state.merge(listOf(message("old", 1)))
        assertEquals(10L, state.confirmed)
        state.receive(listOf(message("b", 10, 11), message("c", 20), message("z", 30)))
        assertEquals(listOf("old", "a", "b", "c", "z"), state.messages.value.map { it.text("id") })
        assertEquals(30L, state.confirmed)
    }

    @Test fun emptyInitialConversationStillHasCatchupCursor() {
        val state = ConversationState()
        state.receive(emptyList())
        assertEquals(0L, state.confirmed)
        assertFalse(state.more.value)
    }

    @Test fun retryKeepsOriginalQuoteAndIdWhileAnotherDraftIsActive() {
        val state = ConversationState()
        state.receive(listOf(message("one", 1).put("sync_revision", 2), message("two", 2)))
        state.replyTo.value = "one"
        state.draft.value = "Answer"
        val sent = state.beginSend()!!
        assertNull(state.replyTo.value)
        state.failed(sent.id, "offline")
        state.replyTo.value = "two"
        state.draft.value = "Next answer"
        val request = state.retry(sent.id)!!.request("friend")
        assertEquals(sent.id, request.text("id"))
        assertEquals("one", request.text("reply_to"))
        assertEquals("two", state.replyTo.value)
        assertEquals("Next answer", state.draft.value)
    }

    @Test fun olderChangesRefreshPreviewsWithoutSkippingUnloadedHistory() {
        val state = ConversationState()
        val original = message("first", 1)
        val page = (10..59).map { message("msg-$it", it).put("sync_revision", 62) }
        page.first().put("reply_to", "first").put("reply", original)
        state.receive(page)
        assertTrue(state.more.value)
        assertEquals(62L, state.confirmed)
        assertEquals("Text first", state.quote("first")!!.body)
        state.receive(listOf(message("first", 1, 63).put("body", "Updated")))
        assertEquals("msg-10", state.messages.value.first().text("id"))
        assertEquals("Updated", state.quote("first")!!.body)
        assertEquals(63L, state.confirmed)
        state.merge(listOf(original))
        assertEquals("Updated", state.messages.value.first().text("body"))
        assertEquals(63L, state.confirmed)
    }

    @Test fun deletionBeatsStaleEditResponseAndQuotedHistoryWhilePreservingDraft() {
        val state = ConversationState()
        val original = message("first", 1)
        state.receive(listOf(original))
        state.replyTo.value = "first"
        state.draft.value = "Saved draft"
        state.receive(listOf(message("first", 1, 5).put("deleted_at", "now").put("body", "Message deleted")))
        state.merge(listOf(message("first", 1, 4).put("body", "Old edit")))
        state.merge(listOf(message("answer", 2).put("reply_to", "first").put("reply", original)))
        assertTrue(state.messages.value.first().isDeleted)
        assertTrue(state.quote("first")!!.deleted)
        assertEquals("Message deleted", state.quote("first")!!.body)
        assertFalse(state.messages.value.last().has("reply"))
        assertNull(state.beginSend())
        assertEquals("Saved draft", state.draft.value)
        state.replyTo.value = null
        assertFalse(state.beginSend()!!.request("friend").has("reply_to"))
    }

    @Test fun conversationsAndSearchGenerationsAreIsolated() {
        Conversations.clear()
        Conversations.get("a", "friend").draft.value = "a's draft"
        assertEquals("", Conversations.get("b", "friend").draft.value)
        assertEquals("", Conversations.get("a", "other").draft.value)
        val search = SearchGeneration()
        val first = search.invalidate()
        search.invalidate()
        assertFalse(search.isCurrent(first))
        Conversations.clear()
    }
}
