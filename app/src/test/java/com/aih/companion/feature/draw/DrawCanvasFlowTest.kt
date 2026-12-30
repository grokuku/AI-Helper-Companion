package com.aih.companion.feature.draw

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import com.aih.companion.core.prefs.TransportMode
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Parcours du canvas de dessin natif branché sur un faux serveur : ouverture de
 * session → image de départ facultative → dessin → envoi → REDESSINER → renvoi.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DrawCanvasFlowTest {

    private val scheduler = TestCoroutineScheduler()
    private val main = StandardTestDispatcher(scheduler)

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        server = MockWebServer()
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    /** Faux serveur de dessin : image de la session (204 = vierge), cible, envoi. */
    private inner class FakePack(
        private val imageBytes: ByteArray? = null,
        private val uploadCode: Int = 200,
        private val sizeBody: String = """{"width":800,"height":600}""",
    ) : Dispatcher() {

        val seen: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())

        override fun dispatch(request: RecordedRequest): MockResponse {
            seen.add(request)
            val path = request.path.orEmpty()
            return when {
                request.method == "POST" && uploadCode == 200 -> MockResponse().setResponseCode(200)
                    .setBody(
                        """{"name":"img_ab12.png","rev":1,"uploads":1,"width":800,"height":600,
                           "mode":"crop","settings":{}}"""
                    )

                request.method == "POST" -> MockResponse().setResponseCode(uploadCode)
                    .setBody("""{"error":"cette session de dessin a expiré","state":"expired"}""")

                path.endsWith("/image") -> if (imageBytes != null) {
                    MockResponse().setResponseCode(200).setBody(Buffer().write(imageBytes))
                } else {
                    // 204 : la node n'a encore aucune image → canvas vierge.
                    MockResponse().setResponseCode(204)
                }

                path.contains("node-image/size") -> MockResponse().setResponseCode(200).setBody(sizeBody)

                path.contains("draw-session/") -> MockResponse().setResponseCode(404)
                    .setBody("""{"error":"session de dessin introuvable"}""")

                else -> MockResponse().setResponseCode(404).setBody("""{"error":"inconnu"}""")
            }
        }

        fun paths(): List<String> = seen.map { it.path.orEmpty() }
    }

    private fun viewModel(dispatcher: Dispatcher): DrawCanvasViewModel {
        server.dispatcher = dispatcher
        server.start()
        val api = DrawCanvasApi(
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
        )
        // `decode = { null }` : BitmapFactory n'existe pas en test JVM.
        return DrawCanvasViewModel(api = api, io = main, decode = { null })
    }

    private fun relayUrl(): String = server.url("/api/comfy/draw/tok123?l=fr").toString()

    @Test
    fun ouvrir_une_session_appelle_l_image_puis_lit_la_cible() {
        val pack = FakePack()
        val vm = viewModel(pack)

        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals(800, state.width)
        assertEquals(600, state.height)
        assertEquals(800, state.targetWidth)
        assertTrue(state.hasSize)
        assertTrue(state.canDraw)
        assertNull("aucune image dans la session ⇒ canvas vierge", state.background)
        assertFalse((state.outcome as DrawSessionOutcome.Ready).hasImage)
        assertEquals(
            "l'image d'abord (elle CONNECTE la session), puis la cible",
            listOf(
                "/api/comfy/draw/tok123/image",
                "/api/comfy/draw/tok123/node-image/size",
            ),
            pack.paths(),
        )
    }

    @Test
    fun l_image_de_la_session_est_demandee_pour_servir_de_fond() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 7, 7)
        val pack = FakePack(imageBytes = png)
        val vm = viewModel(pack)

        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        assertEquals(
            "l'image de la session est bien demandée (200)",
            "/api/comfy/draw/tok123/image",
            pack.paths().first(),
        )
        assertEquals("le décodeur JVM rend null : pas de bitmap, pas de plantage", 800, vm.state.value.width)
        assertNull(vm.state.value.background)
        assertTrue(vm.images.value.isEmpty())
    }

    @Test
    fun on_dessine_on_envoie_puis_on_redessine_et_on_renvoie() {
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        // 1er dessin
        vm.setResizeMode(DrawResizeMode.CROP)
        vm.strokeStart(DrawPoint(0.2f, 0.2f))
        vm.strokeMove(DrawPoint(0.6f, 0.6f))
        vm.strokeEnd()
        assertEquals(1, vm.state.value.strokes.size)

        var exported = 0
        vm.send { exported++; byteArrayOf(1, 2, 3, 4) }
        scheduler.advanceUntilIdle()
        assertEquals(1, exported)
        val afterFirst = vm.state.value
        assertFalse(afterFirst.sending)
        assertEquals(DRAW_SENT_NOTICE, afterFirst.notice)
        assertNull(afterFirst.message)
        assertTrue("on reste sur le canvas", afterFirst.canDraw)

        val firstPost = pack.seen.last { it.method == "POST" }
        assertEquals("/api/comfy/draw/tok123", firstPost.path)
        val firstBody = firstPost.body.clone().readUtf8()
        assertTrue(firstBody.contains("name=\"resize_mode\"") && firstBody.contains("crop"))

        // 2e dessin : la MÊME session sert encore (pas de nouveau QR code)
        vm.strokeStart(DrawPoint(0.1f, 0.9f))
        vm.strokeMove(DrawPoint(0.3f, 0.7f))
        vm.strokeEnd()
        assertEquals(2, vm.state.value.strokes.size)
        assertNull("le trait suivant efface le message discret", vm.state.value.notice)

        vm.send { exported++; byteArrayOf(5, 6, 7) }
        scheduler.advanceUntilIdle()
        assertEquals(2, exported)
        assertEquals(DRAW_SENT_NOTICE, vm.state.value.notice)
        assertEquals("deux envois acceptés", 2, pack.seen.count { it.method == "POST" })
    }

    @Test
    fun un_envoi_refuse_410_marque_la_session_comme_terminee() {
        val pack = FakePack(uploadCode = 410)
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()
        vm.strokeStart(DrawPoint(0.5f, 0.5f))

        vm.send { byteArrayOf(1, 2, 3) }
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.expired)
        assertFalse(state.canDraw)
        assertTrue(state.message.orEmpty().contains("410"))
        assertNull(state.notice)
    }

    @Test
    fun un_serveur_injoignable_est_annonce_comme_echec_reseau() {
        val pack = FakePack()
        val vm = viewModel(pack)
        server.shutdown() // le serveur disparaît avant l'ouverture
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue(
            "serveur injoignable ⇒ échec réseau avec sa cause",
            state.outcome is DrawSessionOutcome.NetworkError,
        )
        assertTrue(
            "le détail de l'échec n'est pas perdu (l'écran doit pouvoir le dire)",
            (state.outcome as DrawSessionOutcome.NetworkError).detail.orEmpty().isNotBlank(),
        )
        assertFalse("plus rien à charger : le voile doit tomber", state.loading)
        assertFalse(state.hasSize)
    }

    @Test
    fun une_session_en_direct_lit_la_cible_et_les_reglages_du_pack() {
        val session = """{"width":1024,"height":1024,"mode":"letterbox","state":"pending",
            "settings":{"model_type":"Megapixels","use_hd":true,"megapixels":1.0,
                        "multiple_of":64,"aspect_ratio":"1:1","orientation":false}}"""
        // Mode DIRECT : la session du pack est exposée et fait foi.
        val pack = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when {
                    request.path.orEmpty().contains("draw-session/") ->
                        MockResponse().setResponseCode(200).setBody(session)
                    request.path.orEmpty().endsWith("/image") -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
        }
        val vm = viewModel(pack)
        vm.open(server.url("/aih/draw/tok7?l=fr").toString())
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals(1024, state.width)
        assertEquals(DrawResizeMode.LETTERBOX, state.resizeMode)
        assertEquals("Megapixels", state.settings["model_type"])
        assertEquals("true", state.settings["use_hd"])
        assertEquals(1024, state.targetWidth)
    }

    @Test
    fun une_session_directe_avec_chemin_de_base_ouvre_la_session_sur_le_prefixe() {
        // Adresse des Réglages : {base}/comfy — le pack est derrière un
        // sous-chemin. La sonde a répondu 200 à cette adresse : l'ouverture doit
        // viser les mêmes chemins préfixés (avant correctif : aucun appel
        // réseau et un faux HTTP 400).
        val session = """{"width":640,"height":480,"mode":"crop","state":"pending","settings":{}}"""
        val pack = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/comfy/aih/draw/tok7/image" -> MockResponse().setResponseCode(204)
                    path == "/comfy/aih/draw-session/tok7" ->
                        MockResponse().setResponseCode(200).setBody(session)
                    else -> MockResponse().setResponseCode(404).setBody("""{"error":"inconnu"}""")
                }
            }
        }
        val vm = viewModel(pack)
        vm.open(server.url("/comfy/aih/draw/tok7?l=fr").toString())
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue("la session s'ouvre malgré le préfixe : ${state.outcome}", state.hasSize)
        assertEquals(640, state.width)
        assertEquals(DrawResizeMode.CROP, state.resizeMode)
        assertTrue(state.outcome is DrawSessionOutcome.Ready)
    }

    @Test
    fun rouvrir_la_meme_session_ne_perd_pas_le_dessin_en_cours() {
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()
        vm.strokeStart(DrawPoint(0.4f, 0.4f))
        vm.strokeEnd()
        val requestsBefore = pack.seen.size

        // Retour sur l'onglet Dessin : le même lien est réaffiché.
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        assertEquals("le dessin est conservé", 1, vm.state.value.strokes.size)
        assertEquals("aucun appel réseau inutile", requestsBefore, pack.seen.size)
    }

    @Test
    fun un_lien_hors_dessin_echoue_sans_reseau() {
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open("http://host/api/media/3")
        scheduler.advanceUntilIdle()
        val outcome = vm.state.value.outcome
        assertTrue(outcome is DrawSessionOutcome.HttpError)
        assertEquals(400, (outcome as DrawSessionOutcome.HttpError).code)
        assertTrue("aucun appel réseau pour un lien refusé", pack.seen.isEmpty())
    }

    // ── matrice « mode de transport × adresse » : qui reçoit l'image ? ────────

    /** Faux serveur qui répond aux routes du PACK et du RELAIS (même hôte). */
    private inner class BothHostsPack : Dispatcher() {
        val posts: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            return when {
                request.method == "POST" -> {
                    posts.add(path)
                    MockResponse().setResponseCode(200)
                        .setBody("""{"name":"img_ab12.png","width":800,"height":600,"mode":"crop"}""")
                }

                path.contains("draw-session/") -> MockResponse().setResponseCode(200)
                    .setBody("""{"width":800,"height":600,"mode":"crop","state":"pending","settings":{}}""")

                path.contains("node-image/size") -> MockResponse().setResponseCode(200)
                    .setBody("""{"width":800,"height":600}""")

                path.endsWith("/image") -> MockResponse().setResponseCode(204)

                else -> MockResponse().setResponseCode(404).setBody("""{"error":"inconnu"}""")
            }
        }
    }

    @Test
    fun matrice_du_mode_de_transport_l_envoi_part_sur_l_hote_qui_a_gagne() {
        // Le mode de transport décide seul de l'hôte : en AUTO/DIRECT (sonde 200),
        // l'image part au PACK — jamais au relais AI-Helper (dont le refus 403
        // host_forbidden masquait l'échec du pack). En PROXY, elle part au relais.
        val cases = listOf(
            TransportMode.AUTO to "/aih/draw/tok123",
            TransportMode.DIRECT to "/aih/draw/tok123",
            TransportMode.PROXY to "/api/comfy/draw/tok123",
        )
        for ((mode, expectedPost) in cases) {
            val pack = BothHostsPack()
            val server = MockWebServer()
            server.dispatcher = pack
            server.start()
            try {
                val base = server.url("/").toString().trimEnd('/')
                val relayLink = DrawLinkResult.Valid(
                    url = server.url("/api/comfy/draw/tok123?l=fr").toString(),
                    token = "tok123",
                    relayed = true,
                )
                val resolution = DrawResolver.resolve(
                    link = relayLink,
                    directBase = base,
                    transportMode = mode,
                    probe = { _, _ -> 200 },
                )
                val api = DrawCanvasApi(
                    OkHttpClient.Builder()
                        .connectTimeout(5, TimeUnit.SECONDS)
                        .readTimeout(5, TimeUnit.SECONDS)
                        .build()
                )
                val vm = DrawCanvasViewModel(api = api, io = main, decode = { null })
                vm.open(resolution.url)
                scheduler.advanceUntilIdle()
                assertTrue("$mode : session chargée (${vm.state.value.outcome})", vm.state.value.hasSize)

                vm.send { byteArrayOf(1, 2, 3, 4) }
                scheduler.advanceUntilIdle()

                assertEquals("$mode : un seul envoi", listOf(expectedPost), pack.posts.toList())
                assertEquals("$mode : envoi accepté", DRAW_SENT_NOTICE, vm.state.value.notice)
            } finally {
                server.shutdown()
            }
        }
    }

    @Test
    fun matrice_mode_direct_sans_adresse_n_atteint_ni_le_pack_ni_le_relais() {
        // DIRECT + adresse vide : la résolution ne produit AUCUNE cible ouvrable
        // (erreur franche). Rien ne doit partir vers le relais AI-Helper.
        val pack = BothHostsPack()
        val server = MockWebServer()
        server.dispatcher = pack
        server.start()
        try {
            val relayLink = DrawLinkResult.Valid(
                url = server.url("/api/comfy/draw/tok123?l=fr").toString(),
                token = "tok123",
                relayed = true,
            )
            val resolution = DrawResolver.resolve(
                link = relayLink,
                directBase = "",
                transportMode = TransportMode.DIRECT,
                probe = { _, _ -> 200 },
            )
            assertEquals(DrawMode.DIRECT, resolution.mode)
            assertTrue(resolution.directOnly)
            assertTrue("l'erreur est présente", !resolution.error.isNullOrBlank())
            assertTrue("aucune cible ouvrable", resolution.url.isBlank())
            assertEquals("aucune requête réseau", 0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
