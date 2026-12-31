package com.aih.companion.feature.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** URL d'envoi / de cible / d'image (direct vs relais), parsing et champs multipart. */
class DrawTransportTest {

    private val relay = "http://192.168.1.100:5000/api/comfy/draw/tok123?l=fr"
    private val direct = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"

    // ── cibles réseau ──────────────────────────────────────────────────────

    @Test
    fun un_lien_du_relais_vise_les_routes_du_relais() {
        val targets = DrawTransport.targets(relay)!!
        assertTrue(targets.relayed)
        assertEquals("tok123", targets.token)
        assertEquals(
            "http://192.168.1.100:5000/api/comfy/draw/tok123",
            targets.uploadUrl,
        )
        assertEquals(
            "http://192.168.1.100:5000/api/comfy/draw/tok123/node-image/size",
            targets.sizeUrl,
        )
        assertEquals(
            "http://192.168.1.100:5000/api/comfy/draw/tok123/image",
            targets.imageUrl,
        )
        assertEquals(
            "la session passe par la route du RELAIS (Bearer de l'app)",
            "http://192.168.1.100:5000/api/comfy/draw-session/tok123",
            targets.sessionUrl,
        )
    }

    @Test
    fun un_lien_direct_vise_les_routes_du_pack() {
        val targets = DrawTransport.targets(direct)!!
        assertEquals(false, targets.relayed)
        assertEquals("http://192.168.1.20:8188/aih/draw/tok123", targets.uploadUrl)
        assertEquals("http://192.168.1.20:8188/aih/node-image/size", targets.sizeUrl)
        assertEquals("http://192.168.1.20:8188/aih/draw/tok123/image", targets.imageUrl)
        assertEquals(
            "http://192.168.1.20:8188/aih/draw-session/tok123",
            targets.sessionUrl,
        )
    }

    @Test
    fun le_jeton_reste_dans_le_chemin_jamais_dans_la_query() {
        val relais = DrawTransport.targets(relay)!!
        val pack = DrawTransport.targets(direct)!!
        for (candidate in listOf(relais.uploadUrl, relais.sizeUrl, relais.imageUrl, pack.uploadUrl, pack.imageUrl, pack.sizeUrl)) {
            assertTrue(candidate, !candidate.contains("?"))
        }
        // Le jeton est dans le chemin de l'ENVOI et de l'IMAGE (les deux modes) ;
        // la cible directe (`/aih/node-image/size`) est une route neutre sans jeton.
        for (candidate in listOf(relais.uploadUrl, relais.imageUrl, relais.sizeUrl, pack.uploadUrl, pack.imageUrl, pack.sessionUrl, relais.sessionUrl)) {
            assertTrue(candidate, candidate.endsWith("/tok123") || candidate.contains("/tok123/"))
        }
        assertEquals(relais.sizeUrl, "http://192.168.1.100:5000/api/comfy/draw/tok123/node-image/size")
    }

    @Test
    fun un_lien_direct_avec_chemin_de_base_garde_le_prefixe_sur_toutes_les_routes() {
        // Adresse des Réglages : http://192.168.1.20:8188/comfy (pack derrière un
        // sous-chemin). La sonde a vu le pack à cette adresse : l'ouverture, la
        // session et l'envoi doivent viser le MÊME préfixe (sinon 404 et zéro
        // requête, alors que le direct était censé marcher).
        val targets = DrawTransport.targets("http://192.168.1.20:8188/comfy/aih/draw/tok123?l=fr")!!
        assertEquals(false, targets.relayed)
        assertEquals("http://192.168.1.20:8188/comfy/aih/draw/tok123", targets.uploadUrl)
        assertEquals("http://192.168.1.20:8188/comfy/aih/draw/tok123/image", targets.imageUrl)
        assertEquals("http://192.168.1.20:8188/comfy/aih/draw-session/tok123", targets.sessionUrl)
        assertEquals("http://192.168.1.20:8188/comfy/aih/node-image/size", targets.sizeUrl)
    }

    @Test
    fun un_lien_du_relais_avec_chemin_de_base_garde_aussi_le_prefixe() {
        val targets = DrawTransport.targets("https://hote.tld/aih-relay/api/comfy/draw/tok123?l=fr")!!
        assertTrue(targets.relayed)
        assertEquals("https://hote.tld/aih-relay/api/comfy/draw/tok123", targets.uploadUrl)
        assertEquals("https://hote.tld/aih-relay/api/comfy/draw/tok123/image", targets.imageUrl)
        assertEquals(
            "https://hote.tld/aih-relay/api/comfy/draw/tok123/node-image/size",
            targets.sizeUrl,
        )
        assertEquals(
            "la route de session du relais suit aussi le préfixe",
            "https://hote.tld/aih-relay/api/comfy/draw-session/tok123",
            targets.sessionUrl,
        )
    }

    @Test
    fun un_lien_etranger_au_dessin_ne_donne_aucune_cible() {
        assertNull(DrawTransport.targets(null))
        assertNull(DrawTransport.targets(""))
        assertNull(DrawTransport.targets("http://host/api/media/3"))
        assertNull(DrawTransport.targets("javascript:alert(1)"))
        assertNull(DrawTransport.targets("http://host/api/comfy/draw/a b"))
    }

    // ── parsing ────────────────────────────────────────────────────────────

    @Test
    fun la_session_du_pack_donne_la_cible_le_mode_et_les_reglages() {
        val raw = """
            {"token":"tok123","name":"img_ab12.png","width":1024,"height":768,
             "mode":"crop","state":"pending",
             "settings":{"model_type":"Megapixels","use_hd":true,"megapixels":1.0,
                         "multiple_of":64,"aspect_ratio":"4:3","orientation":false}}
        """.trimIndent()
        val info = DrawTransport.parseSession(raw)!!
        assertEquals(1024, info.width)
        assertEquals(768, info.height)
        assertEquals(DrawResizeMode.CROP, info.resizeMode)
        assertEquals("pending", info.state)
        assertEquals("Megapixels", info.settings["model_type"])
        assertEquals("true", info.settings["use_hd"])
        assertEquals("1", info.settings["megapixels"])
        assertEquals("64", info.settings["multiple_of"])
        assertEquals("4:3", info.settings["aspect_ratio"])
        assertEquals("false", info.settings["orientation"])
    }

    @Test
    fun une_session_ou_une_taille_illisible_est_refusee() {
        assertNull(DrawTransport.parseSession(null))
        assertNull(DrawTransport.parseSession("pas du json"))
        assertNull(DrawTransport.parseSession("""{"width":0,"height":10}"""))
        assertNull(DrawTransport.parseSize(""))
        assertNull(DrawTransport.parseSize("""{"width":"x"}"""))
        assertEquals(640 to 480, DrawTransport.parseSize("""{"width":640,"height":480}"""))
    }

    @Test
    fun un_mode_inconnu_n_est_pas_invente() {
        val info = DrawTransport.parseSession("""{"width":10,"height":10,"mode":"bogus"}""")!!
        assertNull("mode illisible ⇒ inconnu (aucun resize_mode envoyé)", info.resizeMode)
        // `fromWire` reste le repli d'AFFICHAGE (letterbox) ; `fromWireOrNull` dit la vérité.
        assertEquals(DrawResizeMode.LETTERBOX, DrawResizeMode.fromWire(null))
        assertEquals(DrawResizeMode.LETTERBOX, DrawResizeMode.fromWire("bogus"))
        assertEquals(DrawResizeMode.SCALE, DrawResizeMode.fromWire("SCALE"))
    }

    @Test
    fun un_mode_absent_de_la_reponse_reste_INCONNU() {
        // Le pack n'a pas dit son mode : l'app ne doit pas en inventer un
        // (elle écraserait le widget de la node en envoyant « letterbox »).
        val info = DrawTransport.parseSession("""{"width":10,"height":10}""")!!
        assertNull("mode non annoncé ⇒ inconnu", info.resizeMode)
        assertNull(DrawResizeMode.fromWireOrNull(null))
        assertNull(DrawResizeMode.fromWireOrNull("bogus"))
        assertEquals(DrawResizeMode.CROP, DrawResizeMode.fromWireOrNull("CROP"))
    }

    // ── cible : query des six réglages de la node ──────────────────────────

    @Test
    fun la_query_de_resolution_porte_les_six_reglages_dans_l_ordre_du_pack() {
        val resolution = DrawResolutionSettings(
            modelType = "Megapixels",
            useHd = false,
            megapixels = 2.5f,
            multipleOf = 16,
            aspectRatio = "3:4",
            orientation = DrawOrientation.PORTRAIT,
        )
        assertEquals(
            "model_type=Megapixels&use_hd=false&megapixels=2.5&multiple_of=16" +
                "&aspect_ratio=3%3A4&orientation=false",
            DrawTransport.sizeQuery(resolution),
        )
        // Même jeu de clés que la liste blanche du pack (node_image.SIZE_PARAMS).
        assertEquals(
            DRAW_RESOLUTION_FIELDS,
            DrawTransport.sizeQuery(resolution).split("&").map { it.substringBefore('=') },
        )
    }

    @Test
    fun la_query_encode_les_valeurs_a_espaces_et_a_deux_points() {
        val query = DrawTransport.sizeQuery(
            DrawResolutionSettings(
                modelType = "Krea2 Turbo",
                useHd = true,
                megapixels = 0.25f,
                multipleOf = 64,
                aspectRatio = "9:16",
                orientation = DrawOrientation.LANDSCAPE,
            )
        )
        assertTrue(query.contains("model_type=Krea2+Turbo"))
        assertTrue(query.contains("use_hd=true"))
        assertTrue(query.contains("megapixels=0.25"))
        assertTrue(query.contains("aspect_ratio=9%3A16"))
        assertTrue(query.contains("orientation=true"))
    }

    @Test
    fun l_url_de_cible_ajoute_la_query_aux_deux_routes_sans_toucher_au_jeton() {
        val resolution = DrawResolutionSettings()
        val relais = DrawTransport.targets(relay)!!
        val pack = DrawTransport.targets(direct)!!

        val relaisUrl = DrawTransport.sizeUrl(relais.sizeUrl, resolution)
        assertTrue(
            relaisUrl,
            relaisUrl.startsWith("http://192.168.1.100:5000/api/comfy/draw/tok123/node-image/size?"),
        )
        assertEquals(
            "le jeton reste dans le CHEMIN",
            1,
            relaisUrl.split("/tok123/").size - 1,
        )

        val packUrl = DrawTransport.sizeUrl(pack.sizeUrl, resolution)
        assertTrue(
            packUrl,
            packUrl.startsWith("http://192.168.1.20:8188/aih/node-image/size?"),
        )
        assertTrue(packUrl.endsWith("&aspect_ratio=3%3A4&orientation=false"))
    }

    // ── multipart ──────────────────────────────────────────────────────────

    @Test
    fun les_champs_multipart_portent_le_mode_et_les_reglages_connus() {
        val fields = DrawTransport.multipartFields(
            DrawResizeMode.CROP,
            mapOf(
                "model_type" to "Resolutions",
                "use_hd" to "false",
                "megapixels" to "2.0",
                "multiple_of" to "8",
                "aspect_ratio" to "16:9",
                "orientation" to "true",
                "inconnu" to "ignoré",
            ),
        )
        assertEquals(
            listOf(
                "model_type" to "Resolutions",
                "use_hd" to "false",
                "megapixels" to "2.0",
                "multiple_of" to "8",
                "aspect_ratio" to "16:9",
                "orientation" to "true",
                "resize_mode" to "crop",
            ),
            fields,
        )
    }

    @Test
    fun sans_reglages_connus_seul_le_resize_mode_part() {
        val fields = DrawTransport.multipartFields(DrawResizeMode.LETTERBOX, emptyMap())
        assertEquals(listOf("resize_mode" to "letterbox"), fields)

        val blanks = DrawTransport.multipartFields(
            DrawResizeMode.SCALE,
            mapOf("model_type" to "  ", "megapixels" to ""),
        )
        assertEquals(listOf("resize_mode" to "scale"), blanks)
    }

    @Test
    fun un_mode_INCONNU_n_envoie_aucun_resize_mode() {
        // Relais sans session lisible : la taille est connue, le mode NON. Le
        // champ est omis (le pack garde celui de sa node) ; les réglages connus
        // partent quand même.
        assertEquals(emptyList<Pair<String, String>>(), DrawTransport.multipartFields(null, emptyMap()))
        assertEquals(
            listOf("model_type" to "Megapixels", "megapixels" to "1"),
            DrawTransport.multipartFields(null, mapOf("model_type" to "Megapixels", "megapixels" to "1")),
        )
    }
}
