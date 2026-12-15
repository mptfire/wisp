package com.wisp.app.ui.util

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.system.Os
import android.webkit.MimeTypeMap
import com.wisp.app.ShareIntentParser
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.repo.BlossomRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shared safe media upload pipeline:
 * - Blocks `file://` URIs and `content://` URIs resolving inside app-private data.
 * - Strips EXIF/GPS metadata from static images via [MediaCompressor].
 * - Preserves `image/gif` animations without flattening to JPEG.
 * - Streams video/binary content through temp files (cleaned in `finally`) to avoid heap OOM.
 */
object MediaUploadHelper {

    data class UploadedMediaResult(
        val url: String,
        val mimeType: String,
        val ext: String,
        val dimensions: Pair<Int, Int>? = null
    )

    fun validateReadableUri(context: Context, uri: Uri) {
        if (!ShareIntentParser.isSafeSharedUri(uri, context.packageName)) {
            throw SecurityException("Unsupported or private media URI")
        }
        val dataDirPath = runCatching { context.dataDir.canonicalPath }.getOrNull() ?: return
        val cacheDirPath = runCatching { context.cacheDir.canonicalPath }.getOrNull()
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val target = Os.readlink("/proc/self/fd/${pfd.fd}")
                val canonical = runCatching { File(target).canonicalPath }.getOrNull() ?: target
                val insidePrivateData = canonical == dataDirPath || canonical.startsWith("$dataDirPath/")
                val insideCache = cacheDirPath != null &&
                    (canonical == cacheDirPath || canonical.startsWith("$cacheDirPath/"))
                if (insidePrivateData && !insideCache) {
                    throw SecurityException("Refusing to read app-private data directory")
                }
            }
        }.onFailure { err ->
            if (err is SecurityException) throw err
        }
    }

    const val MAX_IMAGE_BYTES = 25 * 1024 * 1024
    const val MAX_FILE_BYTES = 256L * 1024 * 1024

    internal fun readStreamCapped(input: java.io.InputStream, maxBytes: Int = MAX_IMAGE_BYTES): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes.toLong()) {
                throw java.io.IOException("Selected file exceeds ${maxBytes / (1024 * 1024)} MB limit")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    internal fun copyStreamCapped(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        maxBytes: Long = MAX_FILE_BYTES
    ): Long {
        val buf = ByteArray(16_384)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw java.io.IOException("Selected file exceeds ${maxBytes / (1024 * 1024)} MB limit")
            }
            output.write(buf, 0, n)
        }
        return total
    }

    fun openUriBytes(context: Context, uri: Uri, maxBytes: Int = MAX_IMAGE_BYTES): ByteArray {
        val resolver = context.contentResolver
        var lastError: Throwable? = null
        runCatching {
            resolver.openInputStream(uri)?.use { return readStreamCapped(it, maxBytes) }
        }.onFailure { lastError = it }

        runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.createInputStream().use { return readStreamCapped(it, maxBytes) }
            }
        }.onFailure { lastError = it }

        runCatching {
            resolver.openTypedAssetFileDescriptor(uri, "*/*", null)?.use { afd ->
                afd.createInputStream().use { return readStreamCapped(it, maxBytes) }
            }
        }.onFailure { lastError = it }

        val err = lastError
        if (err is java.io.FileNotFoundException) {
            throw java.io.IOException(
                "Couldn't read that file on device (missing or cloud-only). Save it locally or pick another photo.",
                err
            )
        }
        throw java.io.IOException(err?.message ?: "Cannot read file", err)
    }

    fun copyUriToTempFile(context: Context, uri: Uri, ext: String, maxBytes: Long = MAX_FILE_BYTES): File {
        context.cacheDir.mkdirs()
        val tmp = File.createTempFile("upload_", ".$ext", context.cacheDir)
        val resolver = context.contentResolver
        var lastError: Throwable? = null

        val copied = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> copyStreamCapped(input, output, maxBytes) }
                true
            } ?: false
        }.onFailure { lastError = it }.getOrDefault(false)
        if (copied) return tmp

        val copiedAfd = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.createInputStream().use { input ->
                    tmp.outputStream().use { output -> copyStreamCapped(input, output, maxBytes) }
                }
                true
            } ?: false
        }.onFailure { lastError = it }.getOrDefault(false)
        if (copiedAfd) return tmp

        val copiedTyped = runCatching {
            resolver.openTypedAssetFileDescriptor(uri, "*/*", null)?.use { afd ->
                afd.createInputStream().use { input ->
                    tmp.outputStream().use { output -> copyStreamCapped(input, output, maxBytes) }
                }
                true
            } ?: false
        }.onFailure { lastError = it }.getOrDefault(false)
        if (copiedTyped) return tmp

        tmp.delete()
        val err = lastError
        if (err is java.io.FileNotFoundException) {
            throw java.io.IOException(
                "Couldn't read that file on device (missing or cloud-only). Save it locally or pick another photo.",
                err
            )
        }
        throw java.io.IOException(err?.message ?: "Cannot read file", err)
    }

    suspend fun uploadUri(
        context: Context,
        uri: Uri,
        blossomRepo: BlossomRepository,
        signer: NostrSigner? = null
    ): UploadedMediaResult = withContext(Dispatchers.IO) {
        validateReadableUri(context, uri)
        val resolver = context.contentResolver
        val reportedMime = resolver.getType(uri) ?: "application/octet-stream"
        val headerMime = if (reportedMime == "application/octet-stream") {
            runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    val head = ByteArray(16)
                    val n = input.read(head)
                    if (n > 0) MediaCompressor.sniffImageMime(head.copyOf(n)) else null
                }
            }.getOrNull()
        } else null
        val rawMime = headerMime ?: reportedMime
        val rawExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(rawMime) ?: "bin"

        when {
            rawMime == "image/gif" -> {
                val bytes = openUriBytes(context, uri)
                val url = blossomRepo.uploadMedia(bytes, "image/gif", "gif", signer)
                UploadedMediaResult(url = url, mimeType = "image/gif", ext = "gif")
            }
            rawMime.startsWith("image/") -> {
                val rawBytes = openUriBytes(context, uri)
                val compressed = MediaCompressor.compressForContent(rawBytes, rawMime)
                val url = blossomRepo.uploadMedia(compressed.bytes, compressed.mimeType, compressed.ext, signer)
                UploadedMediaResult(url = url, mimeType = compressed.mimeType, ext = compressed.ext)
            }
            else -> {
                val tmp = copyUriToTempFile(context, uri, rawExt)
                try {
                    val dims = if (rawMime.startsWith("video/")) extractVideoDimensions(tmp) else null
                    val url = blossomRepo.uploadMediaFile(tmp, rawMime, rawExt, signer)
                    UploadedMediaResult(url = url, mimeType = rawMime, ext = rawExt, dimensions = dims)
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    internal fun extractVideoDimensions(file: File): Pair<Int, Int>? = try {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            if (w != null && h != null && w > 0 && h > 0) w to h else null
        } finally {
            retriever.release()
        }
    } catch (_: Exception) {
        null
    }
}
