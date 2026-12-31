package com.aih.companion.feature.draw

import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import com.aih.companion.core.prefs.TransportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Parcours RÉSOLUTION → chargement → bascule automatique de l'onglet Dessin :
 * machine à états (pure) puis ViewModel (sonde + préférences).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DrawResolveFlowTest {

    private val relayLink = "http://192.168.1.100:5000/api/comfy/draw/tok123?l=fr"
    private val packBase = "http://192.168.1.20:8188"
    private val directPage = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"

    private val scheduler = TestCoroutineScheduler()
    private val mainDispatcher = StandardTestDispatcher(scheduler)

    @Before
    fun setUp() = Dispatchers.setMain(mainDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Ouvre le lien du QR en demandant la résolution (comportement de l'app). */
    private fun opening(): DrawState = reduceDraw(DrawState(), DrawEvent.Open(relayLink, resolve = true))

    private fun resolved(state: DrawState, resolution: DrawResolution, token: String = "tok123"): DrawState =
        reduceDraw(state, DrawEvent.Resolved(resolution, token))

    // ── résolution ─────────────────────────────────────────────────────────

    @Test
    fun ouvrir_un_lien_de_relais_passe_par_la_resolution_avant_le_canvas() {
        val state = opening()
        assertEquals(DrawStatus.RESOLVING, state.status)
        assertTrue(state.resolving)
        assertNull("la session n'est PAS encore ouverte", state.url)
        assertFalse("aucun faux timeout : pas de chien de garde sans session ouverte", state.canvasVisible)
        assertFalse("l'écran de saisie reste masqué pendant la sonde", state.linkEntryVisible)
        assertEquals("le lien du QR est gardé pour le repli", relayLink, state.relayUrl)
        assertEquals(relayLink, state.lastUrl)
        assertEquals("tok123", state.token)
    }

    @Test
    fun un_qr_deja_direct_ouvre_immediatement_sans_sonde() {
        val direct = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"
        val state = reduceDraw(DrawState(), DrawEvent.Open(direct, resolve = true))
        assertEquals(DrawStatus.LOADING, state.status)
        assertEquals(DrawMode.DIRECT, state.mode)
        assertEquals(direct, state.url)
        assertEquals(direct, state.directUrl)
        assertNull("pas de repli vers un relais que le QR ne donne pas", state.relayUrl)
        assertTrue(state.canvasVisible)
    }

    @Test
    fun une_resolution_directe_ouvre_la_page_du_pack() {
        val state = resolved(
            opening(),
            DrawResolution(DrawMode.DIRECT, directPage, directUrl = directPage),
        )
        assertEquals(DrawStatus.LOADING, state.status)
        assertEquals(DrawMode.DIRECT, state.mode)
        assertEquals(directPage, state.url)
        assertEquals(directPage, state.directUrl)
        assertEquals("relais gardé en réserve", relayLink, state.relayUrl)
        assertNull(state.notice)
        assertTrue(state.canvasVisible)
    }

    @Test
    fun une_resolution_relais_ouvre_le_lien_du_qr_avec_le_message_discret() {
        val state = resolved(
            opening(),
            DrawResolution(DrawMode.RELAY, relayLink, directUrl = directPage, notice = DrawNotice.DIRECT_FAILED),
        )
        assertEquals(DrawStatus.LOADING, state.status)
        assertEquals(DrawMode.RELAY, state.mode)
        assertEquals(relayLink, state.url)
        assertEquals(directPage, state.directUrl)
        assertEquals(DrawNotice.DIRECT_FAILED, state.notice)
    }

    @Test
    fun une_resolution_perimee_ou_hors_resolution_est_ignoree() {
        val resolving = opening()
        val otherToken = resolved(resolving, DrawResolution(DrawMode.RELAY, relayLink), token = "autre")
        assertEquals("résolution d'un lien déjà remplacé", resolving, otherToken)

        val idle = DrawState()
        assertEquals(idle, resolved(idle, DrawResolution(DrawMode.RELAY, relayLink)))
    }

    // ── bascule automatique UNIQUE : direct KO → relais ─────────────────────

    private fun directLoading(): DrawState = resolved(
        opening(),
        DrawResolution(DrawMode.DIRECT, directPage, directUrl = directPage),
    )

    @Test
    fun un_echec_du_direct_recharge_le_relais_une_seule_fois() {
        val loading = directLoading()

        val switched = reduceDraw(loading, DrawEvent.PageNetworkError())
        assertEquals(DrawStatus.LOADING, switched.status)
        assertEquals(DrawMode.RELAY, switched.mode)
        assertEquals(relayLink, switched.url)
        assertTrue(switched.switched)
        assertEquals(DrawNotice.FALLBACK_RELAY, switched.notice)
        assertNull("pas d'écran d'erreur : on retente sur le relais", switched.message)

        // Deuxième échec (cette fois sur le relais) : plus de bascule possible.
        val failed = reduceDraw(switched, DrawEvent.PageNetworkError())
        assertEquals(DrawStatus.ERROR, failed.status)
        assertTrue(failed.message!!.contains("injoignable"))
        assertFalse(failed.canvasVisible)
    }

    @Test
    fun le_chien_de_garde_et_le_reseau_coupe_sur_le_direct_basculent_aussi() {
        val timeout = reduceDraw(directLoading(), DrawEvent.PageTimeout)
        assertEquals(DrawMode.RELAY, timeout.mode)
        assertEquals(relayLink, timeout.url)
        assertEquals(DrawNotice.FALLBACK_RELAY, timeout.notice)

        val offline = reduceDraw(directLoading(), DrawEvent.PageNetworkError("certificat refusé"))
        assertEquals(DrawMode.RELAY, offline.mode)
        assertEquals(relayLink, offline.url)
        assertEquals(DrawNotice.FALLBACK_RELAY, offline.notice)
    }

    @Test
    fun un_qr_direct_sans_relais_ne_bascule_pas() {
        val direct = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"
        val loading = reduceDraw(DrawState(), DrawEvent.Open(direct, resolve = true))
        val failed = reduceDraw(loading, DrawEvent.PageNetworkError())
        assertEquals(DrawStatus.ERROR, failed.status)
        assertFalse(failed.switched)
        assertTrue(failed.message!!.contains("injoignable"))
    }

    @Test
    fun un_echec_apres_bascule_ne_repasse_pas_en_chargement() {
        val switched = reduceDraw(directLoading(), DrawEvent.PageNetworkError())
        val ready = reduceDraw(switched, DrawEvent.PageLoaded)
        assertEquals(DrawStatus.READY, ready.status)
        assertEquals(DrawMode.RELAY, ready.mode)

        val again = reduceDraw(ready, DrawEvent.PageTimeout)
        assertEquals("une seule bascule, déjà consommée", DrawStatus.ERROR, again.status)
        assertEquals(DrawMode.RELAY, again.mode)
    }

    // ── bascule symétrique : relais 502/504 → tentative directe ─────────────

    private fun relayLoading(): DrawState = resolved(
        opening(),
        DrawResolution(DrawMode.RELAY, relayLink, directUrl = directPage, notice = DrawNotice.DIRECT_FAILED),
    )

    @Test
    fun un_502_ou_un_504_du_relais_tente_le_direct_une_fois() {
        for (code in listOf(502, 504)) {
            val switched = reduceDraw(relayLoading(), DrawEvent.PageHttpError(code))
            assertEquals("code $code", DrawStatus.LOADING, switched.status)
            assertEquals("code $code", DrawMode.DIRECT, switched.mode)
            assertEquals("code $code", directPage, switched.url)
            assertTrue("code $code", switched.switched)
            assertEquals("code $code", DrawNotice.FALLBACK_DIRECT, switched.notice)
            assertNull("code $code", switched.message)

            // Le direct échoue à son tour : plus de bascule, message d'erreur.
            val failed = reduceDraw(switched, DrawEvent.PageNetworkError())
            assertEquals("code $code", DrawStatus.ERROR, failed.status)
            assertTrue("code $code", failed.message!!.contains("injoignable"))
        }
    }

    @Test
    fun les_autres_codes_du_relais_ne_basculent_pas() {
        for (code in listOf(400, 401, 403, 404, 410, 500, 503)) {
            val state = reduceDraw(relayLoading(), DrawEvent.PageHttpError(code))
            assertEquals("code $code", DrawStatus.ERROR, state.status)
            assertFalse("code $code", state.switched)
            assertNotNull("code $code", state.message)
        }
    }

    @Test
    fun un_502_en_direct_ne_bascule_pas_vers_un_relais_deja_ecarte() {
        val state = reduceDraw(directLoading(), DrawEvent.PageHttpError(502))
        assertEquals(DrawStatus.ERROR, state.status)
        assertFalse(state.switched)
        assertNotNull(state.message)
    }

    @Test
    fun sans_url_directe_connue_le_relais_ne_bascule_pas() {
        val noDirect = resolved(opening(), DrawResolution(DrawMode.RELAY, relayLink, directUrl = null))
        val state = reduceDraw(noDirect, DrawEvent.PageHttpError(502))
        assertEquals(DrawStatus.ERROR, state.status)
        assertFalse(state.switched)
    }

    @Test
    fun reessayer_garde_le_mode_courant_et_ne_rearme_pas_la_bascule() {
        val switched = reduceDraw(directLoading(), DrawEvent.PageNetworkError())
        val failed = reduceDraw(switched, DrawEvent.PageNetworkError())
        val retried = reduceDraw(failed, DrawEvent.Retry)
        assertEquals(DrawStatus.LOADING, retried.status)
        assertEquals("on réessaie le relais, pas le direct", relayLink, retried.url)
        assertTrue(retried.switched)
        assertNull(retried.notice)
    }

    @Test
    fun fermer_remet_le_mode_et_les_cibles_a_zero() {
        val closed = reduceDraw(directLoading(), DrawEvent.Close)
        assertEquals(DrawStatus.NO_LINK, closed.status)
        assertNull(closed.url)
        assertNull(closed.mode)
        assertNull(closed.relayUrl)
        assertNull(closed.directUrl)
        assertNull(closed.notice)
        assertFalse(closed.switched)
        assertTrue(closed.linkEntryVisible)
        assertEquals("le dernier lien reste pour rouvrir", relayLink, closed.lastUrl)
    }

    // ── ViewModel : sonde + préférences ────────────────────────────────────

    private fun storeWith(
        transportMode: TransportMode = TransportMode.AUTO,
        comfyUrl: String = packBase,
    ): Pair<AppPrefs, InMemoryKeyValueStore> {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        prefs.setTransportMode(transportMode)
        prefs.setComfyUrl(comfyUrl)
        return prefs to store
    }

    @Test
    fun le_viewmodel_sonde_le_pack_puis_ouvre_la_cible_directe() {
        val (prefs, _) = storeWith()
        var probed: String? = null
        var timeout: Long = 0
        val vm = DrawViewModel(
            prefs = prefs,
            probe = { url, ms ->
                probed = url
                timeout = ms
                200
            },
            io = mainDispatcher,
            now = { 1_000_000L },
        )

        vm.open(relayLink)
        assertEquals(DrawStatus.RESOLVING, vm.state.value.status)

        scheduler.advanceUntilIdle()
        assertEquals("http://192.168.1.20:8188/aih/draw-session/tok123", probed)
        assertEquals(DrawResolver.PROBE_TIMEOUT_MS, timeout)
        assertEquals(DrawStatus.LOADING, vm.state.value.status)
        assertEquals(DrawMode.DIRECT, vm.state.value.mode)
        assertEquals(directPage, vm.state.value.url)
        assertNull(vm.state.value.notice)
    }

    @Test
    fun le_viewmodel_retombe_sur_le_relais_quand_la_sonde_echoue() {
        val (prefs, _) = storeWith()
        val vm = DrawViewModel(
            prefs = prefs,
            probe = { _, _ -> null },
            io = mainDispatcher,
            now = { 1_000_000L },
        )
        vm.open(relayLink)
        scheduler.advanceUntilIdle()

        assertEquals(DrawStatus.LOADING, vm.state.value.status)
        assertEquals(DrawMode.RELAY, vm.state.value.mode)
        assertEquals(relayLink, vm.state.value.url)
        assertEquals(DrawNotice.directFailed(packBase), vm.state.value.notice)
    }

    @Test
    fun sans_adresse_ou_en_mode_proxy_le_viewmodel_ne_sonde_pas() {
        var calls = 0
        val probe: (String, Long) -> Int? = { _, _ ->
            calls++
            200
        }

        val (noAddress, _) = storeWith(comfyUrl = "")
        val vm1 = DrawViewModel(noAddress, probe, mainDispatcher) { 1_000_000L }
        vm1.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals("adresse vide ⇒ relais direct", DrawStatus.LOADING, vm1.state.value.status)
        assertEquals(DrawMode.RELAY, vm1.state.value.mode)
        assertEquals(relayLink, vm1.state.value.url)
        assertNull(vm1.state.value.notice)

        val (proxy, _) = storeWith(transportMode = TransportMode.PROXY)
        val vm2 = DrawViewModel(proxy, probe, mainDispatcher) { 1_000_000L }
        vm2.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals("le mode Proxy ne sonde jamais", 0, calls)
        assertEquals(DrawMode.RELAY, vm2.state.value.mode)
        assertEquals(relayLink, vm2.state.value.url)
    }

    // ── mode « Direct ComfyUI » : direct seulement, jamais le relais ────────

    @Test
    fun le_mode_direct_ouvre_le_pack_quand_la_sonde_repond() {
        val (prefs, _) = storeWith(transportMode = TransportMode.DIRECT)
        val vm = DrawViewModel(prefs, { _, _ -> 200 }, mainDispatcher) { 1_000_000L }
        vm.open(relayLink)
        assertEquals(DrawStatus.RESOLVING, vm.state.value.status)
        scheduler.advanceUntilIdle()

        assertEquals(DrawMode.DIRECT, vm.state.value.mode)
        assertEquals(directPage, vm.state.value.url)
        assertTrue("direct seulement : aucun repli armé", vm.state.value.directOnly)
        assertNull(vm.state.value.message)
        assertNull(vm.state.value.notice)
    }

    @Test
    fun le_mode_direct_avec_un_pack_injoignable_reste_en_direct_et_le_dit() {
        val (prefs, _) = storeWith(transportMode = TransportMode.DIRECT)
        val vm = DrawViewModel(prefs, { _, _ -> null }, mainDispatcher) { 1_000_000L }
        vm.open(relayLink)
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals("jamais de repli sur le relais", DrawStatus.ERROR, state.status)
        assertEquals(DrawMode.DIRECT, state.mode)
        assertNull("aucune cible ouvrable : surtout pas le relais", state.url)
        assertTrue("direct seulement", state.directOnly)
        assertTrue(
            "l'erreur nomme l'adresse testée : ${state.message}",
            state.message.orEmpty().contains(packBase),
        )
        assertTrue(state.message.orEmpty().contains("injoignable"))
        assertNull("aucun message discret de bascule", state.notice)
        assertEquals("le lien du QR reste en réserve pour « Réessayer »", relayLink, state.relayUrl)
    }

    @Test
    fun le_mode_direct_sans_adresse_est_une_erreur_franche_sans_sonde() {
        var calls = 0
        val (prefs, _) = storeWith(transportMode = TransportMode.DIRECT, comfyUrl = "")
        val vm = DrawViewModel(prefs, { _, _ ->
            calls++
            200
        }, mainDispatcher) { 1_000_000L }
        vm.open(relayLink)
        scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals(0, calls)
        assertEquals(DrawStatus.ERROR, state.status)
        assertEquals(DrawMode.DIRECT, state.mode)
        assertNull(state.url)
        assertEquals(DrawNotice.DIRECT_NEEDS_BASE, state.message)
    }

    @Test
    fun le_mode_direct_ne_bascule_pas_au_chargement_si_le_pack_lache() {
        val (prefs, _) = storeWith(transportMode = TransportMode.DIRECT)
        val vm = DrawViewModel(prefs, { _, _ -> 200 }, mainDispatcher) { 1_000_000L }
        vm.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals(DrawMode.DIRECT, vm.state.value.mode)

        // Le pack décroche APRÈS la sonde : erreur réseau, pas de relais.
        vm.pageNetworkError("connection refusée")
        val state = vm.state.value
        assertEquals(DrawStatus.ERROR, state.status)
        assertEquals(DrawMode.DIRECT, state.mode)
        assertTrue("la cible n'est jamais le relais : ${state.url}", state.url != relayLink)
        assertFalse("aucune bascule automatique", state.switched)
        assertTrue(state.message.orEmpty().contains(packBase))
    }

    @Test
    fun reessayer_en_mode_direct_re_sonde_meme_sans_adresse() {
        var calls = 0
        val (prefs, _) = storeWith(transportMode = TransportMode.DIRECT, comfyUrl = "")
        val vm = DrawViewModel(prefs, { _, _ ->
            calls++
            200
        }, mainDispatcher) { 1_000_000L }
        vm.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals(DrawStatus.ERROR, vm.state.value.status)
        assertEquals(0, calls)

        // L'utilisateur corrige l'adresse dans les Réglages puis « Réessayer ».
        prefs.setComfyUrl(packBase)
        vm.retry()
        assertEquals(DrawStatus.RESOLVING, vm.state.value.status)
        scheduler.advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(DrawMode.DIRECT, vm.state.value.mode)
        assertEquals(directPage, vm.state.value.url)
    }

    @Test
    fun un_echec_du_direct_memorise_5_minutes_de_KO_pour_les_prochains_liens() {
        val now = 1_000_000L
        val (prefs, store) = storeWith()
        var calls = 0
        val probe: (String, Long) -> Int? = { _, _ ->
            calls++
            200
        }
        val vm = DrawViewModel(prefs, probe, mainDispatcher) { now }
        vm.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals(DrawMode.DIRECT, vm.state.value.mode)

        // Le pack local ne répond plus au chargement de la page.
        vm.pageNetworkError()
        assertEquals(DrawMode.RELAY, vm.state.value.mode)
        assertEquals(relayLink, vm.state.value.url)
        assertEquals("KO mémorisé 5 min", now + DrawResolver.DIRECT_KO_TTL_MS, prefs.getDirectKoUntil())
        assertEquals(
            (now + DrawResolver.DIRECT_KO_TTL_MS).toString(),
            store.getString(AppPrefs.KEY_DIRECT_KO_UNTIL),
        )

        // Lien suivant : on ne re-sonde pas, on va droit au relais.
        val callsBefore = calls
        vm.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals("aucune sonde pendant le délai de KO", callsBefore, calls)
        assertEquals(DrawMode.RELAY, vm.state.value.mode)
        assertEquals(DrawNotice.DIRECT_KO, vm.state.value.notice)
    }

    @Test
    fun le_delai_de_KO_expire_et_la_sonde_repart() {
        var clock = 1_000_000L
        val (prefs, _) = storeWith()
        var calls = 0
        val vm = DrawViewModel(prefs, { _, _ ->
            calls++
            200
        }, mainDispatcher) { clock }

        vm.open(relayLink)
        scheduler.advanceUntilIdle()
        vm.pageTimeout()
        assertEquals(DrawMode.RELAY, vm.state.value.mode)

        val before = calls
        clock += DrawResolver.DIRECT_KO_TTL_MS + 1
        vm.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals("la sonde repart après 5 min", before + 1, calls)
        assertEquals(DrawMode.DIRECT, vm.state.value.mode)
    }

    @Test
    fun fermer_pendant_la_resolution_annule_la_sonde() {
        val (prefs, _) = storeWith()
        val vm = DrawViewModel(prefs, { _, _ -> 200 }, mainDispatcher) { 1_000_000L }
        vm.open(relayLink)
        assertEquals(DrawStatus.RESOLVING, vm.state.value.status)
        vm.closePage()
        scheduler.advanceUntilIdle()
        assertEquals(DrawStatus.NO_LINK, vm.state.value.status)
        assertNull(vm.state.value.url)
    }

    @Test
    fun un_504_du_relais_bascule_vers_le_direct_puis_memorise_le_KO() {
        val now = 1_000_000L
        val (prefs, _) = storeWith()
        val vm = DrawViewModel(prefs, { _, _ -> null }, mainDispatcher) { now }
        vm.open(relayLink)
        scheduler.advanceUntilIdle()
        assertEquals(DrawMode.RELAY, vm.state.value.mode)
        assertEquals("la sonde a échoué : pas encore de KO mémorisé", 0L, prefs.getDirectKoUntil())

        vm.pageHttpError(504)
        assertEquals(DrawMode.DIRECT, vm.state.value.mode)
        assertEquals(directPage, vm.state.value.url)

        // Le direct ne répond pas non plus : message d'erreur (une seule bascule).
        vm.pageNetworkError()
        assertEquals(DrawStatus.ERROR, vm.state.value.status)
        assertEquals("le direct est KO sur ce réseau", now + DrawResolver.DIRECT_KO_TTL_MS, prefs.getDirectKoUntil())
    }
}
