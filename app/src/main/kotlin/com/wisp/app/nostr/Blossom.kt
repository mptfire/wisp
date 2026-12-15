package com.wisp.app.nostr

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.util.Base64

object Blossom {
    const val KIND_SERVER_LIST = 10063
    const val KIND_AUTH = 24242
    const val DEFAULT_SERVER = "https://blossom.nostr.build"
    const val FALLBACK_SERVER = "https://blossom.primal.net"

    /**
     * Extract Blossom server URLs from the events tags and returns them as a list.
     *
     * The event must be a Blossom server list event (BUD-03)(10063). Tags that are not defined by
     * BUD-03 or are invalid (i.e. invalid URL) are ignored. The returned list is deduplicated and
     * ordered by first occurrence in the event.
     *
     * @throws IllegalArgumentException if [event] is not kind [KIND_SERVER_LIST]
     */
    fun parseServerList(event: NostrEvent): List<String> {
        require(event.kind == KIND_SERVER_LIST) {
            "Expected kind $KIND_SERVER_LIST event, got kind ${event.kind}"
        }
        return event.tags.mapNotNull { tag ->
            if (tag.size >= 2 && tag[0] == "server") {
                val url = tag[1].toHttpUrlOrNull()
                if (url != null && url.isHttps) url.toString() else null
            } else {
                null
            }
        }.distinct()
    }

    /**
     * Builds BUD-03 server tags from a non-empty list of unique already-valid server URLs.
     * URL validation is expected to happen when URLs enter repository/viewmodel state.
     *
     * @throws IllegalArgumentException if [urls] is empty.
     */
    fun buildServerListTags(urls: List<String>): List<List<String>> {
        require(urls.isNotEmpty()) { "Blossom server list must contain at least one server" }
        return urls.map { listOf("server", it) }
    }

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(data).toHex()
    }

    enum class AuthAction(val tagValue: String) {
        UPLOAD("upload"),
        MEDIA("media"),
        LIST("list")
    }

    fun createUploadAuth(
        privkey: ByteArray,
        pubkey: ByteArray,
        sha256Hex: String,
        server: String? = null
    ): String = createAuthHeader(privkey, pubkey, sha256Hex, AuthAction.UPLOAD, server)

    fun createMediaAuth(
        privkey: ByteArray,
        pubkey: ByteArray,
        sha256Hex: String,
        server: String? = null
    ): String = createAuthHeader(privkey, pubkey, sha256Hex, AuthAction.MEDIA, server)

    fun createListAuth(
        privkey: ByteArray,
        pubkey: ByteArray,
        server: String? = null
    ): String = createAuthHeader(privkey, pubkey, sha256Hex = null, action = AuthAction.LIST, server = server)

    private fun createAuthHeader(
        privkey: ByteArray,
        pubkey: ByteArray,
        sha256Hex: String?,
        action: AuthAction,
        server: String? = null
    ): String {
        val event = NostrEvent.create(
            privkey = privkey,
            pubkey = pubkey,
            kind = KIND_AUTH,
            content = if (action == AuthAction.LIST) "List blobs" else "Upload",
            tags = authTags(sha256Hex, action, server)
        )
        return encodeAuthHeader(event)
    }

    suspend fun createUploadAuth(
        signer: NostrSigner,
        sha256Hex: String,
        server: String? = null
    ): String = createAuthHeader(signer, sha256Hex, AuthAction.UPLOAD, server)

    suspend fun createMediaAuth(
        signer: NostrSigner,
        sha256Hex: String,
        server: String? = null
    ): String = createAuthHeader(signer, sha256Hex, AuthAction.MEDIA, server)

    suspend fun createListAuth(
        signer: NostrSigner,
        server: String? = null
    ): String = createAuthHeader(signer, sha256Hex = null, action = AuthAction.LIST, server = server)

    private suspend fun createAuthHeader(
        signer: NostrSigner,
        sha256Hex: String?,
        action: AuthAction,
        server: String? = null
    ): String {
        val event = signer.signEvent(
            kind = KIND_AUTH,
            content = if (action == AuthAction.LIST) "List blobs" else "Upload",
            tags = authTags(sha256Hex, action, server)
        )
        return encodeAuthHeader(event)
    }

    internal fun authTags(
        sha256Hex: String?,
        action: AuthAction,
        server: String? = null
    ): List<List<String>> {
        val expiration = (System.currentTimeMillis() / 1000 + 300).toString()
        val normalizedServer = server?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            raw.toHttpUrlOrNull()?.let { u ->
                val defaultPort = (u.isHttps && u.port == 443) || (!u.isHttps && u.port == 80)
                val portSuffix = if (defaultPort) "" else ":${u.port}"
                "${u.host.lowercase()}$portSuffix"
            } ?: raw.replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")
                .substringBefore('/')
                .trimEnd('/')
                .lowercase()
        }
        return buildList {
            add(listOf("t", action.tagValue))
            if (!sha256Hex.isNullOrBlank()) {
                add(listOf("x", sha256Hex))
            }
            if (!normalizedServer.isNullOrBlank()) {
                add(listOf("server", normalizedServer))
            }
            add(listOf("expiration", expiration))
        }
    }

    private fun encodeAuthHeader(event: NostrEvent): String {
        val json = event.toJson()
        val base64 = Base64.getEncoder().encodeToString(json.toByteArray())
        return "Nostr $base64"
    }
}
