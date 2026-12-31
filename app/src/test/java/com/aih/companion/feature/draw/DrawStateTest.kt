package com.aih.companion.feature.draw

import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import com.aih.companion.core.prefs.KeyValueStore
import com.aih.companion.core.prefs.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Machine à états de l'onglet Dessin (réduction pure + préférences). */
class DrawStateTest {

    private val relayLink = "http://192.168.1.100:5000/api/comfy/draw/tok123?l=fr"

    // ── réduction pure ─────────────────────────────────────────────────────

    @Test
    fun etat_initial_sans_lien() {
        val state = DrawState()
        assertEquals(DrawStatus.NO_LINK, state.status)
        assertTrue(state.linkEntryVisible)
        assertFalse(state.canvasVisible)
        assertNull(state.url)
        assertNull(state.lastUrl)
        assertNull(state.message)
        assertEquals("fr", state.language)
    }

    @Test
    fun restauration_du_dernier_lien_le_normalise_et_ignore_les_invalides() {
        val restored = reduceDraw(DrawState(), DrawEvent.Restore("  $relayLink  "))
        assertEquals(relayLink, restored.lastUrl)
        assertEquals("fr", restored.language)
        assertEquals("aucun lien ouvert au démarrage", DrawStatus.NO_LINK, restored.status)

        val garbage = reduceDraw(DrawState(), DrawEvent.Restore("javascript:alert(1)"))
        assertNull("un lien invalide n'est jamais mémorisé", garbage.lastUrl)

        assertNull(reduceDraw(DrawState(), DrawEvent.Restore(null)).lastUrl)
        assertEquals("fr", reduceDraw(DrawState(), DrawEvent.Restore(null)).language)
    }

    @Test
    fun ouvrir_un_lien_valide_passe_en_chargement_avec_le_canvas() {
        val state = reduceDraw(DrawState(), DrawEvent.Open(relayLink))
        assertEquals(DrawStatus.LOADING, state.status)
        assertEquals(relayLink, state.url)
        assertEquals("tok123", state.token)
        assertEquals("mémorisé", relayLink, state.lastUrl)
        assertTrue("le canvas s'affiche pendant le chargement", state.canvasVisible)
        assertFalse(state.linkEntryVisible)
        assertNull(state.message)
    }

    @Test
    fun ouvrir_un_lien_refuse_affiche_un_message_sans_rien_charger() {
        val state = reduceDraw(DrawState(), DrawEvent.Open("http://host/api/media/3"))
        assertEquals(DrawStatus.NO_LINK, state.status)
        assertNull(state.url)
        assertNull(state.lastUrl)
        assertFalse(state.canvasVisible)
        assertNotNull(state.message)
        assertTrue(state.message!!.contains("/api/comfy/draw/"))
    }

    @Test
    fun un_lien_refuse_n_ecrase_pas_un_lien_valide_deja_ouvert() {
        val opened = reduceDraw(DrawState(), DrawEvent.Open(relayLink))
        val refused = reduceDraw(opened, DrawEvent.Open("http://host/api/comfy/draw/a b"))
        assertEquals("l'URL ouverte reste", relayLink, refused.url)
        assertEquals(relayLink, refused.lastUrl)
        assertNotNull(refused.message)
    }

    @Test
    fun page_chargee_passe_en_pret() {
        val loaded = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageLoaded,
        )
        assertEquals(DrawStatus.READY, loaded.status)
        assertTrue(loaded.canvasVisible)
        assertNull(loaded.message)
    }

    @Test
    fun page_expiree_410_passe_en_erreur_et_garde_le_lien_pour_reessayer() {
        val expired = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(410),
        )
        assertEquals(DrawStatus.ERROR, expired.status)
        assertFalse(expired.canvasVisible)
        assertTrue(expired.linkEntryVisible)
        assertTrue(expired.message!!.contains("expiré"))
        assertTrue(expired.message!!.contains("410"))
        assertEquals("le lien reste pour réessayer", relayLink, expired.url)
    }

    @Test
    fun page_chargee_apres_une_erreur_ne_repasse_pas_en_pret() {
        val expired = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(410),
        )
        val after = reduceDraw(expired, DrawEvent.PageLoaded)
        assertEquals(DrawStatus.ERROR, after.status)
    }

    @Test
    fun autre_erreur_http_et_erreur_reseau_passe_en_erreur() {
        val loading = reduceDraw(DrawState(), DrawEvent.Open(relayLink))

        val http404 = reduceDraw(loading, DrawEvent.PageHttpError(404))
        assertEquals(DrawStatus.ERROR, http404.status)
        assertTrue(http404.message!!.contains("404"))

        val offline = reduceDraw(loading, DrawEvent.PageNetworkError())
        assertEquals(DrawStatus.ERROR, offline.status)
        assertTrue(offline.message!!.contains("injoignable"))

        val pageExpired = reduceDraw(loading, DrawEvent.PageExpired)
        assertEquals(DrawStatus.ERROR, pageExpired.status)
        assertTrue(pageExpired.message!!.contains("expiré"))
    }

    // ── échecs SILENCIEUX (écran vide sans message) ──────────────────────

    @Test
    fun un_delai_depasse_affiche_un_message() {
        val loading = reduceDraw(DrawState(), DrawEvent.Open(relayLink))

        // Chien de garde : la session n'a jamais rappelé → on rend la main
        // plutôt que de laisser un écran vide.
        val timeout = reduceDraw(loading, DrawEvent.PageTimeout)
        assertEquals(DrawStatus.ERROR, timeout.status)
        assertTrue(timeout.message!!.contains("temps"))
        assertFalse(timeout.canvasVisible)
        assertTrue(timeout.linkEntryVisible)
        assertEquals("le lien reste pour réessayer", relayLink, timeout.url)
    }

    @Test
    fun les_echecs_sans_lien_courant_sont_ignores() {
        assertEquals(DrawState(), reduceDraw(DrawState(), DrawEvent.PageTimeout))
        assertEquals(DrawState(), reduceDraw(DrawState(), DrawEvent.PageNetworkError()))
    }

    @Test
    fun un_echec_apres_une_session_prete_ne_repasse_pas_en_chargement() {
        val ready = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageLoaded,
        )
        // Un rappel tardif ne doit pas ressusciter l'état prêt après une erreur.
        val failed = reduceDraw(ready, DrawEvent.PageTimeout)
        assertEquals(DrawStatus.ERROR, failed.status)
        assertEquals(DrawStatus.ERROR, reduceDraw(failed, DrawEvent.PageLoaded).status)
    }

    // ── 503 : pourquoi, pas seulement un code ──────────────────────────────

    @Test
    fun un_503_du_relais_dit_que_le_relais_n_est_pas_configure() {
        val state = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(503),
        )
        assertEquals(DrawStatus.ERROR, state.status)
        val message = state.message!!
        assertTrue("le message dit la CAUSE", message.contains("pas configuré"))
        assertTrue("le réglage manquant est nommé", message.contains("comfy_base_url"))
        assertTrue("le code reste pour le diagnostic", message.contains("HTTP 503"))
    }

    @Test
    fun le_motif_machine_du_relais_prime_sur_le_code() {
        val loading = reduceDraw(DrawState(), DrawEvent.Open(relayLink))

        val notConfigured = reduceDraw(
            loading,
            DrawEvent.PageHttpError(503, DrawReason.RELAY_NOT_CONFIGURED),
        )
        assertTrue(notConfigured.message!!.contains("comfy_base_url"))

        val packDown = reduceDraw(
            loading,
            DrawEvent.PageHttpError(502, DrawReason.PACK_UNREACHABLE),
        )
        assertTrue(packDown.message!!.contains("pas joignable"))

        val redirect = reduceDraw(
            loading,
            DrawEvent.PageHttpError(502, DrawReason.PACK_REDIRECT),
        )
        assertTrue(redirect.message!!.contains("pas joignable"))

        val timeout = reduceDraw(
            loading,
            DrawEvent.PageHttpError(504, DrawReason.PACK_TIMEOUT),
        )
        assertTrue(timeout.message!!.contains("pas répondu à temps"))

        val unexpected = reduceDraw(
            loading,
            DrawEvent.PageHttpError(502, DrawReason.PACK_STATUS),
        )
        assertTrue(unexpected.message!!.contains("erreur"))
    }

    @Test
    fun les_motifs_du_tunnel_du_relais_sont_mappes_explicitement() {
        val loading = reduceDraw(DrawState(), DrawEvent.Open(relayLink))
        // Aucun de ces motifs ne doit finir en « code brut » : chacun a son
        // message, et aucun ne contient « Détail : ».
        val cases = listOf(
            Triple(503, DrawReason.TUNNEL_NOT_STARTED, "tunnel vers AI-Helper"),
            Triple(503, DrawReason.TUNNEL_INACTIVE, "aucun pack n'écoute"),
            Triple(504, DrawReason.TUNNEL_TIMEOUT, "par le tunnel"),
            Triple(503, DrawReason.TUNNEL_BUSY, "occupé"),
            Triple(403, DrawReason.TUNNEL_DENIED, "tunnel AI-Helper"),
            Triple(413, DrawReason.TUNNEL_BODY_TOO_LARGE, "16 Mio"),
            Triple(403, DrawReason.HOST_FORBIDDEN, "refusée"),
            Triple(404, DrawReason.TOKEN_UNKNOWN, "n'existe pas"),
            Triple(412, DrawReason.USER_NOT_CONFIGURED, "pour ce compte"),
            Triple(413, DrawReason.PACK_TOO_LARGE, "taille maximale"),
        )
        for ((code, reason, expected) in cases) {
            val state = reduceDraw(loading, DrawEvent.PageHttpError(code, reason))
            assertEquals("$reason", DrawStatus.ERROR, state.status)
            val message = state.message!!
            assertTrue("$reason : message clair (${message})", message.contains(expected))
            assertFalse("$reason : pas de « Détail : »", message.contains("Détail"))
            assertTrue("$reason : le code reste pour le diagnostic", message.contains("HTTP $code"))
        }
    }

    @Test
    fun le_message_actionnable_du_serveur_passe_en_premier() {
        // Le relais renvoie dans {"error"} la marche à suivre (tunnel, hôte
        // interdit…) : elle doit ouvrir le message, pas être noyée en « Détail : ».
        val actionable = "Renseignez l'URL du serveur et la clé API dans Paramètres ▸ AIH · Compte du pack."
        val state = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(503, DrawReason.TUNNEL_NOT_STARTED, actionable),
        )
        val message = state.message!!
        assertTrue("le serveur parle en premier", message.startsWith(actionable))
        assertTrue("le résumé de l'app suit", message.contains("Le pack ComfyUI n'a pas pu ouvrir le tunnel"))
        assertTrue("le code reste", message.contains("HTTP 503"))
        assertFalse("plus de « Détail : »", message.contains("Détail"))
    }

    @Test
    fun l_expiration_nomme_la_node_AIHImageCanvas_et_son_bouton() {
        val state = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(410),
        )
        val message = state.message!!
        assertTrue(message, message.contains("AIHImageCanvas"))
        assertTrue(message, message.contains("« Dessiner sur le téléphone »"))
        assertFalse("ancien nom de node proscrit", message.contains("AIH Phone Canvas"))
    }

    @Test
    fun un_503_sur_un_lien_direct_accuse_le_proxy_ou_le_pack() {
        val direct = "http://192.168.1.100:8188/aih/draw/tok123?l=fr"
        val state = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(direct)),
            DrawEvent.PageHttpError(503),
        )
        val message = state.message!!
        assertFalse(
            "un lien direct ne peut pas accuser le relais AI-Helper",
            message.contains("comfy_base_url"),
        )
        assertTrue(message.contains("indisponible"))
        assertTrue(message.contains("HTTP 503"))
    }

    @Test
    fun un_401_ou_403_accuse_le_portail_de_connexion() {
        val loading = reduceDraw(DrawState(), DrawEvent.Open(relayLink))
        for (code in listOf(401, 403)) {
            val state = reduceDraw(loading, DrawEvent.PageHttpError(code))
            assertTrue("code $code", state.message!!.contains("portail de connexion"))
            assertTrue("code $code", state.message!!.contains("HTTP $code"))
        }
    }

    @Test
    fun le_motif_machine_du_relais_ne_touche_pas_le_410() {
        val state = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(410, DrawReason.RELAY_NOT_CONFIGURED),
        )
        assertTrue(state.message!!.contains("expiré"))
    }

    // ── diagnostic : l'échec du DIRECT dit OÙ et POURQUOI ──────────────

    @Test
    fun un_404_du_pack_en_direct_parle_du_pack_et_des_reglages() {
        val directLink = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"
        val loading = reduceDraw(DrawState(), DrawEvent.Open(directLink))
        val notFound = reduceDraw(
            loading,
            DrawEvent.PageHttpError(404, null, "session de dessin introuvable"),
        )
        assertEquals(DrawStatus.ERROR, notFound.status)
        val message = notFound.message!!
        assertTrue("le code reste", message.contains("404"))
        assertTrue("l'adresse des Réglages est en cause", message.contains("Réglages"))
        assertTrue("le message du pack est conservé", message.contains("introuvable"))

        // Le même 404 derrière le RELAIS garde son message générique (le pack
        // n'est pas forcément en cause : le relais a pu perdre le jeton).
        val relayed = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(404, null, "lien inconnu"),
        )
        assertFalse(relayed.message!!.contains("Réglages"))
    }

    @Test
    fun un_echec_reseau_dit_quelle_adresse_et_quelle_cause() {
        val directLink = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"
        val loading = reduceDraw(DrawState(), DrawEvent.Open(directLink))
        val failed = reduceDraw(
            loading,
            DrawEvent.PageNetworkError("Failed to connect to /192.168.1.20:8188"),
        )
        val message = failed.message!!
        assertTrue("injoignable", message.contains("injoignable"))
        assertTrue("l'adresse visée est nommée", message.contains("http://192.168.1.20:8188"))
        assertTrue("le mode est nommé", message.contains("pack ComfyUI"))
        assertTrue("la cause technique est là", message.contains("Failed to connect"))

        // Relais : l'adresse du relais est nommée, pas celle du pack.
        val relayFailed = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageNetworkError("timeout"),
        )
        assertTrue(relayFailed.message!!.contains("relais AI-Helper"))
        assertTrue(relayFailed.message!!.contains("192.168.1.100:5000"))
    }

    @Test
    fun un_message_de_serveur_est_ajoute_au_diagnostic_http() {
        val state = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(503, DrawReason.RELAY_NOT_CONFIGURED, "relais non configuré"),
        )
        val message = state.message!!
        assertTrue("le code reste", message.contains("HTTP 503"))
        assertTrue("la cause reste", message.contains("comfy_base_url"))
        assertTrue("le message du serveur suit", message.contains("relais non configuré"))
    }

    @Test
    fun is_relayed_distingue_le_relais_du_pack_direct() {
        assertTrue(DrawLink.isRelayed(relayLink))
        assertFalse(DrawLink.isRelayed("http://192.168.1.100:8188/aih/draw/tok123?l=fr"))
        assertFalse(DrawLink.isRelayed(null))
        assertFalse(DrawLink.isRelayed("pas une url"))
    }

    @Test
    fun erreur_sans_lien_courant_est_ignoree() {
        val untouched = reduceDraw(DrawState(), DrawEvent.PageHttpError(410))
        assertEquals(DrawStatus.NO_LINK, untouched.status)
        assertNull(untouched.url)
        assertNull(untouched.message)
        assertEquals(DrawState(), reduceDraw(DrawState(), DrawEvent.Retry))
    }

    @Test
    fun reessayer_relance_le_chargement_du_meme_lien() {
        val failed = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageNetworkError(),
        )
        val retried = reduceDraw(failed, DrawEvent.Retry)
        assertEquals(DrawStatus.LOADING, retried.status)
        assertEquals(relayLink, retried.url)
        assertNull(retried.message)
    }

    @Test
    fun fermer_revient_a_la_saisie_en_gardant_le_dernier_lien() {
        val ready = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageLoaded,
        )
        val closed = reduceDraw(ready, DrawEvent.Close)
        assertEquals(DrawStatus.NO_LINK, closed.status)
        assertNull(closed.url)
        assertNull(closed.token)
        assertNull(closed.message)
        assertEquals("réouverture rapide", relayLink, closed.lastUrl)
        assertTrue(closed.linkEntryVisible)
    }

    @Test
    fun saisie_du_champ_et_ouverture_vide_le_champ() {
        val typed = reduceDraw(DrawState(), DrawEvent.DraftChanged("http://host/aih/draw/t"))
        assertEquals("http://host/aih/draw/t", typed.pasted)

        val opened = reduceDraw(typed, DrawEvent.Open(typed.pasted))
        assertEquals(DrawStatus.LOADING, opened.status)
        assertEquals("", opened.pasted)
        assertEquals("http://host/aih/draw/t", opened.url)
        assertEquals("fr", opened.language)
    }

    @Test
    fun scan_indisponible_affiche_un_message_sans_changer_de_phase() {
        val state = reduceDraw(DrawState(), DrawEvent.ScanUnavailable)
        assertEquals(DrawStatus.NO_LINK, state.status)
        assertNotNull(state.message)
        assertTrue(state.message!!.contains("caméra"))
    }

    // ── ViewModel : préférences ────────────────────────────────────────────

    /**
     * View model SANS résolution : le mode de transport est « Proxy AI-Helper »
     * (relais seulement), l'ouverture d'un lien va donc droit au relais (le
     * parcours avec sonde est couvert par [DrawResolveFlowTest]).
     */
    private fun vm(store: KeyValueStore): DrawViewModel {
        val prefs = AppPrefs(store)
        prefs.setTransportMode(TransportMode.PROXY)
        return DrawViewModel(prefs)
    }

    @Test
    fun ouvrir_un_lien_valide_le_persiste_puis_est_restaure() {
        val store = InMemoryKeyValueStore()
        val first = vm(store)
        first.open(relayLink)
        assertEquals(DrawStatus.LOADING, first.state.value.status)
        assertEquals(relayLink, store.getString(AppPrefs.KEY_LAST_DRAW_URL))

        val second = vm(store)
        assertEquals("restauré au démarrage", relayLink, second.state.value.lastUrl)
        assertEquals(DrawStatus.NO_LINK, second.state.value.status)
    }

    @Test
    fun un_lien_refuse_ne_modifie_pas_les_preferences() {
        val store = InMemoryKeyValueStore()
        val viewModel = vm(store)
        viewModel.open("http://host/api/media/1")
        assertNull(store.getString(AppPrefs.KEY_LAST_DRAW_URL))
        assertNotNull(viewModel.state.value.message)
    }

    @Test
    fun fermer_puis_rouvrir_le_dernier_lien() {
        val store = InMemoryKeyValueStore()
        val viewModel = vm(store)
        viewModel.open(relayLink)
        viewModel.pageLoaded()
        assertEquals(DrawStatus.READY, viewModel.state.value.status)
        viewModel.closePage()
        assertEquals(DrawStatus.NO_LINK, viewModel.state.value.status)

        val lastUrl = viewModel.state.value.lastUrl!!
        viewModel.open(lastUrl)
        assertEquals(DrawStatus.LOADING, viewModel.state.value.status)
        assertEquals(relayLink, viewModel.state.value.url)
    }

    @Test
    fun erreur_http_410_du_viewmodel_est_une_expiration() {
        val viewModel = vm(InMemoryKeyValueStore())
        viewModel.open(relayLink)
        viewModel.pageHttpError(410)
        assertEquals(DrawStatus.ERROR, viewModel.state.value.status)
        assertTrue(viewModel.state.value.message!!.contains("expiré"))
        viewModel.retry()
        assertEquals(DrawStatus.LOADING, viewModel.state.value.status)
    }

    @Test
    fun cle_de_preference_effacee_avec_les_reglages() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        prefs.setLastDrawUrl(relayLink)
        assertEquals(relayLink, prefs.getLastDrawUrl())
        prefs.clear()
        assertEquals("", prefs.getLastDrawUrl())
        prefs.setLastDrawUrl("   ")
        assertEquals("", prefs.getLastDrawUrl())
    }
}
