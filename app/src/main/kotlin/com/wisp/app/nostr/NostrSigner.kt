package com.wisp.app.nostr

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Abstraction over event signing and NIP-44 encrypt/decrypt.
 * LocalSigner uses keys directly; RemoteSigner delegates to an external app via NIP-55.
 */
interface NostrSigner {
    val pubkeyHex: String
    suspend fun signEvent(kind: Int, content: String, tags: List<List<String>> = emptyList(), createdAt: Long = System.currentTimeMillis() / 1000): NostrEvent
    suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String): String
    suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String): String
    suspend fun nip04Decrypt(ciphertext: String, peerPubkeyHex: String): String? = null
}

/**
 * Signs events and performs NIP-44 operations locally using the private key.
 */
class LocalSigner(
    private val privkey: ByteArray,
    private val pubkey: ByteArray
) : NostrSigner {
    override val pubkeyHex: String = pubkey.toHex()

    override suspend fun signEvent(kind: Int, content: String, tags: List<List<String>>, createdAt: Long): NostrEvent {
        return NostrEvent.create(
            privkey = privkey,
            pubkey = pubkey,
            kind = kind,
            content = content,
            tags = tags,
            createdAt = createdAt
        )
    }

    override suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String): String {
        val convKey = Nip44.getConversationKey(privkey, peerPubkeyHex.hexToByteArray())
        return Nip44.encrypt(plaintext, convKey)
    }

    override suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String): String {
        val convKey = Nip44.getConversationKey(privkey, peerPubkeyHex.hexToByteArray())
        return Nip44.decrypt(ciphertext, convKey)
    }

    override suspend fun nip04Decrypt(ciphertext: String, peerPubkeyHex: String): String {
        val shared = Nip04.computeSharedSecret(privkey, peerPubkeyHex.hexToByteArray())
        return Nip04.decrypt(ciphertext, shared)
    }
}

// --- NIP-55 Remote Signer (Content Resolver + Intent Fallback) ---

class SignerRejectedException(message: String) : Exception(message)

internal fun verifySignedResult(
    signed: NostrEvent,
    expectedPubkeyHex: String,
    expectedKind: Int,
    expectedContent: String,
    expectedTags: List<List<String>>
): NostrEvent {
    if (!signed.pubkey.equals(expectedPubkeyHex, ignoreCase = true)) {
        throw SignerRejectedException("Signer returned event for unexpected pubkey")
    }
    if (signed.kind != expectedKind) {
        throw SignerRejectedException("Signer returned unexpected kind ${signed.kind}")
    }
    if (signed.content != expectedContent || signed.tags != expectedTags) {
        throw SignerRejectedException("Signer modified event payload during signing")
    }
    if (!signed.verifySignature()) {
        throw SignerRejectedException("Signer returned invalid event signature")
    }
    return signed
}

internal fun formatSigningError(action: String, error: Throwable): String {
    val detail = error.message?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        error is BunkerSignerException && detail != null -> detail
        error is SignerRejectedException && detail != null -> detail
        detail != null -> "$action failed: $detail"
        else -> "$action failed"
    }
}
class SignerCancelledException(message: String) : Exception(message)

/**
 * Delegates all signing/encryption to an external signer app via NIP-55 (e.g. Amber).
 * Tries the ContentResolver (silent mode) first. If the signer returns no cursor
 * (permissions not granted / "always ask" mode), falls back to intent-based signing
 * which launches the signer's approval UI via [SignerIntentBridge].
 */
class RemoteSigner(
    override val pubkeyHex: String,
    private val contentResolver: ContentResolver,
    private val signerPackage: String,
    private val packageManager: PackageManager? = null
) : NostrSigner {

    private val npub: String = Nip19.npubEncode(pubkeyHex.hexToByteArray())

    override suspend fun signEvent(kind: Int, content: String, tags: List<List<String>>, createdAt: Long): NostrEvent {
        val unsigned = NostrEvent.createUnsigned(pubkeyHex, kind, content, tags, createdAt)
        val eventJson = unsigned.toJson()

        // Try silent ContentResolver first
        val crResult = tryContentResolverSign(eventJson, unsigned)
        if (crResult != null) return crResult

        // Fall back to intent-based signing
        return signEventViaIntent(eventJson, unsigned)
    }

    override suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String): String {
        return tryContentResolver("NIP44_ENCRYPT", plaintext, peerPubkeyHex)
            ?: nip44ViaIntent("nip44_encrypt", plaintext, peerPubkeyHex)
    }

    override suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String): String {
        return tryContentResolver("NIP44_DECRYPT", ciphertext, peerPubkeyHex)
            ?: nip44ViaIntent("nip44_decrypt", ciphertext, peerPubkeyHex)
    }

    override suspend fun nip04Decrypt(ciphertext: String, peerPubkeyHex: String): String? {
        return tryContentResolver("NIP04_DECRYPT", ciphertext, peerPubkeyHex)
    }

    private fun isProviderOwnedBySigner(authority: String): Boolean {
        if (signerPackage.isBlank()) return false
        val pm = packageManager ?: return false
        val info = pm.resolveContentProvider(authority, 0) ?: return false
        return info.packageName == signerPackage
    }

    // --- ContentResolver (silent mode) ---

    private suspend fun tryContentResolverSign(
        eventJson: String,
        unsigned: NostrEvent
    ): NostrEvent? = withContext(Dispatchers.IO) {
        if (signerPackage.isBlank()) return@withContext null
        val authority = "${signerPackage}.SIGN_EVENT"
        if (!isProviderOwnedBySigner(authority)) {
            android.util.Log.w("RemoteSigner", "Refusing ContentResolver query: provider '$authority' is not owned by '$signerPackage'")
            return@withContext null
        }
        val uri = Uri.parse("content://$authority")
        val projection = arrayOf(eventJson, "", npub)
        android.util.Log.d("RemoteSigner", "tryContentResolverSign: uri=$uri, npub=$npub, kind=${unsigned.kind}")
        val cursor = try {
            contentResolver.query(uri, projection, null, null, null)
        } catch (_: Exception) {
            null
        } ?: return@withContext null // no cursor → need intent fallback

        cursor.use {
            if (!it.moveToFirst()) return@withContext null
            if (it.getColumnIndex("rejected") >= 0) throw SignerRejectedException("Signer rejected SIGN_EVENT kind=${unsigned.kind}")

            val eventIdx = it.getColumnIndex("event")
            if (eventIdx >= 0) {
                val signedJson = it.getString(eventIdx)
                if (!signedJson.isNullOrBlank()) {
                    return@withContext verifySignedResult(
                        signed = NostrEvent.fromJson(signedJson),
                        expectedPubkeyHex = pubkeyHex,
                        expectedKind = unsigned.kind,
                        expectedContent = unsigned.content,
                        expectedTags = unsigned.tags
                    )
                }
            }

            val sigIdx = it.getColumnIndex("signature")
            val resIdx = it.getColumnIndex("result")
            val sig = (if (sigIdx >= 0) it.getString(sigIdx) else null)
                ?: (if (resIdx >= 0) it.getString(resIdx) else null)
                ?: return@withContext null
            return@withContext verifySignedResult(
                signed = unsigned.withSignature(sig.trim()),
                expectedPubkeyHex = pubkeyHex,
                expectedKind = unsigned.kind,
                expectedContent = unsigned.content,
                expectedTags = unsigned.tags
            )
        }
    }

    private suspend fun tryContentResolver(
        method: String,
        data: String,
        peerPubkey: String = ""
    ): String? = withContext(Dispatchers.IO) {
        if (signerPackage.isBlank()) return@withContext null
        val authority = "${signerPackage}.$method"
        if (!isProviderOwnedBySigner(authority)) {
            android.util.Log.w("RemoteSigner", "Refusing ContentResolver query: provider '$authority' is not owned by '$signerPackage'")
            return@withContext null
        }
        val uri = Uri.parse("content://$authority")
        val projection = arrayOf(data, peerPubkey, npub)
        android.util.Log.d("RemoteSigner", "tryContentResolver: uri=$uri, method=$method")
        val cursor = try {
            contentResolver.query(uri, projection, null, null, null)
        } catch (_: Exception) {
            null
        } ?: return@withContext null

        cursor.use {
            if (!it.moveToFirst()) return@withContext null
            if (it.getColumnIndex("rejected") >= 0) throw SignerRejectedException("Signer rejected $method")

            val resIdx = it.getColumnIndex("result")
            if (resIdx >= 0) return@withContext it.getString(resIdx)

            val sigIdx = it.getColumnIndex("signature")
            if (sigIdx >= 0) return@withContext it.getString(sigIdx)

            return@withContext if (it.columnCount > 0) it.getString(0) else null
        }
    }

    // --- Intent fallback (launches signer UI) ---

    private suspend fun signEventViaIntent(
        eventJson: String,
        unsigned: NostrEvent
    ): NostrEvent {
        val intent = buildSignerIntent("nostrsigner:$eventJson", "sign_event") {
            putExtra("id", unsigned.id)
        }
        android.util.Log.d("RemoteSigner", "signEventViaIntent: kind=${unsigned.kind}")
        return when (val result = SignerIntentBridge.requestSign(intent)) {
            is SignResult.Success -> {
                val signed = if (!result.event.isNullOrBlank()) {
                    NostrEvent.fromJson(result.event)
                } else {
                    val sig = result.result.trim()
                    if (sig.isEmpty()) {
                        throw SignerRejectedException("Signer returned empty signature for SIGN_EVENT kind=${unsigned.kind}")
                    }
                    unsigned.withSignature(sig)
                }
                verifySignedResult(
                    signed = signed,
                    expectedPubkeyHex = pubkeyHex,
                    expectedKind = unsigned.kind,
                    expectedContent = unsigned.content,
                    expectedTags = unsigned.tags
                )
            }
            is SignResult.Rejected -> throw SignerRejectedException("Signer rejected SIGN_EVENT kind=${unsigned.kind}")
            is SignResult.Cancelled -> throw SignerCancelledException("Signing cancelled by user")
        }
    }

    private suspend fun nip44ViaIntent(
        type: String,
        data: String,
        peerPubkeyHex: String
    ): String {
        val crMethod = if (type == "nip44_encrypt") "NIP44_ENCRYPT" else "NIP44_DECRYPT"
        val intent = buildSignerIntent("nostrsigner:$data", type) {
            putExtra("pubkey", peerPubkeyHex)
        }
        android.util.Log.d("RemoteSigner", "nip44ViaIntent: type=$type")
        // Retry ContentResolver under the mutex — a prior intent may have granted permission
        // since our initial CR attempt, avoiding a redundant Amber popup.
        val result = SignerIntentBridge.requestSignWithRetry(intent) {
            tryContentResolver(crMethod, data, peerPubkeyHex)
        }
        return when (result) {
            is SignResult.Success -> result.result
            is SignResult.Rejected -> throw SignerRejectedException("Signer rejected $type")
            is SignResult.Cancelled -> throw SignerCancelledException("$type cancelled by user")
        }
    }

    private inline fun buildSignerIntent(
        uriString: String,
        type: String,
        extras: Intent.() -> Unit = {}
    ): Intent {
        if (signerPackage.isBlank()) {
            throw SignerRejectedException("No remote signer package pinned")
        }
        return Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            `package` = signerPackage
            putExtra("type", type)
            putExtra("current_user", npub)
            extras()
        }
    }
}

enum class ExternalSignerProtocol {
    /** Local Android IPC signer (`nostrsigner:` — NIP-55 Android signers). */
    NIP55,
    /** Remote/app-to-app NIP-46 bunker pairing (`nostrconnect:` — NIP-46 signers). */
    NIP46
}

/**
 * An installed Android external signer app discovered via `nostrsigner:` (NIP-55)
 * or `nostrconnect:` (NIP-46).
 */
data class InstalledSignerApp(
    val packageName: String,
    val label: String,
    val protocol: ExternalSignerProtocol = ExternalSignerProtocol.NIP55
)

/**
 * Helpers for NIP-55 and NIP-46 signer discovery and login.
 */
object RemoteSignerBridge {
    const val DEFAULT_PERMISSIONS =
        """[{"type":"sign_event","kind":0},{"type":"sign_event","kind":1},{"type":"sign_event","kind":3},{"type":"sign_event","kind":5},{"type":"sign_event","kind":6},{"type":"sign_event","kind":7},{"type":"sign_event","kind":11},{"type":"sign_event","kind":13},{"type":"sign_event","kind":16},{"type":"sign_event","kind":1111},{"type":"sign_event","kind":1311},{"type":"sign_event","kind":1312},{"type":"sign_event","kind":9322},{"type":"sign_event","kind":9734},{"type":"sign_event","kind":10000},{"type":"sign_event","kind":10001},{"type":"sign_event","kind":10002},{"type":"sign_event","kind":10003},{"type":"sign_event","kind":10022},{"type":"sign_event","kind":10030},{"type":"sign_event","kind":10040},{"type":"sign_event","kind":10050},{"type":"sign_event","kind":10063},{"type":"sign_event","kind":22242},{"type":"sign_event","kind":24242},{"type":"sign_event","kind":30000},{"type":"sign_event","kind":30003},{"type":"sign_event","kind":30030},{"type":"sign_event","kind":30078},{"type":"nip44_encrypt"},{"type":"nip44_decrypt"}]"""

    private fun queryScheme(
        context: Context,
        scheme: String,
        protocol: ExternalSignerProtocol
    ): List<InstalledSignerApp> {
        val pm = context.packageManager
        val uris = if (scheme == "nostrconnect") {
            listOf(Uri.parse("nostrconnect://"), Uri.parse("nostrconnect:"))
        } else {
            listOf(Uri.parse("$scheme:"))
        }
        return uris.flatMap { uri ->
            val intent = Intent(Intent.ACTION_VIEW, uri)
            pm.queryIntentActivities(intent, 0).mapNotNull { info ->
                val pkg = info.activityInfo?.packageName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }
                    .getOrNull()
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: pkg
                InstalledSignerApp(packageName = pkg, label = label, protocol = protocol)
            }
        }
    }

    /**
     * Discovers all installed NIP-55 (`nostrsigner:`) and NIP-46 (`nostrconnect:`) signer apps.
     * When an app supports both schemes, prefers local NIP-55 IPC over relay-based NIP-46.
     */
    fun listAvailableSigners(context: Context): List<InstalledSignerApp> {
        val nip55 = queryScheme(context, "nostrsigner", ExternalSignerProtocol.NIP55)
        val nip46 = queryScheme(context, "nostrconnect", ExternalSignerProtocol.NIP46)
        return (nip55 + nip46)
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun isSignerAvailable(context: Context): Boolean = listAvailableSigners(context).isNotEmpty()

    fun resolveDefaultSignerPackage(context: Context): String? {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:"))
        return context.packageManager.queryIntentActivities(intent, 0)
            .firstOrNull()?.activityInfo?.packageName
    }

    fun resolveSignedPackage(
        returnedPackage: String?,
        selectedPackage: String?,
        context: Context
    ): String? {
        val selected = selectedPackage?.trim()?.takeIf { it.isNotBlank() }
        val returned = returnedPackage?.trim()?.takeIf { it.isNotBlank() }
        if (selected != null) {
            if (returned != null && returned != selected) {
                android.util.Log.w(
                    "RemoteSignerBridge",
                    "Ignoring mismatched signer package extra '$returned'; keeping selected '$selected'"
                )
            }
            return selected
        }
        if (returned != null) {
            val installedNip55 = queryScheme(context, "nostrsigner", ExternalSignerProtocol.NIP55)
                .any { it.packageName == returned }
            if (installedNip55) return returned
            android.util.Log.w(
                "RemoteSignerBridge",
                "Ignoring unregistered returned signer package '$returned'"
            )
        }
        return resolveDefaultSignerPackage(context)
    }

    fun extractLoginResult(data: Intent?): String? {
        if (data == null) return null
        return data.getStringExtra("result")?.trim()?.takeIf { it.isNotEmpty() }
            ?: data.getStringExtra("signature")?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Validates an optional `event` JSON extra returned from NIP-55 `get_public_key`.
     * Many signers (including Amber) return non-event values like `"null"` or permissions metadata
     * for `get_public_key`; only reject when a parseable [NostrEvent] fails pubkey/signature checks.
     */
    fun isValidOptionalLoginEvent(eventExtra: String?, pubkeyHex: String): Boolean {
        val trimmed = eventExtra?.trim()?.takeIf { it.isNotEmpty() } ?: return true
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return true
        val ev = runCatching { NostrEvent.fromJson(trimmed) }.getOrNull() ?: return true
        return ev.pubkey.equals(pubkeyHex, ignoreCase = true) && ev.verifySignature()
    }

    fun buildGetPublicKeyIntent(
        permissions: String? = DEFAULT_PERMISSIONS,
        packageName: String? = null
    ): Intent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:"))
        if (!packageName.isNullOrBlank()) {
            intent.`package` = packageName
        }
        intent.putExtra("type", "get_public_key")
        if (permissions != null) {
            intent.putExtra("permissions", permissions)
        }
        return intent
    }

    fun buildNostrConnectIntent(
        nostrConnectUri: String,
        packageName: String? = null
    ): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(nostrConnectUri)).apply {
            if (!packageName.isNullOrBlank()) {
                `package` = packageName
            }
        }
    }
}
