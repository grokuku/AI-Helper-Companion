package com.aih.companion.data.gallery

import com.aih.companion.core.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Construction des URL : préfixage de l'URL de base sur les chemins relatifs. */
class GalleryUrlsTest {

    private val base = "http://192.168.1.100:5000"

    @Test
    fun normalisation_de_l_url_de_base() {
        assertEquals("http://host:5000", Http.normalizeBase("  http://host:5000/  "))
        assertEquals("http://host:5000", Http.normalizeBase("http://host:5000"))
    }

    @Test
    fun url_absolue_laisse_une_url_deja_complete_inchangee() {
        assertEquals(
            "https://cdn.example/a.png",
            Http.absolute(base, "https://cdn.example/a.png"),
        )
    }

    @Test
    fun vignette_prefixee_avec_la_taille_demandee() {
        val item = item(id = 42, thumb = "/api/media/42/thumbnail?v=2")

        assertEquals(
            "$base/api/media/42/thumbnail?v=2&size=256",
            GalleryUrls.thumb(base, item, ThumbSize.GRID),
        )
        assertEquals(
            "$base/api/media/42/thumbnail?v=2&size=512",
            GalleryUrls.thumb(base, item, ThumbSize.VIEWER),
        )
        assertEquals(
            "$base/api/media/42/thumbnail?v=2&size=128",
            GalleryUrls.thumb(base, item, ThumbSize.SMALL),
        )
    }

    @Test
    fun vignette_sans_url_relative_retombe_sur_l_identifiant() {
        val item = item(id = 7, thumb = "")
        assertEquals(
            "$base/api/media/7/thumbnail?size=256",
            GalleryUrls.thumb(base, item, ThumbSize.GRID),
        )
        assertEquals(
            "$base/api/media/7/thumbnail?size=512&v=3",
            GalleryUrls.thumbById(base, 7, ThumbSize.VIEWER, rev = 3),
        )
    }

    @Test
    fun original_prefixe_avec_l_url_de_base() {
        val item = item(id = 42, url = "/api/media/42/download")
        assertEquals("$base/api/media/42/download", GalleryUrls.original(base, item))
        assertEquals(
            "$base/api/media/42/download",
            GalleryUrls.originalById(base, 42),
        )
    }

    @Test
    fun l_url_de_base_avec_slash_final_ne_double_pas_le_separateur() {
        val item = item(id = 1, url = "/api/media/1/download")
        assertEquals(
            "http://host:5000/api/media/1/download",
            GalleryUrls.original("http://host:5000/", item),
        )
    }

    @Test
    fun query_parameters_sont_ajoutes_et_echappes() {
        val url = Http.buildUrl(
            base,
            "/api/media",
            listOf(
                "page" to "1",
                "limit" to "60",
                "subfolders" to "a/b",
                "q" to "un deux",
            ),
        )

        assertTrue("l'URL garde la base" , url.startsWith("$base/api/media?"))
        val parsed = url.toHttpUrl()
        assertEquals("1", parsed.queryParameter("page"))
        assertEquals("60", parsed.queryParameter("limit"))
        assertEquals("a/b", parsed.queryParameter("subfolders"))
        assertEquals("un deux", parsed.queryParameter("q"))
        assertTrue("un espace ne doit jamais rester brut", !url.contains(" "))
    }

    @Test
    fun une_valeur_vide_produit_un_parametre_vide() {
        assertEquals(
            "$base/api/media?subfolders=",
            Http.buildUrl(base, "/api/media", listOf("subfolders" to "")),
        )
    }

    private fun item(
        id: Int,
        url: String = "",
        thumb: String = "",
    ) = GalleryItem(
        id = id,
        filename = "img$id.png",
        subfolder = "",
        ext = ".png",
        size = 1024L,
        url = url,
        thumb = thumb,
        thumbRev = 0,
        thumbAvailable = true,
        createdAt = "2026-12-30T10:00:00",
        kind = "image",
        durationMs = null,
        favorite = false,
        tags = emptyList(),
        hasPrompt = false,
        hasWorkflow = false,
        hasEdits = false,
        hasEdition = false,
        status = "complete",
        trashed = false,
    )
}
