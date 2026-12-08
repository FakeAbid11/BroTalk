package com.fakeabid11.brotalk

import java.time.Instant

object CallPolicy {
    fun canRing(status: String, createdAt: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (status != "ringing") return false
        val started = runCatching { Instant.parse(createdAt).toEpochMilli() }.getOrNull() ?: return false
        return nowMillis - started in -5000L..44999L
    }
}
