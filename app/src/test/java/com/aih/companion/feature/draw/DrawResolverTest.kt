package com.aih.companion.feature.draw

import com.aih.companion.core.net.AppNet
import com.aih.companion.core.prefs.TransportMode
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Résolution du mode de connexion (direct sur le réseau local / relais) et
 * sonde du pack. Tout est JVM : aucune dépendance Android.
 */
class DrawResolverTest {

    private val relayLink = "http://192.168.1.100:5000/api/comfy/draw/tok123?l=fr"
    private val directLink = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"
    private val packBase = "http://192.168.1.20:8188"

    private fun relayValid() =
        DrawLinkResult.Valid(url = relayLink, token = "tok123", relayed = true)

    private fun directValid() =
        DrawLinkResult.Valid(url = directLink, token = "tok123", relayed = false)

    // ── validation de l'adresse saisie dans les Réglages ──────────────────

    @Test
    fun adresse_vide_ou_absente_donne_blank() {
        assertEquals(DirectBaseResult.Blank, DrawResolver.parseBase(null))
        assertEquals(DirectBaseResult.Blank, DrawResolver.parseBase(""))
        assertEquals(DirectBaseResult.Blank, DrawResolver.parseBase("   "))
    }

    @Test
    fun adresse_valide_est_normalisee() {
        assertEquals(
            DirectBaseResult.Ok("http://192.168.1.20:8188"),
            DrawResolver.parseBase("  http://192.168.1.20:8188/  "),
        )
        assertEquals(
            DirectBaseResult.Ok("https://pack.local:8443/comfy"),
            DrawResolver.parseBase("HTTPS://Pack.Local:8443/comfy///"),
        )
        assertEquals(
            DirectBaseResult.Ok("http://pack.local"),
            DrawResolver.parseBase("http://pack.local"),
        )
    }

    @Test
    fun adresse_invalide_est_refusee_avec_un_message_clair() {
        val invalids = listOf(
            "ftp://192.168.1.20:8188",      // schéma non http(s)
            "192.168.1.20:8188",            // schéma absent
            "http://",                      // hôte absent
            "http://user:pass@host:8188",   // identifiants dans l'URL
            "http://host:8188/?x=1",        // paramètres
            "http://host:8188/#frag",       // fragment
            "pas une adresse",              // illisible
        )
        for (raw in invalids) {
            val result = DrawResolver.parseBase(raw)
            assertTrue("refusé : $raw", result is DirectBaseResult.Invalid)
            assertTrue("message clair pour $raw", (result as DirectBaseResult.Invalid).message.length > 10)
        }
    }

    // ── URLs construites ──────────────────────────────────────────────────

    @Test
    fun la_sonde_vise_la_route_neutre_et_jamais_la_page() {
        val probe = DrawResolver.sessionProbeUrl(packBase, "tok123")!!
        assertEquals("http://192.168.1.20:8188/aih/draw-session/tok123", probe)
        assertTrue("route neutre", probe.contains(DrawResolver.SESSION_PROBE_PREFIX))
        // Sonder la PAGE la ferait passer en « connected » et ferait
        // disparaître le QR de la node : interdit.
        assertFalse("jamais la page", probe.endsWith("/aih/draw/tok123"))
        assertFalse("jamais la page avec langue", probe.contains("?l="))
    }

    @Test
    fun l_url_directe_vise_la_session_du_pack_avec_la_langue_historique() {
        assertEquals(
            "http://192.168.1.20:8188/aih/draw/tok123?l=fr",
            DrawResolver.directDrawUrl(packBase, "tok123"),
        )
        assertEquals(
            "http://192.168.1.20:8188/aih/draw/tok123?l=en",
            DrawResolver.directDrawUrl(packBase, "tok123", "en"),
        )
        // Langue inconnue → français (le reste de l'app est en français).
        assertEquals(
            "http://192.168.1.20:8188/aih/draw/tok123?l=fr",
            DrawResolver.directDrawUrl(packBase, "tok123", "de"),
        )
        assertNull(DrawResolver.sessionProbeUrl(packBase, " "))
    }

    // ── décision : priorité au direct quand le pack répond 200 ────────────

    @Test
    fun sonde_200_donne_le_mode_direct_sur_la_page_du_pack() {
        var probed: String? = null
        var timeout: Long = 0
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.AUTO,
            probe = { url, ms ->
                probed = url
                timeout = ms
                if (url == "http://192.168.1.20:8188/aih/draw-session/tok123") 200 else null
            },
        )
        assertEquals("http://192.168.1.20:8188/aih/draw-session/tok123", probed)
        assertEquals(DrawResolver.PROBE_TIMEOUT_MS, timeout)
        assertEquals(DrawMode.DIRECT, resolution.mode)
        assertEquals("http://192.168.1.20:8188/aih/draw/tok123?l=fr", resolution.url)
        assertEquals(resolution.url, resolution.directUrl)
        assertNull("aucune bascule ⇒ aucun message", resolution.notice)
    }

    @Test
    fun un_lien_de_qr_deja_direct_n_est_pas_sonde() {
        var calls = 0
        val resolution = DrawResolver.resolve(
            link = directValid(),
            directBase = packBase,
            transportMode = TransportMode.AUTO,
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals("aucune sonde inutile", 0, calls)
        assertEquals(DrawMode.DIRECT, resolution.mode)
        assertEquals(directLink, resolution.url)
        assertNull(resolution.notice)
    }

    // ── repli relais : préférence coupée, base vide/invalide, échec, timeout

    @Test
    fun mode_proxy_ouvre_le_relais_sans_sonde() {
        var calls = 0
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.PROXY,
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals(0, calls)
        assertEquals(DrawMode.RELAY, resolution.mode)
        assertEquals(relayLink, resolution.url)
        assertNull(resolution.directUrl)
        assertNull(resolution.notice)
    }

    @Test
    fun adresse_vide_ouvre_le_relais_sans_sonde_ni_message() {
        var calls = 0
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = "   ",
            transportMode = TransportMode.AUTO,
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals(0, calls)
        assertEquals(DrawMode.RELAY, resolution.mode)
        assertEquals(relayLink, resolution.url)
        assertNull("champ vide = choix assumé, pas une bascule", resolution.notice)
    }

    @Test
    fun adresse_invalide_ouvre_le_relais_et_le_dit() {
        var calls = 0
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = "ftp://192.168.1.20:8188",
            transportMode = TransportMode.AUTO,
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals(0, calls)
        assertEquals(DrawMode.RELAY, resolution.mode)
        assertEquals(relayLink, resolution.url)
        assertEquals(DrawNotice.BAD_BASE, resolution.notice)
    }

    @Test
    fun sonde_qui_echoue_ou_qui_expire_ouvre_le_relais_et_le_dit() {
        // 404 (jeton inconnu du pack), 302 (portail qui redirige), 500 et
        // `null` (timeout / réseau coupé) : jamais 200 ⇒ relais.
        for (code in listOf<Int?>(404, 302, 500, 0, null)) {
            val resolution = DrawResolver.resolve(
                link = relayValid(),
                directBase = packBase,
                transportMode = TransportMode.AUTO,
                probe = { _, _ -> code },
            )
            assertEquals("code $code", DrawMode.RELAY, resolution.mode)
            assertEquals("code $code : URL du QR", relayLink, resolution.url)
            assertEquals(
                "code $code : l'URL directe reste connue pour le repli symétrique",
                "http://192.168.1.20:8188/aih/draw/tok123?l=fr",
                resolution.directUrl,
            )
            assertEquals("code $code", DrawNotice.directFailed(packBase), resolution.notice)
        }
    }

    // ── cache « direct KO sur ce réseau » (5 min) ──────────────────────────

    @Test
    fun un_direct_connu_KO_ne_est_plus_sonde_avant_l_echeance() {
        var calls = 0
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.AUTO,
            directKoUntil = 1_000_000L + DrawResolver.DIRECT_KO_TTL_MS,
            now = { 1_000_000L },
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals("pas de sonde pendant le délai de KO", 0, calls)
        assertEquals(DrawMode.RELAY, resolution.mode)
        assertEquals(relayLink, resolution.url)
        assertNull("pas de tentative directe ⇒ pas de repli symétrique", resolution.directUrl)
        assertEquals(DrawNotice.DIRECT_KO, resolution.notice)

        // Après l'échéance, la sonde repart.
        val after = DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.AUTO,
            directKoUntil = 1_000_000L,
            now = { 1_000_000L + DrawResolver.DIRECT_KO_TTL_MS },
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals(1, calls)
        assertEquals(DrawMode.DIRECT, after.mode)
    }

    @Test
    fun le_delai_de_KO_est_de_cinq_minutes() {
        assertEquals(5 * 60_000L, DrawResolver.DIRECT_KO_TTL_MS)
    }

    // ── budget total ≤ ~2,5 s ──────────────────────────────────────────────

    @Test
    fun le_budget_total_borne_le_delai_de_la_sonde() {
        assertTrue("budget cohérent", DrawResolver.BUDGET_MS <= 2_500L)
        assertTrue("sonde courte", DrawResolver.PROBE_TIMEOUT_MS <= 1_200L)

        var timeout: Long = -1
        DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.AUTO,
            now = { 0L },
            probe = { _, ms ->
                timeout = ms
                200
            },
        )
        assertEquals("la sonde ne dépasse pas son délai court", DrawResolver.PROBE_TIMEOUT_MS, timeout)

        // Adresse déjà résolue (aucun appel réseau) : le temps restant est intact.
        val slowProbe: (String, Long) -> Int? = { _, ms ->
            timeout = ms
            null
        }
        DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.AUTO,
            now = { 0L },
            probe = slowProbe,
        )
        assertTrue("timeout ≤ budget", timeout <= DrawResolver.BUDGET_MS)
    }

    @Test
    fun budget_epuise_la_sonde_n_est_pas_tentee() {
        var calls = 0
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.AUTO,
            now = sequenceOf(0L, DrawResolver.BUDGET_MS).iterator()::next,
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals("budget épuisé ⇒ aucune attente ajoutée", 0, calls)
        assertEquals(DrawMode.RELAY, resolution.mode)
        assertEquals(DrawNotice.directFailed(packBase), resolution.notice)
    }

    // ── matrice : mode de transport × adresse du pack ──────────────────────

    @Test
    fun matrice_proxy_relais_seulement_quelle_que_soit_l_adresse() {
        for (base in listOf("", packBase, "ftp://192.168.1.20:8188")) {
            var calls = 0
            val resolution = DrawResolver.resolve(
                link = relayValid(),
                directBase = base,
                transportMode = TransportMode.PROXY,
                probe = { _, _ ->
                    calls++
                    200
                },
            )
            assertEquals("adresse « $base » : aucune sonde", 0, calls)
            assertEquals("adresse « $base »", DrawMode.RELAY, resolution.mode)
            assertEquals(relayLink, resolution.url)
            assertNull("adresse « $base » : aucun repli symétrique en PROXY", resolution.directUrl)
            assertNull(resolution.notice)
            assertNull("adresse « $base » : aucune erreur, le relais répond", resolution.error)
            assertTrue("adresse « $base »", resolution.directOnly.not())
        }
    }

    @Test
    fun matrice_auto_selon_l_adresse_et_la_sonde() {
        // Adresse vide → relais, sans sonde ni message.
        var calls = 0
        val blank = DrawResolver.resolve(
            link = relayValid(), directBase = "", transportMode = TransportMode.AUTO,
            probe = { _, _ -> calls++; 200 },
        )
        assertEquals(0, calls)
        assertEquals(DrawMode.RELAY, blank.mode)
        assertNull(blank.notice)

        // Adresse invalide → relais + message, sans sonde.
        val invalid = DrawResolver.resolve(
            link = relayValid(), directBase = "ftp://mauvais", transportMode = TransportMode.AUTO,
            probe = { _, _ -> calls++; 200 },
        )
        assertEquals(0, calls)
        assertEquals(DrawMode.RELAY, invalid.mode)
        assertEquals(DrawNotice.BAD_BASE, invalid.notice)

        // Adresse valide + sonde 200 → direct.
        val ok = DrawResolver.resolve(
            link = relayValid(), directBase = packBase, transportMode = TransportMode.AUTO,
            probe = { _, _ -> 200 },
        )
        assertEquals(DrawMode.DIRECT, ok.mode)
        assertEquals("http://192.168.1.20:8188/aih/draw/tok123?l=fr", ok.url)
        assertNull(ok.notice)

        // Adresse valide + sonde en échec → relais, avec l'adresse testée.
        val ko = DrawResolver.resolve(
            link = relayValid(), directBase = packBase, transportMode = TransportMode.AUTO,
            probe = { _, _ -> null },
        )
        assertEquals(DrawMode.RELAY, ko.mode)
        assertEquals(relayLink, ko.url)
        assertEquals(DrawNotice.directFailed(packBase), ko.notice)
        assertTrue("l'adresse testée est dans le message", ko.notice!!.contains(packBase))
        assertEquals("repli symétrique conservé", "http://192.168.1.20:8188/aih/draw/tok123?l=fr", ko.directUrl)
    }

    @Test
    fun matrice_direct_adresse_valide_et_pack_joignable_donne_le_direct() {
        var probed: String? = null
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.DIRECT,
            probe = { url, _ ->
                probed = url
                200
            },
        )
        assertEquals("http://192.168.1.20:8188/aih/draw-session/tok123", probed)
        assertEquals(DrawMode.DIRECT, resolution.mode)
        assertEquals("http://192.168.1.20:8188/aih/draw/tok123?l=fr", resolution.url)
        assertEquals(resolution.url, resolution.directUrl)
        assertTrue(resolution.directOnly)
        assertNull(resolution.error)
        assertNull(resolution.notice)
    }

    @Test
    fun matrice_direct_pack_injoignable_reste_en_direct_et_le_dit() {
        // Aucun code 200 (404, portail 302, 500, timeout/réseau `null`) : le mode
        // « Direct ComfyUI » NE RETOMBE JAMAIS sur le relais AI-Helper.
        for (code in listOf<Int?>(404, 302, 500, 0, null)) {
            val resolution = DrawResolver.resolve(
                link = relayValid(),
                directBase = packBase,
                transportMode = TransportMode.DIRECT,
                probe = { _, _ -> code },
            )
            assertEquals("code $code", DrawMode.DIRECT, resolution.mode)
            assertTrue("code $code : direct seulement", resolution.directOnly)
            assertTrue("code $code : le relais n'est PAS la cible", resolution.url != relayLink)
            assertTrue(
                "code $code : l'erreur nomme l'adresse testée",
                resolution.error.orEmpty().contains(packBase),
            )
            assertTrue(
                "code $code : injoignable / timeout dit explicitement",
                resolution.error.orEmpty().contains("injoignable"),
            )
            assertNull("code $code : aucun repli silencieux", resolution.notice)
        }
    }

    @Test
    fun matrice_direct_adresse_vide_ou_invalide_est_une_erreur_franche() {
        var calls = 0
        for (base in listOf("", "   ", "ftp://192.168.1.20:8188", "192.168.1.20:8188")) {
            val resolution = DrawResolver.resolve(
                link = relayValid(),
                directBase = base,
                transportMode = TransportMode.DIRECT,
                probe = { _, _ ->
                    calls++
                    200
                },
            )
            assertEquals("adresse « $base »", DrawMode.DIRECT, resolution.mode)
            assertTrue("adresse « $base »", resolution.directOnly)
            assertTrue("adresse « $base » : message présent", !resolution.error.isNullOrBlank())
            assertTrue(
                "adresse « $base » : le relais n'est jamais ouvert",
                resolution.url != relayLink,
            )
        }
        assertEquals("aucune sonde sans adresse exploitable", 0, calls)
    }

    @Test
    fun matrice_direct_ignore_le_cache_de_KO_et_sonde_quand_meme() {
        // En AUTO, le KO mémorisé 5 min court-circuite la sonde ; en DIRECT il n'y
        // a pas de relais de repli : on re-sonde quand même.
        var calls = 0
        val resolution = DrawResolver.resolve(
            link = relayValid(),
            directBase = packBase,
            transportMode = TransportMode.DIRECT,
            directKoUntil = 1_000_000L + DrawResolver.DIRECT_KO_TTL_MS,
            now = { 1_000_000L },
            probe = { _, _ ->
                calls++
                200
            },
        )
        assertEquals(1, calls)
        assertEquals(DrawMode.DIRECT, resolution.mode)
        assertNull(resolution.error)
    }

    // ── sonde réseau réelle (MockWebServer) ────────────────────────────────

    @Test
    fun la_sonde_ne_porte_jamais_la_cle_de_l_app_et_ne_suit_pas_une_redirection() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"state\":\"pending\"}"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login"))
        server.enqueue(MockResponse().setResponseCode(404))
        server.start()
        try {
            // Le client `AppNet.pack` ne porte AUCUN intercepteur Bearer.
            AppNet.setApiKey("aih_secret_de_l_app")
            val probe = DrawPackProbe(AppNet.pack)
            val base = server.url("/").toString().trimEnd('/')
            val url = DrawResolver.sessionProbeUrl(base, "tok123")!!

            assertEquals(200, probe.probe(url, timeoutMs = 1_000))
            val first = server.takeRequest()
            assertEquals("GET", first.method)
            assertEquals("/aih/draw-session/tok123", first.path)
            assertNull("la clé de l'app ne sort jamais vers le pack", first.getHeader("Authorization"))

            // Redirection NON suivie : un portail de connexion n'est pas le pack.
            assertEquals(302, probe.probe(url, timeoutMs = 1_000))
            server.takeRequest()
            assertEquals("aucune requête vers /login", 2, server.requestCount)

            assertEquals(404, probe.probe(url, timeoutMs = 1_000))
        } finally {
            AppNet.setApiKey("")
            server.shutdown()
        }
    }

    @Test
    fun la_sonde_rend_null_quand_le_pack_est_muet() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeadersDelay(2, java.util.concurrent.TimeUnit.SECONDS)
        )
        server.start()
        try {
            val probe = DrawPackProbe(AppNet.pack)
            val base = server.url("/").toString().trimEnd('/')
            val url = DrawResolver.sessionProbeUrl(base, "tok123")!!
            assertNull("timeout court ⇒ pas de mode direct", probe.probe(url, timeoutMs = 150))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun une_url_invalide_ne_fait_pas_crasher_la_sonde() {
        val probe = DrawPackProbe(AppNet.pack)
        assertNull(probe.probe("pas une url", timeoutMs = 100))
        assertNotNull(DrawResolver.sessionProbeUrl(packBase, "tok123"))
    }
}
