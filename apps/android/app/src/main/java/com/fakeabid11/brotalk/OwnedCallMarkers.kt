package com.fakeabid11.brotalk

import org.json.JSONArray

internal data class OwnedCallMarker(val actor: String, val id: String)

/** Only exact cleanup identities survive a process. Credentials and media intent do not. */
internal class OwnedCallMarkers(private val load: () -> String?, private val save: (String) -> Unit, private val lock: Any = Any()) {
    fun all(): List<OwnedCallMarker> = synchronized(lock) {runCatching {
        JSONArray(load() ?: "[]").objects().map { OwnedCallMarker(it.text("actor"),it.text("id")) }
            .filter {it.actor.isNotEmpty()&&it.id.isNotEmpty()}.distinct()
    }.getOrDefault(emptyList())}
    fun add(marker: OwnedCallMarker) { synchronized(lock){write(all()+marker)} }
    fun remove(marker: OwnedCallMarker) { synchronized(lock){write(all().filterNot {it==marker})} }
    private fun write(markers: List<OwnedCallMarker>) {
        save(JSONArray().apply {markers.distinct().forEach {put(obj("actor" to it.actor,"id" to it.id))}}.toString())
    }
}
