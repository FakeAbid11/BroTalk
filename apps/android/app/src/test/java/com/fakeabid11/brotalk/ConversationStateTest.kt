package com.fakeabid11.brotalk

import org.junit.Assert.*
import org.junit.Test

class ConversationStateTest {
    private fun message(id: String, second: Int) = obj("id" to id, "created_at" to "2026-12-10T00:00:${second.toString().padStart(2, '0')}Z")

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
            assertEquals(item.id, state.confirmed?.id)
        }
    }

    @Test fun sendAndHistoryDoNotAdvanceConfirmedCatchupCursor() {
        val state = ConversationState()
        state.receive(listOf(message("a", 10)))
        state.sent("pending", message("z", 30))
        state.merge(listOf(message("old", 1)))
        assertEquals(MessageCursor("2026-12-10T00:00:10Z", "a"), state.confirmed)
        state.receive(listOf(message("b", 10), message("c", 20), message("z", 30)))
        assertEquals(listOf("old", "a", "b", "c", "z"), state.messages.value.map { it.text("id") })
        assertEquals("z", state.confirmed?.id)
    }

    @Test fun emptyInitialConversationStillHasCatchupCursor() {
        val state = ConversationState()
        state.receive(emptyList())
        assertNotNull(state.confirmed)
        assertFalse(state.more.value)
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
