package com.aih.companion.data.monitor

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.AppNet
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Endpoints `/api/comfy/monitor[/preview]` sur un MockWebServer (aucun serveur réel). */
class MonitorApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: MonitorApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = MonitorApi(AppNet.testClient("aih_test_key"), baseUrl())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private fun enqueueJson(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    // ── instantané ─────────────────────────────────────────────────────────

    @Test
    fun instantane_porte_le_bearer_et_est_parse() {
        enqueueJson(Fixtures.COMPLETE)

        val result = api.snapshot()
        assertTrue("l'instantané doit réussir", result.isOk)

        val snap = result.valueOrNull()
        assertNotNull(snap)
        assertEquals(1, snap!!.queue.runningCount)
        assertEquals(62, snap.gpu!!.utilPercent)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/comfy/monitor", request.path)
        assertEquals("Bearer aih_test_key", request.getHeader("Authorization"))
    }

    @Test
    fun relais_non_configure_remonte_le_message_du_serveur_en_503() {
        enqueueJson(
            """{"error": "Le relais de monitoring n'est pas configuré sur ce serveur (réglage « URL du pack ComfyUI »)."}""",
            code = 503,
        )

        val result = api.snapshot()
        assertTrue(result is ApiResult.HttpError)
        val error = result as ApiResult.HttpError
        assertEquals(503, error.code)
        assertTrue(
            "message serveur conservé",
            error.message.contains("relais de monitoring n'est pas configuré"),
        )
    }

    @Test
    fun cle_refusee_remonte_en_401() {
        enqueueJson("""{"error": "Non connecté"}""", code = 401)

        val result = api.snapshot()
        assertTrue(result is ApiResult.HttpError)
        assertTrue(result.isUnauthorized)
    }

    @Test
    fun panne_du_relais_502_et_504_remontent_en_http_error() {
        enqueueJson("""{"error": "Le serveur ComfyUI est injoignable."}""", code = 502)
        assertEquals(502, (api.snapshot() as? ApiResult.HttpError)?.code)

        enqueueJson("""{"error": "Le serveur ComfyUI n'a pas répondu à temps."}""", code = 504)
        assertEquals(504, (api.snapshot() as? ApiResult.HttpError)?.code)
    }

    @Test
    fun corps_illisible_devient_un_failure_sans_crash() {
        enqueueJson("ceci n'est pas du json")
        val result = api.snapshot()
        assertTrue(result is ApiResult.Failure)
    }

    @Test
    fun reseau_coupe_devient_un_failure() {
        val dead = MockWebServer()
        dead.start()
        val url = dead.url("/").toString().trimEnd('/')
        dead.shutdown()

        val result = MonitorApi(AppNet.testClient("k"), url).snapshot()
        assertTrue("serveur éteint ⇒ Failure", result is ApiResult.Failure)
    }

    @Test
    fun url_de_base_vide_donne_un_failure_sans_crash() {
        val broken = MonitorApi(AppNet.testClient("k"), "")
        assertTrue(broken.snapshot() is ApiResult.Failure)
        assertTrue(broken.preview() is ApiResult.Failure)
    }

    // ── prévisualisation ───────────────────────────────────────────────────

    @Test
    fun preview_rend_les_octets_bruts_avec_le_bearer() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01, 0x02, 0x03)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/jpeg")
                .setHeader("Cache-Control", "no-store")
                .setBody(Buffer().write(jpeg))
        )

        val result = api.preview()
        assertTrue(result.isOk)
        assertTrue("octets identiques", result.valueOrNull()!!.contentEquals(jpeg))

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/comfy/monitor/preview", request.path)
        assertEquals("Bearer aih_test_key", request.getHeader("Authorization"))
    }

    @Test
    fun preview_absente_remonte_un_404() {
        enqueueJson("""{"error": "Aucune image de prévisualisation disponible."}""", code = 404)

        val result = api.preview()
        assertTrue(result is ApiResult.HttpError)
        assertEquals(404, (result as ApiResult.HttpError).code)
    }

    @Test
    fun preview_vide_ou_en_echec_ne_rend_pas_d_octets() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        assertTrue("corps vide ⇒ Failure", api.preview() is ApiResult.Failure)

        enqueueJson("""{"error": "Le relais de monitoring n'est pas configuré."}""", code = 503)
        val relay = api.preview()
        assertEquals(503, (relay as? ApiResult.HttpError)?.code)
    }
}
