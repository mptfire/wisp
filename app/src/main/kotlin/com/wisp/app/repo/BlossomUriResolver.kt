package com.wisp.app.repo

import android.util.LruCache
import com.wisp.app.nostr.Blossom
import com.wisp.app.nostr.BlossomUri
import com.wisp.app.nostr.SafeHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.nio.file.Files

/**
 * Turns a BUD-10 `blossom:` URI into a locally verified cache [File] by fetching
 * the blob from the URI's `xs` hints or the signed-in account's configured
 * Blossom servers, enforcing bounded streaming reads and SHA-256 verification
 * BEFORE persisting or handing the file to Coil (eliminating double-download
 * and TOCTOU refetch).
 */
class BlossomUriResolver(
    private val httpClient: () -> OkHttpClient,
    private val accountServers: () -> List<String>,
    cacheDir: File? = null,
    private val requestExecutor: (OkHttpClient, String) -> Response? = { client, url ->
        SafeHttp.executeGuardedGet(client, url)
    },
) {
    constructor(
        httpClient: OkHttpClient,
        accountServers: () -> List<String>,
        cacheDir: File? = null,
        requestExecutor: (OkHttpClient, String) -> Response? = { client, url ->
            SafeHttp.executeGuardedGet(client, url)
        },
    ) : this({ httpClient }, accountServers, cacheDir, requestExecutor)

    private val verifiedDir: File = (cacheDir ?: Files.createTempDirectory("blossom-verified").toFile()).apply {
        mkdirs()
    }
    private val resolved = LruCache<String, File>(CACHE_SIZE)
    private val misses = LruCache<String, Long>(CACHE_SIZE)

    suspend fun resolve(rawUri: String): File? {
        resolved.get(rawUri)?.takeIf { it.isFile && it.length() > 0L }?.let { return it }
        resolved.remove(rawUri)
        misses.get(rawUri)?.let { at -> if (System.currentTimeMillis() - at < MISS_TTL_MS) return null }
        val uri = BlossomUri.parse(rawUri) ?: return null

        val targetFile = File(verifiedDir, uri.sha256)
        if (targetFile.isFile && targetFile.length() > 0L) {
            val cachedMatches = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = targetFile.readBytes()
                    bytes.size <= MAX_BLOB_BYTES && Blossom.sha256Hex(bytes).equals(uri.sha256, ignoreCase = true)
                }.getOrDefault(false)
            }
            if (cachedMatches) {
                resolved.put(rawUri, targetFile)
                return targetFile
            }
            targetFile.delete()
        }

        val servers = (uri.serverHints + accountServers()).distinct()
        val maxBytes = minOf(
            uri.sizeBytes?.takeIf { it > 0L } ?: MAX_BLOB_BYTES.toLong(),
            MAX_BLOB_BYTES.toLong()
        ).toInt()
        val hit = withContext(Dispatchers.IO) {
            for (server in servers) {
                val url = uri.candidateUrls(server) ?: continue
                fetchVerifiedFile(url, uri.sha256, targetFile, maxBytes)?.let { return@withContext it }
            }
            null
        }
        if (hit != null) {
            resolved.put(rawUri, hit)
        } else {
            misses.put(rawUri, System.currentTimeMillis())
        }
        return hit
    }

    fun clearCache() {
        resolved.evictAll()
        misses.evictAll()
        verifiedDir.listFiles()?.forEach { it.delete() }
    }

    /** GETs the blob with a strict byte cap and writes [targetFile] only after SHA-256 verification. */
    private fun fetchVerifiedFile(url: String, sha256: String, targetFile: File, maxBytes: Int): File? = runCatching {
        val response = requestExecutor(httpClient(), url) ?: return null
        response.use { resp ->
            if (!resp.isSuccessful) return null
            val bytes = SafeHttp.readBytesCapped(resp.body, maxBytes) ?: return null
            if (!Blossom.sha256Hex(bytes).equals(sha256, ignoreCase = true)) return null
            verifiedDir.mkdirs()
            val tmp = File(verifiedDir, "${sha256}.tmp-${System.nanoTime()}")
            try {
                tmp.writeBytes(bytes)
                if (targetFile.exists()) targetFile.delete()
                if (!tmp.renameTo(targetFile)) {
                    targetFile.writeBytes(bytes)
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            trimCacheIfNeeded(protectedFile = targetFile)
            targetFile.takeIf { it.isFile && it.length() > 0L }
        }
    }.getOrNull()

    private fun trimCacheIfNeeded(protectedFile: File) {
        val files = verifiedDir.listFiles()?.filter { it.isFile && !it.name.contains(".tmp-") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_CACHE_BYTES) return
        for (old in files.sortedBy { it.lastModified() }) {
            if (old.absolutePath == protectedFile.absolutePath) continue
            val len = old.length()
            if (old.delete()) {
                total -= len
                if (total <= MAX_DISK_CACHE_BYTES) break
            }
        }
    }

    companion object {
        private const val CACHE_SIZE = 200
        private const val MISS_TTL_MS = 5 * 60 * 1000L
        const val MAX_BLOB_BYTES = 25 * 1024 * 1024
        private const val MAX_DISK_CACHE_BYTES = 64L * 1024L * 1024L
    }
}
