package com.wisp.app.ui.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Immutable
data class FavoriteAuthorActions(
    val favoritePubkeys: Set<String> = emptySet(),
    val onToggleFavorite: ((String) -> Unit)? = null
)

val LocalFavoriteAuthorActions = compositionLocalOf { FavoriteAuthorActions() }

object NoteImageSharer {
    private const val SHARED_IMAGES_DIR = "shared_images"
    private const val MAX_CACHED_IMAGES = 10

    suspend fun shareBitmapAsPng(context: Context, bitmap: Bitmap, eventId: String) {
        val uri = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, SHARED_IMAGES_DIR).apply { mkdirs() }
                // Prune older shared captures so cache stays bounded
                dir.listFiles()
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(MAX_CACHED_IMAGES - 1)
                    ?.forEach { runCatching { it.delete() } }

                val safeId = eventId.replace(Regex("[^a-zA-Z0-9_-]"), "").take(16).ifEmpty { "note" }
                val outFile = File(dir, "firewisp_${safeId}_${System.currentTimeMillis()}.png")
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            }.getOrNull()
        }

        if (uri == null) {
            Toast.makeText(context, "Could not export note image", Toast.LENGTH_SHORT).show()
            return
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(shareIntent, null))
        }
    }
}
