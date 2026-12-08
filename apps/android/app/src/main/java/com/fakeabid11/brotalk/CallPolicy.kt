package com.fakeabid11.brotalk

import java.time.Instant

object CallPolicy {
    fun captureDimensions(sourceWidth: Int, sourceHeight: Int, shortSide: Int): Pair<Int, Int> {
        require(sourceWidth > 0 && sourceHeight > 0 && shortSide >= 0)
        val scale = if (shortSide == 0) 1.0 else minOf(1.0, shortSide.toDouble() / minOf(sourceWidth, sourceHeight))
        return Pair(maxOf(2, (sourceWidth * scale).toInt() / 2 * 2), maxOf(2, (sourceHeight * scale).toInt() / 2 * 2))
    }

    fun canRing(status: String, createdAt: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (status != "ringing") return false
        val started = runCatching { Instant.parse(createdAt).toEpochMilli() }.getOrNull() ?: return false
        return nowMillis - started in -5000L..44999L
    }
}
