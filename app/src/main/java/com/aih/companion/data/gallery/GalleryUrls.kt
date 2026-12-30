package com.aih.companion.data.gallery

import com.aih.companion.core.net.Http

/** Tailles de vignette acceptées par le serveur (bornées à {128, 256, 512}). */
enum class ThumbSize(val px: Int) {
    SMALL(128),
    GRID(256),
    VIEWER(512),
}

/**
 * Construction des URL d'images : le serveur renvoie des chemins relatifs, on
 * les préfixe avec l'URL de base configurée.
 */
object GalleryUrls {

    /** URL de la vignette d'un média, à la taille demandée. */
    fun thumb(baseUrl: String, item: GalleryItem, size: ThumbSize = ThumbSize.GRID): String {
        val path = item.thumb.ifBlank { "/api/media/${item.id}/thumbnail" }
        return Http.buildUrl(baseUrl, path, listOf("size" to size.px.toString()))
    }

    /** Variante par identifiant (sans DTO) — utilisée quand seule l'identité est connue. */
    fun thumbById(baseUrl: String, id: Int, size: ThumbSize = ThumbSize.GRID, rev: Int = 0): String {
        val query = ArrayList<Pair<String, String>>(2)
        query.add("size" to size.px.toString())
        if (rev > 0) query.add("v" to rev.toString())
        return Http.buildUrl(baseUrl, "/api/media/$id/thumbnail", query)
    }

    /** URL de l'original (`/download`). */
    fun original(baseUrl: String, item: GalleryItem): String {
        val path = item.url.ifBlank { "/api/media/${item.id}/download" }
        return Http.absolute(baseUrl, path)
    }

    /** URL de l'original par identifiant. */
    fun originalById(baseUrl: String, id: Int): String =
        Http.absolute(baseUrl, "/api/media/$id/download")
}
