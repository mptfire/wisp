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

    suspend fun uploadUri(
        context: Context,
        uri: Uri,
        blossomRepo: BlossomRepository,
        signer: NostrSigner? = null
    ): UploadedMediaResult = withContext(Dispatchers.IO) {
        validateReadableUri(context, uri)
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri) ?: "application/octet-stream"
        val rawExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(rawMime) ?: "bin"

        when {
            rawMime == "image/gif" -> {
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw Exception("Cannot read file")
                val url = blossomRepo.uploadMedia(bytes, "image/gif", "gif", signer)
                UploadedMediaResult(url = url, mimeType = "image/gif", ext = "gif")
            }
            rawMime.startsWith("image/") -> {
                val rawBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw Exception("Cannot read file")
                val compressed = MediaCompressor.compressForContent(rawBytes, rawMime)
                val url = blossomRepo.uploadMedia(compressed.bytes, compressed.mimeType, compressed.ext, signer)
                UploadedMediaResult(url = url, mimeType = compressed.mimeType, ext = compressed.ext)
            }
            else -> {
                val tmp = File.createTempFile("upload_", ".$rawExt", context.cacheDir)
                try {
                    resolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw Exception("Cannot read file")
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
