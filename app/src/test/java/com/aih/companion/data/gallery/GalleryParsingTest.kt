package com.aih.companion.data.gallery

import com.aih.companion.feature.gallery.formatDuration
import com.aih.companion.feature.gallery.formatSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsing des réponses `/api/media` (fixtures figées, aucun réseau). */
class GalleryParsingTest {

    @Test
    fun page_complete_est_parsee() {
        val page = GalleryPage.parse(Fixtures.MEDIA_PAGE)

        assertEquals(2, page.items.size)
        assertEquals(128, page.total)
        assertEquals(200, page.totalAll)
        assertEquals(1, page.page)
        assertEquals(60, page.limit)
        assertTrue("page 1 × 60 < 128 ⇒ has_more", page.hasMore)

        val first = page.items[0]
        assertEquals(42, first.id)
        assertEquals("sunset.png", first.filename)
        assertEquals("landscape", first.subfolder)
        assertEquals(".png", first.ext)
        assertEquals("png", first.extBare)
        assertEquals(1_234_567L, first.size)
        assertEquals("/api/media/42/download", first.url)
        assertEquals("/api/media/42/thumbnail?v=2", first.thumb)
        assertEquals(2, first.thumbRev)
        assertTrue(first.thumbAvailable)
        assertEquals("2026-12-30T11:49:00", first.createdAt)
        assertEquals("image", first.kind)
        assertTrue(first.isImage)
        assertNull("duration_ms null pour une image", first.durationMs)
        assertTrue(first.favorite)
        assertEquals(listOf("ciel", "nuit"), first.tags)
        assertTrue(first.hasPrompt)
        assertFalse(first.hasWorkflow)
        assertFalse(first.hasEdits)
        assertFalse(first.hasEdition)
        assertEquals("complete", first.status)
        assertFalse(first.trashed)

        val second = page.items[1]
        assertEquals(43, second.id)
        assertEquals("clip.mp4", second.filename)
        assertEquals("video", second.kind)
        assertTrue(second.isVideo)
        assertEquals(4200L, second.durationMs)
        assertFalse(second.thumbAvailable)
        assertTrue(second.trashed)
        assertEquals("trashed", second.status)
        assertTrue(second.tags.isEmpty())
    }

    @Test
    fun derniere_page_n_a_pas_de_suite() {
        val raw = """
            {"items": [${Fixtures.itemJson(1)}], "total": 61, "total_all": 90, "page": 2, "limit": 60}
        """.trimIndent()
        val page = GalleryPage.parse(raw)
        assertEquals(1, page.items.size)
        assertFalse("2 × 60 ≥ 61 ⇒ plus rien après", page.hasMore)
    }

    @Test
    fun page_vide_n_a_pas_de_suite() {
        val page = GalleryPage.parse("""{"items": [], "total": 0, "total_all": 0, "page": 1, "limit": 60}""")
        assertTrue(page.items.isEmpty())
        assertFalse("une page vide ne doit jamais relancer de pagination", page.hasMore)
    }

    @Test
    fun champs_absents_retombent_sur_des_valeurs_sures() {
        val page = GalleryPage.parse("""{"items": [{"id": 5, "filename": "a.png"}], "total": 1, "page": 1, "limit": 60}""")
        val item = page.items[0]
        assertEquals(5, item.id)
        assertEquals("", item.url)
        assertEquals("", item.thumb)
        assertEquals("image", item.kind)
        assertTrue("thumb_available vaut true par défaut", item.thumbAvailable)
        assertEquals("complete", item.status)
        assertTrue(item.tags.isEmpty())
        assertFalse(item.favorite)
        assertEquals("total_all retombe sur total", 1, page.totalAll)
    }

    @Test
    fun options_de_filtres_sont_parsees() {
        val folders = FolderCount.parseList("""{"folders": [{"subfolder": "", "count": 3}, {"subfolder": "a/b", "count": 2}], "total": 5}""")
        assertEquals(2, folders.size)
        assertEquals("(racine)", folders[0].label)
        assertEquals("a/b", folders[1].subfolder)
        assertEquals(2, folders[1].count)

        val formats = FormatCount.parseList("""{"formats": [{"ext": ".png", "count": 7}], "total": 7}""")
        assertEquals(1, formats.size)
        assertEquals(".png", formats[0].ext)
        assertEquals(7, formats[0].count)

        val tags = TagCount.parseList("""{"tags": [{"tag": "ciel", "count": 4}, {"tag": "nuit", "count": 1}], "total": 5}""")
        assertEquals(2, tags.size)
        assertEquals("ciel", tags[0].tag)
        assertEquals(4, tags[0].count)
    }

    @Test
    fun options_vides_ne_cassent_rien() {
        assertTrue(FolderCount.parseList("""{"folders": [], "total": 0}""").isEmpty())
        assertTrue(FormatCount.parseList("""{}""").isEmpty())
        assertTrue(TagCount.parseList("""{"tags": null}""").isEmpty())
    }

    @Test
    fun filtres_par_defaut_n_envoient_aucun_parametre() {
        assertTrue(GalleryFilters().toQueryParams().isEmpty())
        assertEquals(0, GalleryFilters().activeCount)
    }

    @Test
    fun filtres_actifs_sont_traduits_en_parametres_serveur() {
        val filters = GalleryFilters(
            subfolders = listOf("", "a/b"),
            formats = listOf(".png"),
            tags = listOf("ciel", "nuit"),
            tagsMode = TagsMode.ALL,
            favorite = true,
            query = "chateau",
            queryScope = QueryScope.ALL,
            status = MediaStatus.TRASHED,
            sort = GallerySort.SIZE_DESC,
            hasWorkflow = true,
            hasPrompt = false,
        )
        val pairs = filters.toQueryParams()
        // Les filtres MULTI sont répétés (`?tags=a&tags=b`) : `toMap()` n'en garde
        // qu'une valeur, on lit donc les paires brutes pour ces clés-là.
        val params = pairs.toMap()
        fun all(key: String): List<String> = pairs.filter { it.first == key }.map { it.second }

        assertEquals(listOf("", "a/b"), all("subfolders"))
        assertEquals(".png", params["formats"])
        assertEquals(listOf("ciel", "nuit"), all("tags"))
        assertEquals("all", params["tags_mode"])
        assertEquals("1", params["favorite"])
        assertEquals("chateau", params["q"])
        assertEquals("all", params["q_scope"])
        assertEquals("trashed", params["status"])
        assertEquals("size_desc", params["sort"])
        assertEquals("1", params["has_workflow"])
        assertEquals("0", params["has_prompt"])
        assertTrue("tags_mode=any est le défaut serveur : jamais envoyé", GalleryFilters(tags = listOf("x")).toQueryParams().toMap()["tags_mode"] == null)
        assertEquals("le dossier racine est un paramètre vide", 2, all("subfolders").size)
    }

    @Test
    fun bascule_des_filtres_multi_valeurs() {
        val base = GalleryFilters()
        val withFolder = base.toggleFolder("a/b")
        assertEquals(listOf("a/b"), withFolder.subfolders)
        assertTrue(withFolder.toggleFolder("a/b").subfolders.isEmpty())

        assertEquals(listOf(".png"), base.toggleFormat(".png").formats)
        assertEquals(listOf("ciel"), base.toggleTag("ciel").tags)
        assertEquals(3, withFolder.toggleFormat(".png").toggleTag("ciel").activeCount)
    }

    @Test
    fun effacer_conserve_le_tri_et_le_statut() {
        val filters = GalleryFilters(
            subfolders = listOf("a"),
            tags = listOf("ciel"),
            favorite = true,
            query = "x",
            sort = GallerySort.NAME_ASC,
            status = MediaStatus.TRASHED,
        )
        val cleared = filters.cleared()
        assertEquals(GallerySort.NAME_ASC, cleared.sort)
        assertEquals(MediaStatus.TRASHED, cleared.status)
        assertTrue(cleared.subfolders.isEmpty())
        assertTrue(cleared.tags.isEmpty())
        assertNull(cleared.favorite)
        assertEquals("", cleared.query)
    }

    @Test
    fun enums_se_relisent_depuis_l_api() {
        assertEquals(GallerySort.NAME_DESC, GallerySort.fromApi("name_desc"))
        assertEquals(GallerySort.CREATED_DESC, GallerySort.fromApi("inconnu"))
        assertEquals(MediaStatus.TRASHED, MediaStatus.fromApi("trashed"))
        assertEquals(MediaStatus.COMPLETE, MediaStatus.fromApi(null))
        assertEquals(TagsMode.ALL, TagsMode.fromApi("all"))
        assertEquals(QueryScope.PROMPT, QueryScope.fromApi("prompt"))
    }

    @Test
    fun taille_et_duree_sont_lisibles() {
        assertEquals("0 o", formatSize(0))
        assertEquals("512 o", formatSize(512))
        assertEquals("2 Ko", formatSize(2048))
        assertEquals("1.5 Mo", formatSize(1_572_864))
        assertEquals("1:05", formatDuration(65_000))
        assertEquals("", formatDuration(null))
    }
}

/** Fixtures partagées (contrat `/api/media`). */
object Fixtures {

    fun itemJson(
        id: Int,
        favorite: Boolean = false,
        trashed: Boolean = false,
    ): String = """
        {"id": $id, "filename": "img$id.png", "subfolder": "", "ext": ".png", "size": ${1024 * id},
         "url": "/api/media/$id/download", "thumb": "/api/media/$id/thumbnail", "thumb_rev": 0,
         "thumb_available": true, "created_at": "2026-12-30T10:00:00", "kind": "image",
         "duration_ms": null, "favorite": $favorite, "tags": [], "has_prompt": false,
         "has_workflow": false, "has_edits": false, "has_edition": false,
         "status": "${if (trashed) "trashed" else "complete"}", "trashed": $trashed}
    """.trimIndent()

    val MEDIA_PAGE: String = """
        {
          "items": [
            {"id": 42, "filename": "sunset.png", "subfolder": "landscape", "ext": ".png",
             "size": 1234567, "url": "/api/media/42/download",
             "thumb": "/api/media/42/thumbnail?v=2", "thumb_rev": 2, "thumb_available": true,
             "created_at": "2026-12-30T11:49:00", "kind": "image", "duration_ms": null,
             "favorite": true, "tags": ["ciel", "nuit"], "has_prompt": true, "has_workflow": false,
             "has_edits": false, "has_edition": false, "status": "complete", "trashed": false},
            {"id": 43, "filename": "clip.mp4", "subfolder": "videos", "ext": ".mp4",
             "size": 9999999, "url": "/api/media/43/download",
             "thumb": "/api/media/43/thumbnail", "thumb_rev": 0, "thumb_available": false,
             "created_at": "2026-12-29T08:00:00", "kind": "video", "duration_ms": 4200,
             "favorite": false, "tags": [], "has_prompt": false, "has_workflow": true,
             "has_edits": false, "has_edition": true, "status": "trashed", "trashed": true}
          ],
          "total": 128,
          "total_all": 200,
          "page": 1,
          "limit": 60
        }
    """.trimIndent()
}
