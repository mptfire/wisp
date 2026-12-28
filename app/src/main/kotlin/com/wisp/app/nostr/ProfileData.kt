package com.wisp.app.nostr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private fun String?.takeUnlessBlank(): String? = this?.ifBlank { null }
private val SCRUPLE_HEX_RE = Regex("^[0-9a-f]+$")

/** One SIP-0002 federation entry advertised for receiving Scruple Tips. */
@Immutable
@Serializable
data class ScrupleMintEntry(
    val fedId: String,
    val url: String
)

/** Validates an 83-byte SQIsign Round-3 Level 1 public key (166 lowercase hex chars). */
internal fun parseScruplePk(raw: String?): String? {
    val v = raw?.trim()?.lowercase().takeUnlessBlank() ?: return null
    return if (v.length == 166 && v.matches(SCRUPLE_HEX_RE)) v else null
}

/** Parses optional legacy `scruple_mints` array in `kind:0` metadata. */
internal fun parseScrupleMints(obj: JsonObject): List<ScrupleMintEntry> {
    val arr = obj["scruple_mints"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val fedId = o["fed_id"]?.jsonPrimitive?.content?.trim()?.lowercase() ?: return@mapNotNull null
        if (fedId.length != 64 || !fedId.matches(SCRUPLE_HEX_RE)) return@mapNotNull null
        val url = o["url"]?.jsonPrimitive?.content?.trim()?.trimEnd('/')?.takeUnlessBlank()
            ?: return@mapNotNull null
        if (!NipScrupleTips.isValidPublicMintUrl(url)) return@mapNotNull null
        ScrupleMintEntry(fedId, url)
    }.take(10)
}

@Immutable
@Serializable
data class ProfileData(
    val pubkey: String,
    val name: String?,
    val displayName: String?,
    val about: String?,
    val picture: String?,
    val banner: String?,
    val nip05: String?,
    val lud16: String?,
    val updatedAt: Long,
    val scruplePk: String? = null,
    val scruplePrevPks: List<String> = emptyList(),
    val scrupleMints: List<ScrupleMintEntry> = emptyList(),
    val scrupleRelays: List<String> = emptyList()
) {
    val displayString: String
        get() = displayName.takeUnlessBlank()
            ?: name.takeUnlessBlank()
            ?: pubkey.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }

    val supportsScrupleTips: Boolean
        get() = scruplePk != null && scrupleMints.isNotEmpty()

    val allScruplePks: Set<String>
        get() = buildSet {
            scruplePk?.let { add(it.lowercase()) }
            scruplePrevPks.forEach { add(it.lowercase()) }
        }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromEvent(event: NostrEvent): ProfileData? {
            if (event.kind != 0) return null
            return try {
                val obj = json.parseToJsonElement(event.content).jsonObject
                ProfileData(
                    pubkey = event.pubkey,
                    name = obj["name"]?.jsonPrimitive?.content,
                    displayName = obj["display_name"]?.jsonPrimitive?.content,
                    about = obj["about"]?.jsonPrimitive?.content,
                    picture = obj["picture"]?.jsonPrimitive?.content,
                    banner = obj["banner"]?.jsonPrimitive?.content,
                    nip05 = obj["nip05"]?.jsonPrimitive?.content,
                    lud16 = obj["lud16"]?.jsonPrimitive?.content,
                    updatedAt = event.created_at,
                    scruplePk = parseScruplePk(obj["scruple_pk"]?.jsonPrimitive?.content),
                    scrupleMints = parseScrupleMints(obj)
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
