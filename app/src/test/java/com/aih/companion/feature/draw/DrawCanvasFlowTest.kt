package com.aih.companion.feature.draw

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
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
        /** Corps de `GET …/draw-session/<jeton>` ; `null` = route absente (404). */
        private val sessionBody: String? = null,
        /** Corps de `…/node-image/size` selon la query (sinon [sizeBody]). */
        private val sizeBodyFor: ((String) -> String)? = null,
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

                path.contains("node-image/size") -> MockResponse().setResponseCode(200)
                    .setBody(sizeBodyFor?.invoke(path) ?: sizeBody)

                path.contains("draw-session/") -> if (sessionBody != null) {
                    MockResponse().setResponseCode(200).setBody(sessionBody)
                } else {
                    MockResponse().setResponseCode(404)
                        .setBody("""{"error":"session de dessin introuvable"}""")
                }

                else -> MockResponse().setResponseCode(404).setBody("""{"error":"inconnu"}""")
            }
        }

        fun paths(): List<String> = seen.map { it.path.orEmpty() }
    }

    private var serverStarted = false

    private fun viewModel(
        dispatcher: Dispatcher,
        prefs: AppPrefs = AppPrefs(InMemoryKeyValueStore()),
    ): DrawCanvasViewModel {
        server.dispatcher = dispatcher
        // Un seul serveur par test : le second view model (relance de l'app)
        // réutilise celui déjà démarré.
        if (!serverStarted) {
            server.start()
            serverStarted = true
        }
        val api = DrawCanvasApi(
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
        )
        // `decode = { null }` : BitmapFactory n'existe pas en test JVM.
        return DrawCanvasViewModel(api = api, prefs = prefs, io = main, decode = { null })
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
            "l'image d'abord (elle CONNECTE la session), puis la session relayée " +
                "(refusée ici : repli sur la cible par défaut)",
            listOf(
                "/api/comfy/draw/tok123/image",
                "/api/comfy/draw-session/tok123",
                "/api/comfy/draw/tok123/node-image/size",
            ),
            pack.paths(),
        )
    }

    @Test
    fun en_relais_la_session_de_la_node_donne_les_reglages_et_la_cible_du_pack() {
        // Route `/api/comfy/draw-session/<jeton>` du relais : elle dit les
        // RÉGLAGES de la node ; la CIBLE est ensuite redemandée à
        // `…/node-image/size` AVEC ces réglages (source unique du calcul).
        val pack = FakePack(
            sessionBody = """{"width":640,"height":480,"mode":"crop","state":"connected",
                "settings":{"model_type":"Megapixels","megapixels":1.0,"multiple_of":64}}""",
            sizeBody = """{"width":1248,"height":1248}""",
        )
        val vm = viewModel(pack)

        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals("la cible rendue par le pack pour CES réglages", 1248, state.targetWidth)
        assertEquals(1248, state.height)
        assertEquals(DrawResizeMode.CROP, state.resizeMode)
        assertEquals("Megapixels", state.resolution.modelType)
        assertEquals(1f, state.resolution.megapixels, 0.0001f)
        assertEquals(64, state.resolution.multipleOf)
        assertEquals(
            "la cible est demandée AVEC les réglages de la session",
            listOf(
                "/api/comfy/draw/tok123/image",
                "/api/comfy/draw-session/tok123",
                "/api/comfy/draw/tok123/node-image/size?model_type=Megapixels&use_hd=false" +
                    "&megapixels=1&multiple_of=64&aspect_ratio=3%3A4&orientation=false",
            ),
            pack.paths(),
        )
    }

    @Test
    fun changer_un_reglage_redemande_la_cible_au_pack_avec_les_nouveaux_reglages() {
        val pack = FakePack(
            sessionBody = """{"width":896,"height":1152,"mode":"letterbox","state":"pending",
                "settings":{"model_type":"SDXL","use_hd":false,"megapixels":2.5,
                            "multiple_of":16,"aspect_ratio":"3:4","orientation":false}}""",
            sizeBody = """{"width":896,"height":1152}""",
            sizeBodyFor = { path ->
                // Le pack rend une cible ORIENTÉE : paysage → 1152 × 896.
                if (path.contains("orientation=true")) {
                    """{"width":1152,"height":896}"""
                } else {
                    """{"width":896,"height":1152}"""
                }
            },
        )
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()
        assertEquals(896, vm.state.value.targetWidth)

        vm.togglePanel(DrawPanel.SIZE)
        vm.setModel("Megapixels")
        scheduler.advanceUntilIdle()
        assertEquals("Megapixels", vm.state.value.resolution.modelType)
        assertEquals(
            "le panneau reste ouvert pendant les réglages",
            DrawPanel.SIZE,
            vm.state.value.panel,
        )
        assertTrue(
            "dernière requête : la cible AVEC le nouveau modèle",
            pack.paths().last().startsWith(
                "/api/comfy/draw/tok123/node-image/size?model_type=Megapixels"
            ),
        )

        vm.setMegapixels(8f)
        vm.setMultipleOf(64)
        scheduler.advanceUntilIdle()
        assertEquals(8f, vm.state.value.resolution.megapixels, 0.0001f)
        assertEquals(64, vm.state.value.resolution.multipleOf)
        assertTrue(
            "budget ET multiple partent dans la query",
            pack.paths().last().contains("&megapixels=8&multiple_of=64&"),
        )

        vm.setAspectRatio("1:1")
        vm.setOrientation(DrawOrientation.LANDSCAPE)
        scheduler.advanceUntilIdle()
        assertTrue(
            "ratio et orientation partent aussi",
            pack.paths().last().contains("&aspect_ratio=1%3A1&orientation=true"),
        )
        assertEquals(
            "l'orientation bascule la cible (comme sur la node)",
            1152,
            vm.state.value.targetWidth,
        )
        assertEquals("et le canvas pivote", 896, vm.state.value.height)
        assertEquals("le canvas suit la cible", 1152, vm.state.value.width)
    }

    @Test
    fun les_reglages_choisis_partent_avec_le_png_a_l_envoi() {
        // Condition 4 : la node se resynchronise au « done » du dessin — les
        // SIX réglages + le mode de conversion partent dans le multipart.
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        vm.setModel("FLUX")
        vm.setHd(true)
        vm.setAspectRatio("9:16")
        vm.setOrientation(DrawOrientation.LANDSCAPE)
        vm.setResizeMode(DrawResizeMode.CROP)
        scheduler.advanceUntilIdle()

        vm.strokeStart(DrawPoint(0.2f, 0.2f))
        vm.strokeEnd()
        vm.send { byteArrayOf(1, 2, 3) }
        scheduler.advanceUntilIdle()

        val body = pack.seen.last { it.method == "POST" }.body.clone().readUtf8()
        for ((name, value) in listOf(
            "model_type" to "FLUX",
            "use_hd" to "true",
            "megapixels" to "2.5",
            "multiple_of" to "16",
            "aspect_ratio" to "9:16",
            "orientation" to "true",
            "resize_mode" to "crop",
        )) {
            assertTrue("champ $name=$value attendu dans le multipart", body.contains("name=\"$name\"") && body.contains(value))
        }
        assertEquals(DRAW_SENT_NOTICE, vm.state.value.notice)
    }

    @Test
    fun en_relais_sans_session_l_envoi_ne_renvoie_aucun_resize_mode() {
        // Repli (route de session absente) : le MODE est inconnu. L'app ne doit
        // pas envoyer de `resize_mode` — le pack garderait sinon son widget
        // écrasé par un « letterbox » inventé.
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()
        assertNull("mode inconnu", vm.state.value.resizeMode)
        assertTrue(vm.state.value.hasSize)

        vm.strokeStart(DrawPoint(0.2f, 0.2f))
        vm.strokeMove(DrawPoint(0.5f, 0.5f))
        vm.strokeEnd()
        vm.send { byteArrayOf(1, 2, 3, 4) }
        scheduler.advanceUntilIdle()

        assertEquals("envoi accepté", DRAW_SENT_NOTICE, vm.state.value.notice)
        val post = pack.seen.last { it.method == "POST" }
        val body = post.body.clone().readUtf8()
        assertTrue("le PNG part", body.contains("name=\"data\""))
        assertFalse("AUCUN resize_mode quand il est inconnu", body.contains("resize_mode"))
    }

    @Test
    fun un_resize_mode_choisi_par_l_utilisateur_est_bien_envoye() {
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        vm.setResizeMode(DrawResizeMode.SCALE)
        vm.strokeStart(DrawPoint(0.2f, 0.2f))
        vm.strokeEnd()
        vm.send { byteArrayOf(1, 2, 3) }
        scheduler.advanceUntilIdle()

        val body = pack.seen.last { it.method == "POST" }.body.clone().readUtf8()
        assertTrue("le choix explicite part", body.contains("name=\"resize_mode\"") && body.contains("scale"))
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
    fun une_session_en_direct_lit_les_reglages_et_redemande_la_cible() {
        val session = """{"width":1024,"height":1024,"mode":"letterbox","state":"pending",
            "settings":{"model_type":"Megapixels","use_hd":true,"megapixels":1.0,
                        "multiple_of":64,"aspect_ratio":"1:1","orientation":false}}"""
        // Mode DIRECT : les réglages de la session + la cible de /node-image/size.
        val pack = object : Dispatcher() {
            val paths = Collections.synchronizedList(mutableListOf<String>())
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                paths.add(path)
                return when {
                    path.contains("draw-session/") ->
                        MockResponse().setResponseCode(200).setBody(session)
                    path.startsWith("/aih/node-image/size?") ->
                        MockResponse().setResponseCode(200).setBody("""{"width":1024,"height":1024}""")
                    path.endsWith("/image") -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val vm = viewModel(pack)
        vm.open(server.url("/aih/draw/tok7?l=fr").toString())
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals(1024, state.width)
        assertEquals(DrawResizeMode.LETTERBOX, state.resizeMode)
        assertEquals("Megapixels", state.resolution.modelType)
        assertTrue("use_hd relu de la session", state.resolution.useHd)
        assertEquals(64, state.resolution.multipleOf)
        assertEquals("1:1", state.resolution.aspectRatio)
        assertEquals(1024, state.targetWidth)
        assertTrue(
            "la cible directe passe par la route NEUTRE du pack, avec les réglages",
            pack.paths.any { it == "/aih/node-image/size?model_type=Megapixels&use_hd=true&megapixels=1&multiple_of=64&aspect_ratio=1%3A1&orientation=false" },
        )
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
    fun effacer_tout_puis_envoyer_envoie_un_canvas_vide_sans_image_de_depart() {
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        vm.strokeStart(DrawPoint(0.2f, 0.2f))
        vm.strokeMove(DrawPoint(0.6f, 0.6f))
        vm.strokeEnd()
        vm.importImage(byteArrayOf(1, 2, 3))
        scheduler.advanceUntilIdle()

        vm.clear()
        scheduler.advanceUntilIdle()

        val cleared = vm.state.value
        assertTrue("aucun trait", cleared.strokes.isEmpty())
        assertNull("aucune image de départ", cleared.background)
        assertTrue("aucune image importée", cleared.images.isEmpty())
        assertTrue("aucun bitmap résiduel", vm.images.value.isEmpty())
        assertFalse("annuler ne ramène rien", cleared.canUndo)
        assertFalse(cleared.canRedo)
        assertFalse(cleared.transparent)
        assertEquals("le fond papier courant est conservé", DrawCanvas.DEFAULT_PAPER_COLOR, cleared.paper)
        assertTrue("le canvas vidé reste envoyable", cleared.canDraw && cleared.hasContent)

        // L'image de la session n'est PAS re-téléchargée par l'effacement.
        assertEquals(1, pack.paths().count { it.endsWith("/image") })

        // Envoi : le PNG exporté vient d'un état SANS image de départ ni trait.
        var exportedFrom: DrawCanvasState? = null
        var exportedPng: ByteArray? = null
        vm.send {
            exportedFrom = vm.state.value
            byteArrayOf(9, 9, 9).also { exportedPng = it }
        }
        scheduler.advanceUntilIdle()

        val source = exportedFrom
        assertTrue("l'export a bien été demandé", source != null)
        assertNull("le PNG exporté ne porte pas l'image de départ", source!!.background)
        assertTrue("le PNG exporté ne porte aucune image importée", source!!.images.isEmpty())
        assertTrue("le PNG exporté ne porte aucun trait", source!!.strokes.isEmpty())
        assertEquals("le fond exporté est le papier courant", DrawCanvas.DEFAULT_PAPER_COLOR, source!!.paper)
        assertFalse("fond opaque (pas transparent) : le PNG porte le papier", source!!.transparent)
        assertEquals("PNG envoyé", listOf<Byte>(9, 9, 9), exportedPng?.toList())

        val post = pack.seen.last { it.method == "POST" }
        val body = post.body.clone().readUtf8()
        assertTrue("le PNG vide part quand même", body.contains("name=\"data\""))
        assertEquals(DRAW_SENT_NOTICE, vm.state.value.notice)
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
                val vm = DrawCanvasViewModel(
                    api = api,
                    prefs = AppPrefs(InMemoryKeyValueStore()),
                    io = main,
                    decode = { null },
                )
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

    // ── fond du canvas : préférence enregistrée, relue et appliquée ─────────

    @Test
    fun le_fond_choisi_est_enregistre_puis_applique_a_l_ouverture_suivante() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val pack = FakePack()
        val vm = viewModel(pack, prefs)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        // Défaut historique : brun pastel clair, fond plein.
        assertEquals(DrawCanvas.DEFAULT_PAPER_COLOR, vm.state.value.paper)
        assertFalse(vm.state.value.transparent)

        // Fenêtre « couleur » : on choisit un fond, puis « fond transparent ».
        vm.selectPaper(0xFF1E88E5.toInt())
        vm.setTransparent(true)
        assertEquals(0xFF1E88E5.toInt(), vm.state.value.paper)
        assertTrue(vm.state.value.transparent)
        assertEquals("écrit dans les préférences", 0xFF1E88E5.toInt(), prefs.getDrawPaperColor())
        assertTrue("écrit dans les préférences", prefs.getDrawPaperTransparent())

        // Nouveau view model (= relance de l'app) : la préférence est RELUE et
        // appliquée au démarrage du canvas, avant même l'ouverture de session.
        val reopened = viewModel(pack, AppPrefs(store))
        assertEquals(0xFF1E88E5.toInt(), reopened.state.value.paper)
        assertTrue(reopened.state.value.transparent)

        // … et elle survit à une nouvelle session de dessin (SessionStarted).
        reopened.open(relayUrl())
        scheduler.advanceUntilIdle()
        assertTrue(reopened.state.value.hasSize)
        assertEquals(0xFF1E88E5.toInt(), reopened.state.value.paper)
        assertTrue(reopened.state.value.transparent)
    }

    @Test
    fun un_fond_enregistre_invalide_retombe_sur_le_brun_pastel_par_defaut() {
        val store = InMemoryKeyValueStore(mapOf(AppPrefs.KEY_DRAW_PAPER to "pas-une-couleur"))
        val pack = FakePack()
        val vm = viewModel(pack, AppPrefs(store))
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()

        assertTrue(vm.state.value.hasSize)
        assertEquals(DrawCanvas.DEFAULT_PAPER_COLOR, vm.state.value.paper)
        assertFalse("toujours un fond plein par défaut", vm.state.value.transparent)
    }

    // ── zoom de la barre de titre / double-tap ──────────────────────────────

    @Test
    fun le_zoom_du_titre_bascule_entre_image_entiere_et_zoom_100() {
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()
        vm.setViewport(1000, 2000)

        assertEquals(1f, vm.state.value.zoom, 0.0001f)
        // Canvas 800×600 dans un viewport 1000×2000 : le fit est à 1,25 (l'image
        // est DÉJÀ plus grande que 1:1) → le 100 % littéral serait sous ZOOM_MIN,
        // la bascule grossit donc ×2.
        vm.toggleZoomCenter()
        assertEquals(2f, vm.state.value.zoom, 0.0001f)

        vm.toggleZoomCenter()
        assertEquals("retour à l'image entière", 1f, vm.state.value.zoom, 0.0001f)
        assertEquals(0f, vm.state.value.panX, 0.0001f)
        assertEquals(0f, vm.state.value.panY, 0.0001f)

    }

    @Test
    fun le_zoom_est_sans_effet_avant_la_premiere_mesure_du_canvas() {
        // Aucun viewport connu (l'écran n'a pas encore mesuré le canvas) : la
        // bascule ne peut pas ancrer le zoom, elle ne fait donc rien.
        val pack = FakePack()
        val vm = viewModel(pack)
        vm.open(relayUrl())
        scheduler.advanceUntilIdle()
        vm.toggleZoomAt(10f, 10f)
        assertEquals(1f, vm.state.value.zoom, 0.0001f)
        vm.toggleZoomCenter()
        assertEquals(1f, vm.state.value.zoom, 0.0001f)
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
