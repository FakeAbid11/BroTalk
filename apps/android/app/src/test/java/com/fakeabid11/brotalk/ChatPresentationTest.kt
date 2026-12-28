package com.fakeabid11.brotalk

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class ChatPresentationTest {
    private val utc = ZoneOffset.UTC
    private fun message(time: String, author: String = "Nadia") =
        JSONObject().put("sender", author).put("created_at", time)

    @Test fun groupsOnlyConsecutiveMessagesFromTheSameSenderWithinFiveMinutes() {
        val initial = message("2026-12-28T10:00:00Z")
        assertNotNull(chatHeading(null, initial, utc).day)
        assertTrue(chatHeading(initial, initial, utc).grouped)
        val recent = chatHeading(initial, message("2026-12-28T10:04:59.999999Z"), utc)
        assertTrue(recent.grouped)
        assertNull(recent.day)
        assertFalse(chatHeading(initial, message("2026-12-28T10:05:00Z"), utc).grouped)
        assertFalse(chatHeading(initial, message("2026-12-28T10:00:01Z", "Arif"), utc).grouped)
        assertFalse(chatHeading(initial, message("2026-12-28T09:59:59Z"), utc).grouped)
    }

    @Test fun splitsByLocalDayAndUsesElapsedTimeAcrossClockChanges() {
        val first = message("2026-12-28T17:59:59Z")
        val next = message("2026-12-28T18:00:00Z")
        assertTrue(chatHeading(first, next, utc).grouped)
        val midnight = chatHeading(first, next, ZoneId.of("Asia/Dhaka"))
        assertFalse(midnight.grouped)
        assertNotNull(midnight.day)
        val fallBack = chatHeading(
            message("2026-11-01T05:59:00Z"),
            message("2026-11-01T06:01:00Z"),
            ZoneId.of("America/New_York"),
        )
        assertTrue(fallBack.grouped)
    }

    @Test fun missingTimesNeverHideTheSender() {
        val valid = message("2026-12-28T10:00:00Z")
        assertFalse(chatHeading(message(""), valid, utc).grouped)
        assertFalse(chatHeading(valid, message("bad timestamp"), utc).grouped)
    }
}
