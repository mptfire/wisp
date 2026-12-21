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
                val rawBytes = openUriBytes(context, uri)
                val sanitized = stripGifMetadata(rawBytes)
                val url = blossomRepo.uploadMedia(sanitized, "image/gif", "gif", signer)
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
                var remuxed: File? = null
                try {
                    val uploadFile = if (rawMime.startsWith("video/")) {
                        stripVideoMetadataIfPossible(tmp, context.cacheDir, rawExt).also {
                            if (it !== tmp) remuxed = it
                        }
                    } else tmp
                    val dims = if (rawMime.startsWith("video/")) extractVideoDimensions(uploadFile) else null
                    val url = blossomRepo.uploadMediaFile(uploadFile, rawMime, rawExt, signer)
                    UploadedMediaResult(url = url, mimeType = rawMime, ext = rawExt, dimensions = dims)
                } finally {
                    remuxed?.delete()
                    tmp.delete()
                }
            }
        }
    }

    /**
     * F-161: Pure-Kotlin GIF block sanitizer. Strips Comment Extensions (0x21 0xFE) and
     * non-animation Application Extensions (e.g. XMP DataXMP, ICC profiles) while preserving
     * NETSCAPE2.0 / ANIMEXTS1.0 looping and every frame intact.
     */
    internal fun stripGifMetadata(bytes: ByteArray): ByteArray {
        if (bytes.size < 14) return bytes
        val header = String(bytes, 0, 6, Charsets.US_ASCII)
        if (header != "GIF87a" && header != "GIF89a") return bytes
        val out = java.io.ByteArrayOutputStream(bytes.size)
        var pos = 0
        // Header (6) + Logical Screen Descriptor (7)
        val packed = bytes[10].toInt() and 0xFF
        val gctSize = if ((packed and 0x80) != 0) 3 * (1 shl ((packed and 0x07) + 1)) else 0
        val afterGct = 13 + gctSize
        if (afterGct > bytes.size) return bytes
        out.write(bytes, 0, afterGct)
        pos = afterGct

        fun skipSubBlocks(start: Int): Int {
            var p = start
            while (p < bytes.size) {
                val len = bytes[p].toInt() and 0xFF
                p++
                if (len == 0) return p
                if (p + len > bytes.size) return bytes.size
                p += len
            }
            return p
        }

        while (pos < bytes.size) {
            val blockType = bytes[pos].toInt() and 0xFF
            when (blockType) {
                0x3B -> { // Trailer
                    out.write(0x3B)
                    return out.toByteArray()
                }
                0x2C -> { // Image Descriptor
                    if (pos + 10 > bytes.size) return bytes
                    val imgPacked = bytes[pos + 9].toInt() and 0xFF
                    val lctSize = if ((imgPacked and 0x80) != 0) 3 * (1 shl ((imgPacked and 0x07) + 1)) else 0
                    val lzwStart = pos + 10 + lctSize
                    if (lzwStart + 1 > bytes.size) return bytes
                    val next = skipSubBlocks(lzwStart + 1)
                    out.write(bytes, pos, next - pos)
                    pos = next
                }
                0x21 -> { // Extension block
                    if (pos + 2 > bytes.size) return bytes
                    val label = bytes[pos + 1].toInt() and 0xFF
                    when (label) {
                        0xFE -> { // Comment Extension -> DROP
                            pos = skipSubBlocks(pos + 2)
                        }
                        0xFF -> { // Application Extension -> keep ONLY NETSCAPE2.0 / ANIMEXTS1.0
                            if (pos + 3 > bytes.size) return bytes
                            val appBlockSize = bytes[pos + 2].toInt() and 0xFF
                            val appId = if (appBlockSize == 11 && pos + 14 <= bytes.size) {
                                String(bytes, pos + 3, 11, Charsets.US_ASCII)
                            } else ""
                            val next = skipSubBlocks(pos + 2)
                            if (appId == "NETSCAPE2.0" || appId == "ANIMEXTS1.0") {
                                out.write(bytes, pos, next - pos)
                            }
                            pos = next
                        }
                        else -> { // Graphic Control Extension (0xF9), Plain Text (0x01), etc. -> keep
                            val next = skipSubBlocks(pos + 2)
                            out.write(bytes, pos, next - pos)
                            pos = next
                        }
                    }
                }
                else -> return bytes
            }
        }
        return out.toByteArray()
    }

    /**
     * F-161: Remux MP4/MOV video via Android MediaExtractor + MediaMuxer to strip container
     * GPS/location/device metadata atoms while explicitly preserving video rotation orientation.
     * Falls back safely to [inputFile] on unsupported containers.
     */
    internal fun stripVideoMetadataIfPossible(inputFile: File, cacheDir: File, ext: String): File {
        val lowerExt = ext.lowercase()
        if (lowerExt != "mp4" && lowerExt != "mov" && lowerExt != "m4v") return inputFile
        val outFile = File.createTempFile("upload_clean_", ".mp4", cacheDir)
        var extractor: android.media.MediaExtractor? = null
        var muxer: android.media.MediaMuxer? = null
        return try {
            val rotation = try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(inputFile.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally {
                    retriever.release()
                }
            } catch (_: Exception) { 0 }

            extractor = android.media.MediaExtractor().apply { setDataSource(inputFile.absolutePath) }
            val trackCount = extractor.trackCount
            if (trackCount <= 0) {
                outFile.delete()
                return inputFile
            }
            muxer = android.media.MediaMuxer(outFile.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (rotation == 90 || rotation == 180 || rotation == 270) {
                muxer.setOrientationHint(rotation)
            }
            val indexMap = HashMap<Int, Int>()
            var maxBufferSize = 256 * 1024
            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    indexMap[i] = muxer.addTrack(format)
                    if (format.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(maxBufferSize, format.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                }
            }
            if (indexMap.isEmpty()) {
                outFile.delete()
                return inputFile
            }
            muxer.start()
            val buf = java.nio.ByteBuffer.allocate(maxBufferSize.coerceAtMost(4 * 1024 * 1024))
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val size = extractor.readSampleData(buf, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime
                info.flags = if ((extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                indexMap[trackIndex]?.let { dstTrack -> muxer.writeSampleData(dstTrack, buf, info) }
                extractor.advance()
            }
            muxer.stop()
            if (outFile.length() > 0L) outFile else {
                outFile.delete()
                inputFile
            }
        } catch (_: Throwable) {
            outFile.delete()
            inputFile
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor?.release() }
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
