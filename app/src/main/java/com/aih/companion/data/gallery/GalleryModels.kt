package com.aih.companion.data.gallery

import com.aih.companion.core.net.Json
import org.json.JSONObject

/**
 * Un média de la galerie (`GET /api/media`).
 *
 * Les URLs [url] et [thumb] sont RELATIVES (`/api/media/<id>/download`) : le
 * préfixage par l'URL de base est fait par [GalleryUrls], pas ici — le DTO
 * reste le reflet fidèle du contrat serveur.
 */
data class GalleryItem(
    val id: Int,
    val filename: String,
    val subfolder: String,
    val ext: String,
    val size: Long,
    val url: String,
    val thumb: String,
    val thumbRev: Int,
    val thumbAvailable: Boolean,
    val createdAt: String,
    val kind: String,
    val durationMs: Long?,
    val favorite: Boolean,
    val tags: List<String>,
    val hasPrompt: Boolean,
    val hasWorkflow: Boolean,
    val hasEdits: Boolean,
    val hasEdition: Boolean,
    val status: String,
    val trashed: Boolean,
) {
    val isImage: Boolean get() = kind == "image"
    val isVideo: Boolean get() = kind == "video"
    val isAudio: Boolean get() = kind == "audio"

    /** Extension sans le point initial (pour MimeTypeMap / noms de fichier). */
    val extBare: String get() = ext.trimStart('.').lowercase()

    companion object {
        fun parse(obj: JSONObject): GalleryItem = GalleryItem(
            id = Json.int(obj, "id"),
            filename = Json.str(obj, "filename"),
            subfolder = Json.str(obj, "subfolder"),
            ext = Json.str(obj, "ext"),
            size = Json.long(obj, "size"),
            url = Json.str(obj, "url"),
            thumb = Json.str(obj, "thumb"),
            thumbRev = Json.int(obj, "thumb_rev"),
            thumbAvailable = Json.bool(obj, "thumb_available", true),
            createdAt = Json.str(obj, "created_at"),
            kind = Json.str(obj, "kind", "image"),
            durationMs = Json.longOrNull(obj, "duration_ms"),
            favorite = Json.bool(obj, "favorite"),
            tags = Json.strings(obj, "tags"),
            hasPrompt = Json.bool(obj, "has_prompt"),
            hasWorkflow = Json.bool(obj, "has_workflow"),
            hasEdits = Json.bool(obj, "has_edits"),
            hasEdition = Json.bool(obj, "has_edition"),
            status = Json.str(obj, "status", "complete"),
            trashed = Json.bool(obj, "trashed"),
        )
    }
}

/** Une page de la galerie : `{items, total, total_all, page, limit}`. */
data class GalleryPage(
    val items: List<GalleryItem>,
    val total: Int,
    val totalAll: Int,
    val page: Int,
    val limit: Int,
    val hasMore: Boolean,
) {
    companion object {

        fun parse(raw: String): GalleryPage {
            val obj = Json.parseObject(raw)
            val items = Json.objects(Json.optArray(obj, "items")).map { GalleryItem.parse(it) }
            val page = Json.int(obj, "page", 1)
            val total = Json.int(obj, "total", items.size)
            val limit = Json.int(obj, "limit", if (page > 1) items.size else 0)
            // `has_more` n'est pas renvoyé par le serveur : on le déduit du
            // couple (page, limit) et du total, en refusant une page vide pour
            // ne jamais boucler à l'infini.
            val hasMore = items.isNotEmpty() && limit > 0 && page * limit < total
            return GalleryPage(
                items = items,
                total = total,
                totalAll = Json.int(obj, "total_all", total),
                page = page,
                limit = limit,
                hasMore = hasMore,
            )
        }
    }
}

/** `GET /api/media/folders` → `{folders: [{subfolder, count}], total}`. */
data class FolderCount(val subfolder: String, val count: Int) {
    /** Libellé affichable : la racine a un subfolder vide. */
    val label: String get() = subfolder.ifBlank { "(racine)" }

    companion object {
        fun parseList(raw: String): List<FolderCount> {
            val obj = Json.parseObject(raw)
            return Json.objects(Json.optArray(obj, "folders")).map {
                FolderCount(Json.str(it, "subfolder"), Json.int(it, "count"))
            }
        }
    }
}

/** `GET /api/media/formats` → `{formats: [{ext, count}], total}`. */
data class FormatCount(val ext: String, val count: Int) {
    val label: String get() = ext.ifBlank { "(sans ext.)" }

    companion object {
        fun parseList(raw: String): List<FormatCount> {
            val obj = Json.parseObject(raw)
            return Json.objects(Json.optArray(obj, "formats")).map {
                FormatCount(Json.str(it, "ext"), Json.int(it, "count"))
            }
        }
    }
}

/** `GET /api/media/tags` → `{tags: [{tag, count}], total}`. */
data class TagCount(val tag: String, val count: Int) {
    companion object {
        fun parseList(raw: String): List<TagCount> {
            val obj = Json.parseObject(raw)
            return Json.objects(Json.optArray(obj, "tags")).map {
                TagCount(Json.str(it, "tag"), Json.int(it, "count"))
            }
        }
    }
}
