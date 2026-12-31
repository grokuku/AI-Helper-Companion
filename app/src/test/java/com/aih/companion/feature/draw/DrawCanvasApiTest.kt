package com.aih.companion.feature.draw

import com.aih.companion.core.net.ApiResult
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Appels HTTP du dessin natif (MockWebServer) : se signaler, lire la session /
 * la cible, récupérer l'image de départ, envoyer le PNG en multipart.
 */
class DrawCanvasApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: DrawCanvasApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = DrawCanvasApi(
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(path: String): String = server.url(path).toString()

    /** Client « relais » distinct (Bearer) pour la route de session de l'app. */
    private fun relayApi(bearer: String): DrawCanvasApi {
        val authed = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("Authorization", "Bearer $bearer")
                    .build()
                chain.proceed(request)
            }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        return DrawCanvasApi(client = apiClientNoBearer, relayClient = authed)
    }

    private val apiClientNoBearer: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> okValue(result: ApiResult<T>): T = (result as ApiResult.Ok<T>).value

    // ── ouverture : l'image de la session (elle CONNECTE la session) ────────

    @Test
    fun l_image_connecte_la_session_et_rend_ses_octets_sans_bearer() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(png)))
        val result = api.fetchImage(url("/aih/draw/tok123/image"))
        assertArrayEquals(png, okValue(result))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/aih/draw/tok123/image", request.path)
        assertEquals("aucun Bearer sur la route du dessin", null, request.getHeader("Authorization"))
    }

    @Test
    fun un_204_est_un_canvas_vierge_pas_une_erreur() {
        server.enqueue(MockResponse().setResponseCode(204))
        val result = api.fetchImage(url("/api/comfy/draw/tok123/image"))
        assertTrue(result is ApiResult.Ok<*>)
        assertNull("204 ⇒ aucune image ⇒ canvas vierge", okValue(result))
    }

    @Test
    fun un_404_ou_un_410_de_l_image_est_une_erreur_http_qualifiee() {
        server.enqueue(MockResponse().setResponseCode(410).setBody("""{"error":"cette session de dessin a expiré"}"""))
        val expired = api.fetchImage(url("/aih/draw/tok123/image"))
        assertTrue(expired is ApiResult.HttpError)
        assertEquals(410, (expired as ApiResult.HttpError).code)
        assertTrue(expired.message.contains("expiré"))

        server.enqueue(
            MockResponse().setResponseCode(502)
                .setHeader("X-AIH-Reason", "pack_unreachable")
                .setBody("""{"error":"pack injoignable"}""")
        )
        val relayed = api.fetchImage(url("/api/comfy/draw/tok123/image"))
        assertEquals("pack_unreachable", (relayed as ApiResult.HttpError).reason)
    }

    @Test
    fun un_404_du_pack_en_direct_garde_le_message_du_pack() {
        // Jeton inconnu du pack (node relancée) : le corps JSON explique, et
        // l'écran doit pouvoir le montrer (sinon 404 du pack et 404 d'un portail
        // se ressemblent).
        server.enqueue(
            MockResponse().setResponseCode(404)
                .setBody("""{"error":"session de dessin introuvable","state":"missing"}""")
        )
        val result = api.fetchImage(url("/aih/draw/tok123/image"))
        assertTrue(result is ApiResult.HttpError)
        val error = result as ApiResult.HttpError
        assertEquals(404, error.code)
        assertTrue("le corps du pack est conservé", error.message.contains("introuvable"))
        assertNull("aucun motif relais sur une réponse du pack", error.reason)
    }

    @Test
    fun l_image_directe_sous_un_chemin_de_base_suit_le_prefixe() {
        server.enqueue(MockResponse().setResponseCode(204))
        val targets = DrawTransport.targets(url("/comfy/aih/draw/tok123?l=fr"))!!
        assertTrue(api.fetchImage(targets.imageUrl) is ApiResult.Ok<*>)
        assertEquals("/comfy/aih/draw/tok123/image", server.takeRequest().path)
    }

    // ── session ────────────────────────────────────────────────────────────

    @Test
    fun en_direct_la_session_donne_la_cible_et_les_reglages() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"width":1024,"height":768,"mode":"crop","state":"pending",
                    "settings":{"model_type":"Megapixels","use_hd":true,"megapixels":1.0,
                                "multiple_of":64,"aspect_ratio":"4:3","orientation":false}}"""
            )
        )
        val targets = DrawTransport.targets(url("/aih/draw/tok123?l=fr"))!!
        val info = okValue(api.session(targets))
        assertEquals(1024, info.width)
        assertEquals(768, info.height)
        assertEquals(DrawResizeMode.CROP, info.resizeMode)
        assertEquals("true", info.settings["use_hd"])
        assertEquals("/aih/draw-session/tok123", server.takeRequest().path)
    }

    @Test
    fun derriere_le_relais_la_session_vient_de_api_comfy_draw_session_avec_le_bearer() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"width":1024,"height":768,"mode":"crop","state":"connected",
                    "settings":{"model_type":"Megapixels","megapixels":1.0,"multiple_of":64}}"""
            )
        )
        val targets = DrawTransport.targets(url("/api/comfy/draw/tok123?l=fr"))!!
        val info = okValue(relayApi("aih_cle_app").session(targets))

        assertEquals("la VRAIE cible de la node, pas celle par défaut", 1024, info.width)
        assertEquals(768, info.height)
        assertEquals(DrawResizeMode.CROP, info.resizeMode)
        assertEquals("Megapixels", info.settings["model_type"])

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/comfy/draw-session/tok123", request.path)
        assertEquals(
            "la route de session du relais exige le Bearer de l'app",
            "Bearer aih_cle_app",
            request.getHeader("Authorization"),
        )
        assertEquals("un seul appel : pas de repli sur node-image/size", 1, server.requestCount)
    }

    @Test
    fun si_la_session_du_relais_echoue_on_retombe_sur_la_taille_sans_mode() {
        // Repli : la route de session manque (serveur plus ancien) → la taille
        // vient de /node-image/size, mais le MODE reste INCONNU (null) : l'app
        // n'enverra aucun resize_mode et le pack gardera celui de sa node.
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"inconnu"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"width":512,"height":768}"""))
        val targets = DrawTransport.targets(url("/api/comfy/draw/tok123?l=fr"))!!
        val info = okValue(api.session(targets))
        assertEquals(512, info.width)
        assertEquals(768, info.height)
        assertNull("mode non annoncé ⇒ inconnu (aucun resize_mode envoyé)", info.resizeMode)
        assertTrue("aucun réglage connu derrière le relais", info.settings.isEmpty())
        assertEquals("/api/comfy/draw-session/tok123", server.takeRequest().path)
        assertEquals("/api/comfy/draw/tok123/node-image/size", server.takeRequest().path)
    }

    @Test
    fun en_direct_une_session_illisible_est_un_echec_sans_repli() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("pas du json"))
        val targets = DrawTransport.targets(url("/aih/draw/tok123"))!!
        assertTrue(api.session(targets) is ApiResult.Failure)
        assertEquals("aucun repli en direct", 1, server.requestCount)
    }

    // ── cible : `GET …/node-image/size` avec les six réglages ──────────────

    @Test
    fun en_direct_la_cible_est_demandee_avec_les_six_reglages() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"width":896,"height":1152}"""))
        val targets = DrawTransport.targets(url("/aih/draw/tok123?l=fr"))!!
        val size = okValue(
            api.size(
                targets,
                DrawResolutionSettings(
                    modelType = "Megapixels",
                    megapixels = 4f,
                    multipleOf = 32,
                    aspectRatio = "9:16",
                    orientation = DrawOrientation.LANDSCAPE,
                ),
            )
        )
        assertEquals(896 to 1152, size)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals(
            "/aih/node-image/size?model_type=Megapixels&use_hd=false&megapixels=4" +
                "&multiple_of=32&aspect_ratio=9%3A16&orientation=true",
            request.path,
        )
        assertEquals("aucun Bearer vers le pack", null, request.getHeader("Authorization"))
    }

    @Test
    fun derriere_le_relais_la_cible_suit_la_sous_route_du_jeton_sans_bearer() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"width":1152,"height":896}"""))
        val targets = DrawTransport.targets(url("/api/comfy/draw/tok123?l=fr"))!!
        val size = okValue(api.size(targets, DrawResolutionSettings(aspectRatio = "1:1")))
        assertEquals(1152, size.first)
        assertEquals(896, size.second)
        val request = server.takeRequest()
        assertEquals(
            "/api/comfy/draw/tok123/node-image/size?model_type=SDXL&use_hd=false&megapixels=2.5" +
                "&multiple_of=16&aspect_ratio=1%3A1&orientation=false",
            request.path,
        )
        assertEquals(
            "route publique par jeton : pas de Bearer",
            null,
            request.getHeader("Authorization"),
        )
    }

    @Test
    fun une_cible_illisible_ou_en_echec_est_signalee() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("pas du json"))
        val targets = DrawTransport.targets(url("/aih/draw/tok123"))!!
        assertTrue(api.size(targets, DrawResolutionSettings()) is ApiResult.Failure)

        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"megapixels invalide"}"""))
        val refused = api.size(targets, DrawResolutionSettings())
        assertTrue(refused is ApiResult.HttpError)
        assertEquals(400, (refused as ApiResult.HttpError).code)
    }

    // ── envoi multipart ────────────────────────────────────────────────────

    @Test
    fun l_envoi_poste_un_multipart_avec_le_png_le_mode_et_les_reglages() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"name":"img_ab12.png","rev":3,"width":512,"height":512,"mode":"crop"}"""
            )
        )
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 9)
        val fields = DrawTransport.multipartFields(
            DrawResizeMode.CROP,
            mapOf("model_type" to "Megapixels", "megapixels" to "1"),
        )
        val upload = okValue(api.upload(url("/api/comfy/draw/tok123"), png, fields))
        assertEquals("img_ab12.png", upload.name)
        assertEquals(512, upload.width)
        assertEquals("crop", upload.mode)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/comfy/draw/tok123", request.path)
        assertTrue(
            request.getHeader("Content-Type")!!.startsWith("multipart/form-data"),
        )
        val body = request.body.clone().readUtf8()
        assertTrue("champ fichier 'data'", body.contains("name=\"data\""))
        assertTrue("nom de fichier", body.contains("filename=\"drawing.png\""))
        assertTrue("type PNG", body.contains("image/png"))
        assertTrue("le mode choisi part avec l'image", body.contains("name=\"resize_mode\"") && body.contains("crop"))
        assertTrue("les réglages connus partent aussi", body.contains("name=\"model_type\"") && body.contains("Megapixels"))
        assertTrue("contenu binaire du PNG présent", body.contains("PNG"))
    }

    @Test
    fun un_envoi_refuse_remonte_le_code_et_le_motif() {
        server.enqueue(
            MockResponse().setResponseCode(410)
                .setHeader("X-AIH-Reason", "token_invalid")
                .setBody("""{"error":"ce lien de dessin a déjà été utilisé","state":"done"}""")
        )
        val result = api.upload(url("/aih/draw/tok123"), byteArrayOf(1, 2, 3), emptyList())
        assertTrue(result is ApiResult.HttpError)
        val error = result as ApiResult.HttpError
        assertEquals(410, error.code)
        assertEquals("token_invalid", error.reason)
        assertFalse(error.message.isBlank())
    }

    @Test
    fun un_serveur_injoignable_est_un_echec_reseau() {
        server.shutdown()
        val result = api.fetchImage(url("/aih/draw/tok123/image"))
        assertTrue(result is ApiResult.Failure)
        assertNotNull(result)
    }
}
