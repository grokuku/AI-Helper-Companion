package com.aih.companion.feature.gallery

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.aih.companion.core.net.ApiResult
import com.aih.companion.data.gallery.GalleryItem
import com.aih.companion.data.gallery.GalleryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Partage d'un média : téléchargement de l'original (authentifié) dans le cache
 * de l'app, puis `ACTION_SEND` via FileProvider (aucun chemin fichier exposé).
 */
object ShareHelper {

    suspend fun shareItem(
        context: Context,
        repo: GalleryRepository,
        item: GalleryItem,
    ): ApiResult<File> {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val dest = File(dir, safeFilename(item))
        val result = withContext(Dispatchers.IO) { repo.downloadToFile(item.id, dest) }
        val file = result.valueOrNull()
        if (file != null) {
            val uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                file,
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeOf(item)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Partager").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
        return result
    }

    /** Nom de fichier sûr (pas de séparateur de chemin, pas de saut de ligne). */
    fun safeFilename(item: GalleryItem): String {
        val raw = item.filename.ifBlank { "media_${item.id}${item.ext}" }
        val cleaned = raw
            .replace('/', '_')
            .replace('\\', '_')
            .replace(':', '_')
            .replace('\n', '_')
            .replace('\r', '_')
            .trim()
        return if (cleaned.isBlank()) "media_${item.id}${item.ext}" else cleaned
    }

    fun mimeOf(item: GalleryItem): String {
        val ext = item.extBare
        if (ext.isNotEmpty()) {
            val mime: String? = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            if (mime != null && mime.isNotEmpty()) return mime
        }
        return when (item.kind) {
            "video" -> "video/*"
            "audio" -> "audio/*"
            else -> "image/*"
        }
    }
}
