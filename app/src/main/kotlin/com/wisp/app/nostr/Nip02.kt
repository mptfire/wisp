package com.wisp.app.nostr

object Nip02 {
    data class FollowEntry(
        val pubkey: String,
        val relayHint: String? = null,
        val petname: String? = null
    )

    fun parseFollowList(event: NostrEvent): List<FollowEntry> {
        if (event.kind != 3) return emptyList()
        return event.tags.mapNotNull { tag ->
            if (tag.size < 2 || tag[0] != "p") return@mapNotNull null
            FollowEntry(
                pubkey = tag[1],
                relayHint = tag.getOrNull(2)?.ifBlank { null },
                petname = tag.getOrNull(3)?.ifBlank { null }
            )
        }
    }

    fun buildFollowTags(follows: List<FollowEntry>): List<List<String>> {
        val deduped = LinkedHashMap<String, FollowEntry>(follows.size)
        for (entry in follows) {
            val normalized = entry.pubkey.trim().lowercase()
            if (normalized.isEmpty()) continue
            val relayHint = entry.relayHint?.trim()?.ifBlank { null }
            val petname = entry.petname?.trim()?.ifBlank { null }
            val existing = deduped[normalized]
            if (existing == null) {
                deduped[normalized] = FollowEntry(normalized, relayHint, petname)
            } else {
                deduped[normalized] = FollowEntry(
                    pubkey = normalized,
                    relayHint = existing.relayHint ?: relayHint,
                    petname = existing.petname ?: petname
                )
            }
        }
        return deduped.values.map { entry ->
            listOfNotNull("p", entry.pubkey, entry.relayHint ?: "", entry.petname)
                .dropLastWhile { it.isEmpty() }
        }
    }

    fun addFollow(current: List<FollowEntry>, pubkey: String): List<FollowEntry> {
        if (current.any { it.pubkey.equals(pubkey, ignoreCase = true) }) return current
        return current + FollowEntry(pubkey.lowercase())
    }

    fun removeFollow(current: List<FollowEntry>, pubkey: String): List<FollowEntry> {
        return current.filter { !it.pubkey.equals(pubkey, ignoreCase = true) }
    }
}
