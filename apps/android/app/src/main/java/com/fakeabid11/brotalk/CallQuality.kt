package com.fakeabid11.brotalk

import kotlin.math.roundToInt

/** Only the active ICE route describes this call. WebRTC reports RTT in seconds. */
internal data class RouteStat(val type: String, val id: String, val fields: Map<String, Any?>)

internal fun callPingMs(stats: List<RouteStat>): Int? {
    val active = stats.firstNotNullOfOrNull {
        if (it.type == "transport") it.fields["selectedCandidatePairId"] as? String else null
    }
    val pair = stats.firstOrNull {
        it.type == "candidate-pair" &&
            (if (active != null) it.id == active
             else it.fields["nominated"] == true && it.fields["state"] == "succeeded")
    }
    fun seconds(value: Any?) = (value as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 }
    val rtt = seconds(pair?.fields?.get("currentRoundTripTime")) ?: stats.firstNotNullOfOrNull {
        if (it.type == "remote-inbound-rtp" && it.fields["kind"] == "audio")
            seconds(it.fields["roundTripTime"]) else null
    }
    return rtt?.let { (it * 1000).roundToInt() }
}

internal data class CallQuality(val pingMs: Int, val audioLoss: Double) {
    val label: String get() {
        val rating = when {
            pingMs > 300 || audioLoss >= .05 -> "Poor"
            pingMs > 150 || audioLoss >= .02 -> "Fair"
            else -> "Good"
        }
        return "$rating · $pingMs ms"
    }
}

internal fun callQuality(stats: List<RouteStat>): CallQuality? {
    val ping = callPingMs(stats) ?: return null
    val loss = stats.filter { it.type == "remote-inbound-rtp" && it.fields["kind"] == "audio" }
        .mapNotNull { (it.fields["fractionLost"] as? Number)?.toDouble()?.takeIf { v -> v in 0.0..1.0 } }
        .maxOrNull() ?: 0.0
    return CallQuality(ping, loss)
}
