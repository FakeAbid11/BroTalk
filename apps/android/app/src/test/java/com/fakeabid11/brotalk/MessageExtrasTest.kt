package com.fakeabid11.brotalk

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class MessageExtrasTest {
    @Test fun previewUsesCanonicalHostAndReadablePathWithoutPrivateQueryOrFragment() {
        val preview = linkPreview("Try (https://Example.COM:8443/a/Weekend%20plans-now?q=private#secret).")!!
        assertEquals("https://example.com:8443", preview.origin)
        assertEquals("a / Weekend plans now", preview.title)
        assertEquals("https://example.com:8443/a/Weekend%20plans-now?q=private#secret", preview.url)
        assertEquals("https://example.com/wiki/Example_(film)", linkPreview("https://example.com/wiki/Example_(film)")!!.url)
        assertEquals("Open website", linkPreview("http://example.com/")!!.title)
    }

    @Test fun previewOnlyAcceptsExplicitWebLinksWithoutEmbeddedCredentials() {
        listOf("file:///tmp/x", "javascript:alert()", "example.org", "https://example.org@other.test/abc",
            "https://first.test\\@other.test/", "https:///another.test", "prefixhttps://example.com",
            "https://first.test/\u202eabc", "https://:bad").forEach { assertNull(it, linkPreview(it)) }
        assertEquals("http://example.org", linkPreview("https://a@b.test then HTTP://EXAMPLE.ORG")!!.origin)
    }

    @Test fun reactionsAreGroupedPerUserAndDeletionClearsThemEvenAfterLateResponses() {
        val state = ConversationState()
        fun row(revision: Int) = obj(
            "id" to "id", "sender" to "friend", "body" to "Original", "created_at" to "2026-12-28T09:00:00Z",
            "revision" to revision, "sync_revision" to revision,
        )
        val reactions = JSONArray()
            .put(obj("user_id" to "friend", "emoji" to "❤️"))
            .put(obj("user_id" to "actor", "emoji" to "❤️"))
        state.receive(listOf(row(1)))
        val reacted = row(2).put("reactions", reactions)
        state.merge(listOf(reacted))
        state.receive(listOf(row(1)))
        assertEquals(listOf(Reaction("❤️", 2, true)), state.messages.value.single().reactionSummary("actor"))
        assertEquals(1L, state.confirmed)
        state.receive(listOf(row(3).put("deleted_at", "now").put("reactions", reactions)))
        state.merge(listOf(reacted))
        assertTrue(state.messages.value.single().reactionSummary("actor").isEmpty())
        assertEquals(3L, state.confirmed)
    }
}
