package com.aih.companion.data.gallery

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.AppNet
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Endpoints `/api/media` sur un MockWebServer (aucun serveur réel). */
class GalleryApiTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var api: GalleryApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = GalleryApi(AppNet.testClient("aih_test_key"), baseUrl())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private fun enqueueJson(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    @Test
    fun liste_une_page_et_envoie_page_et_limit() {
        enqueueJson(Fixtures.MEDIA_PAGE)

        val result = api.list(GalleryFilters(), page = 1, limit = 60)
        assertTrue("liste doit réussir", result.isOk)

        val page = result.valueOrNull()
        assertNotNull(page)
        assertEquals(2, page!!.items.size)
        assertEquals(128, page.total)
        assertEquals(200, page.totalAll)
        assertTrue(page.hasMore)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/media", request.path?.substringBefore('?'))
        assertEquals("1", request.requestUrl?.queryParameter("page"))
        assertEquals("60", request.requestUrl?.queryParameter("limit"))
        assertNull("aucun filtre par défaut", request.requestUrl?.queryParameter("status"))
        assertNull("aucun filtre par défaut", request.requestUrl?.queryParameter("sort"))
        assertEquals("Bearer aih_test_key", request.getHeader("Authorization"))
    }

    @Test
    fun les_filtres_partent_en_parametres_de_requete() {
        enqueueJson("""{"items": [], "total": 0, "total_all": 0, "page": 1, "limit": 24}""")

        val filters = GalleryFilters(
            subfolders = listOf("", "a/b"),
            formats = listOf(".png"),
            tags = listOf("ciel", "nuit"),
            tagsMode = TagsMode.ALL,
            favorite = true,
            query = "chateau",
            queryScope = QueryScope.PROMPT,
            status = MediaStatus.TRASHED,
            sort = GallerySort.NAME_ASC,
        )
        val result = api.list(filters, page = 2, limit = 24)
        assertTrue(result.isOk)

        val url = server.takeRequest().requestUrl
        assertNotNull(url)
        assertEquals("2", url?.queryParameter("page"))
        assertEquals("24", url?.queryParameter("limit"))
        assertEquals(listOf("", "a/b"), url?.queryParameterValues("subfolders"))
        assertEquals(listOf(".png"), url?.queryParameterValues("formats"))
        assertEquals(listOf("ciel", "nuit"), url?.queryParameterValues("tags"))
        assertEquals("all", url?.queryParameter("tags_mode"))
        assertEquals("1", url?.queryParameter("favorite"))
        assertEquals("chateau", url?.queryParameter("q"))
        assertEquals("prompt", url?.queryParameter("q_scope"))
        assertEquals("trashed", url?.queryParameter("status"))
        assertEquals("name_asc", url?.queryParameter("sort"))
    }

    @Test
    fun limit_est_bornee_a_200() {
        enqueueJson("""{"items": [], "total": 0, "total_all": 0, "page": 1, "limit": 200}""")
        api.list(GalleryFilters(), page = 1, limit = 5000)
        assertEquals("200", server.takeRequest().requestUrl?.queryParameter("limit"))
    }

    @Test
    fun page_inferieure_a_1_est_ramenee_a_1() {
        enqueueJson("""{"items": [], "total": 0, "total_all": 0, "page": 1, "limit": 60}""")
        api.list(GalleryFilters(), page = 0, limit = 60)
        assertEquals("1", server.takeRequest().requestUrl?.queryParameter("page"))
    }

    @Test
    fun options_de_filtres() {
        enqueueJson("""{"folders": [{"subfolder": "landscape", "count": 3}], "total": 3}""")
        enqueueJson("""{"formats": [{"ext": ".png", "count": 9}], "total": 9}""")
        enqueueJson("""{"tags": [{"tag": "ciel", "count": 4}], "total": 4}""")

        val folders = api.folders(MediaStatus.COMPLETE).valueOrNull()
        val formats = api.formats(MediaStatus.COMPLETE).valueOrNull()
        val tags = api.tags(MediaStatus.TRASHED).valueOrNull()

        assertEquals(1, folders?.size)
        assertEquals("landscape", folders?.get(0)?.subfolder)
        assertEquals(".png", formats?.get(0)?.ext)
        assertEquals("ciel", tags?.get(0)?.tag)

        assertEquals("/api/media/folders", server.takeRequest().path)
        assertEquals("/api/media/formats", server.takeRequest().path)
        val tagsRequest = server.takeRequest()
        assertEquals("/api/media/tags", tagsRequest.path?.substringBefore('?'))
        assertEquals("trashed", tagsRequest.requestUrl?.queryParameter("status"))
    }

    @Test
    fun favori_envoie_un_post_json() {
        enqueueJson(Fixtures.itemJson(42, favorite = true))

        val result = api.setFavorite(42, true)
        val item = result.valueOrNull()
        assertNotNull(item)
        assertTrue(item!!.favorite)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/media/42/favorite", request.path)
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
        assertTrue(request.body.readUtf8().contains("\"favorite\":true"))
    }

    @Test
    fun corbeille_est_un_delete() {
        enqueueJson(Fixtures.itemJson(42, trashed = true))

        val item = api.trash(42).valueOrNull()
        assertNotNull(item)
        assertTrue(item!!.trashed)

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/media/42", request.path)
    }

    @Test
    fun restauration_est_un_post_sans_corps() {
        enqueueJson(Fixtures.itemJson(42))

        val item = api.restore(42).valueOrNull()
        assertNotNull(item)
        assertEquals(false, item!!.trashed)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/media/42/restore", request.path)
    }

    @Test
    fun telechargement_ecrit_le_fichier_demande() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("contenu-binaire"))

        val dest = tempFolder.newFile("dl_42.png")
        val result = api.downloadToFile(42, dest)
        assertTrue("téléchargement doit réussir", result.isOk)
        assertEquals("contenu-binaire", dest.readText())

        val request = server.takeRequest()
        assertEquals("/api/media/42/download", request.path)
        assertEquals("Bearer aih_test_key", request.getHeader("Authorization"))
    }

    @Test
    fun telechargement_en_erreur_ne_cree_pas_de_fichier_vide() {
        enqueueJson("""{"error": "média introuvable"}""", code = 404)

        val dest = tempFolder.newFile("dl_404.png")
        val result = api.downloadToFile(404, dest)
        assertTrue(result is ApiResult.HttpError)
        assertEquals(404, (result as? ApiResult.HttpError)?.code ?: -1)
        assertEquals("", dest.readText())
    }

    @Test
    fun cle_refusee_remonte_en_401() {
        enqueueJson("""{"error": "Non connecté"}""", code = 401)

        val result = api.list(GalleryFilters(), 1, 60)
        assertTrue(result is ApiResult.HttpError)
        assertTrue(result.isUnauthorized)
    }

    @Test
    fun creation_d_album_envoie_la_selection() {
        enqueueJson("""{"album": {"id": 12, "title": "Sélection"}, "skipped": []}""", code = 201)

        val id = api.createAlbum("Sélection", listOf(42, 43)).valueOrNull()
        assertEquals(12, id)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/albums", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"title\":\"Sélection\""))
        assertTrue(body.contains("[42,43]"))
    }

    @Test
    fun url_de_base_vide_donne_un_failure_sans_crash() {
        val broken = GalleryApi(AppNet.testClient("k"), "")
        val result = broken.list(GalleryFilters(), 1, 60)
        assertTrue("URL invalide ⇒ Failure", result is ApiResult.Failure)
    }
}
