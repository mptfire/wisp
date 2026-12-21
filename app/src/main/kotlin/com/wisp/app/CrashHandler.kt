package com.wisp.app

import android.content.Context
import android.os.Build
import android.util.Log
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip17
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.RelayListRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashHandler {

    private const val TAG = "CrashHandler"
    const val DEVELOPER_PUBKEY = "1408bad049bab8a38b976075affe413c3521bbeef62cc4ce3555299f4971f2ca"
    private const val CRASH_LOG_FILE = "crash_log.txt"
    private const val DM_RELAY_LOOKUP_TIMEOUT_MS = 3_000L

    private var defaultHandler: Thread.UncaughtExceptionHandler? = null

    fun install(context: Context) {
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            writeCrashLog(context, throwable)
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    private const val MAX_CRASH_LOG_CHARS = 65_536

    private val secretPatterns = listOf(
        Regex("nsec1[a-z0-9]{58}", RegexOption.IGNORE_CASE) to "nsec1[REDACTED]",
        Regex("ncryptsec1[a-z0-9]{50,}", RegexOption.IGNORE_CASE) to "ncryptsec1[REDACTED]",
        Regex("(?:nostr\\+walletconnect|nwc)://\\S+", RegexOption.IGNORE_CASE) to "nostr+walletconnect://[REDACTED]",
        // F-122/F-184: redact NIP-46 bunker/nostrconnect URIs (contain secret/relay tokens).
        Regex("(?:bunker|nostrconnect)://\\S+", RegexOption.IGNORE_CASE) to "bunker://[REDACTED]",
        Regex("Authorization\\s*:\\s*(?:Nostr|Bearer)\\s+[A-Za-z0-9._~+/=-]+", RegexOption.IGNORE_CASE) to "Authorization: [REDACTED]",
        Regex("Bearer\\s+[A-Za-z0-9._~+/=-]+", RegexOption.IGNORE_CASE) to "Bearer [REDACTED]",
        Regex("Nostr\\s+[A-Za-z0-9._~+/=-]{20,}", RegexOption.IGNORE_CASE) to "Nostr [REDACTED]",
        // F-122/F-184: redact 12/24-word BIP-39 mnemonic phrases after seed/mnemonic labels or quoted runs.
        Regex("(?:mnemonic|seed|recovery\\s*phrase)\\s*[=:]\\s*(?:[a-z]{3,10}\\s+){11,23}[a-z]{3,10}", RegexOption.IGNORE_CASE) to "mnemonic=[REDACTED]",
        Regex("(secret|privkey|mnemonic|passphrase|password|pin|token|authorization)\\s*[=:]\\s*[^\\s,&\"']+", RegexOption.IGNORE_CASE) to "$1=[REDACTED]",
        // F-122/F-184: redact bare 64-hex private key material when prefixed by key/hex context or standalone 64-hex token.
        Regex("\\b[0-9a-f]{64}\\b", RegexOption.IGNORE_CASE) to "[HEX64_REDACTED]"
    )

    internal fun redactSecrets(text: String): String {
        var out = text
        for ((pattern, replacement) in secretPatterns) {
            out = pattern.replace(out, replacement)
        }
        return out
    }

    private fun writeCrashLog(context: Context, throwable: Throwable) {
        try {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val version = try {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                "${pInfo.versionName} (${pInfo.longVersionCode})"
            } catch (_: Exception) {
                "unknown"
            }

            val log = buildString {
                appendLine("Fire Wisp Crash Report")
                appendLine("======================")
                appendLine("Time: $timestamp")
                appendLine("Version: $version")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Android: ${Build.VERSION.SDK_INT}")
                appendLine()
                appendLine("Stack trace:")
                appendLine(redactSecrets(throwable.stackTraceToString()))
            }.take(MAX_CRASH_LOG_CHARS)

            File(context.filesDir, CRASH_LOG_FILE).writeText(log)
        } catch (_: Exception) {
            // Best-effort — don't crash the crash handler
        }
    }

    fun hasCrashLog(context: Context): Boolean =
        File(context.filesDir, CRASH_LOG_FILE).exists()

    fun getCrashLog(context: Context): String =
        File(context.filesDir, CRASH_LOG_FILE).readText()

    fun clearCrashLog(context: Context) {
        File(context.filesDir, CRASH_LOG_FILE).delete()
    }

    internal val DEVELOPER_DM_RELAYS = listOf(
        "wss://relay.firewisp.de",
        "wss://relay.mptfire.de",
        "wss://relay.damus.io",
        "wss://nos.lol"
    )

    internal suspend fun createCrashReportWrap(keyRepo: KeyRepository, crashLog: String): NostrEvent {
        val userKeypair = keyRepo.getKeypair()
        val ephemeralKeypair = if (userKeypair == null) Keys.generate() else null
        val sender = userKeypair ?: ephemeralKeypair!!
        val recipientPubkey = DEVELOPER_PUBKEY.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return try {
            Nip17.createGiftWrap(
                senderPrivkey = sender.privkey,
                senderPubkey = sender.pubkey,
                recipientPubkey = recipientPubkey,
                message = redactSecrets(crashLog)
            )
        } finally {
            ephemeralKeypair?.wipe()
        }
    }

    internal suspend fun resolveDeveloperDmRelays(
        relayPool: RelayPool,
        relayListRepo: RelayListRepository?
    ): List<String> {
        val cached = relayListRepo?.getDmRelays(DEVELOPER_PUBKEY).orEmpty()
        val discovered = if (cached.isNotEmpty()) {
            cached
        } else {
            var newestEvent: NostrEvent? = null
            val discoveryUrls = (RelayConfig.DEFAULT_INDEXER_RELAYS.take(3) + DEVELOPER_DM_RELAYS).distinct()
            try {
                relayPool.queryRelays(
                    urls = discoveryUrls,
                    subId = "crash-dm-relays-${System.currentTimeMillis()}",
                    filters = listOf(Filter(kinds = listOf(10050), authors = listOf(DEVELOPER_PUBKEY), limit = 1)),
                    timeoutMs = DM_RELAY_LOOKUP_TIMEOUT_MS
                ) { re ->
                    val ev = re.event
                    if (ev.kind == 10050 && ev.pubkey == DEVELOPER_PUBKEY) {
                        val prev = newestEvent
                        if (prev == null || ev.created_at > prev.created_at) {
                            newestEvent = ev
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Kind 10050 lookup failed for developer pubkey", e)
            }
            newestEvent?.tags
                ?.filter { it.size >= 2 && (it[0] == "relay" || it[0] == "r") }
                ?.mapNotNull { RelayConfig.publicationUrl(it[1]) ?: it[1].trim().takeIf { u -> RelayConfig.isValidUrl(u) } }
                .orEmpty()
        }
        return (discovered + DEVELOPER_DM_RELAYS).map { it.trim().trimEnd('/') }.distinct()
    }

    suspend fun sendCrashDm(
        keyRepo: KeyRepository,
        relayPool: RelayPool,
        crashLog: String,
        relayListRepo: RelayListRepository? = null
    ): Boolean {
        return try {
            val wrap = createCrashReportWrap(keyRepo, crashLog)
            val msg = ClientMessage.event(wrap)
            val targetRelays = resolveDeveloperDmRelays(relayPool, relayListRepo)
            var sent = 0
            for (url in targetRelays) {
                if (relayPool.sendToRelayOrEphemeral(url, msg, skipBadCheck = true, write = true)) {
                    sent++
                }
            }
            sent > 0
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send crash report DM", e)
            false
        }
    }
}
