package com.aih.companion.feature.draw

import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import com.aih.companion.core.prefs.KeyValueStore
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
        assertFalse(state.webVisible)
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
    fun ouvrir_un_lien_valide_passe_en_chargement_avec_webview() {
        val state = reduceDraw(DrawState(), DrawEvent.Open(relayLink))
        assertEquals(DrawStatus.LOADING, state.status)
        assertEquals(relayLink, state.url)
        assertEquals("tok123", state.token)
        assertEquals("mémorisé", relayLink, state.lastUrl)
        assertTrue("la WebView s'affiche pendant le chargement", state.webVisible)
        assertFalse(state.linkEntryVisible)
        assertNull(state.message)
    }

    @Test
    fun ouvrir_un_lien_refuse_affiche_un_message_sans_rien_charger() {
        val state = reduceDraw(DrawState(), DrawEvent.Open("http://host/api/media/3"))
        assertEquals(DrawStatus.NO_LINK, state.status)
        assertNull(state.url)
        assertNull(state.lastUrl)
        assertFalse(state.webVisible)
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
        assertTrue(loaded.webVisible)
        assertNull(loaded.message)
    }

    @Test
    fun page_expiree_410_passe_en_erreur_et_garde_le_lien_pour_reessayer() {
        val expired = reduceDraw(
            reduceDraw(DrawState(), DrawEvent.Open(relayLink)),
            DrawEvent.PageHttpError(410),
        )
        assertEquals(DrawStatus.ERROR, expired.status)
        assertFalse(expired.webVisible)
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

        val offline = reduceDraw(loading, DrawEvent.PageNetworkError)
        assertEquals(DrawStatus.ERROR, offline.status)
        assertTrue(offline.message!!.contains("injoignable"))

        val pageExpired = reduceDraw(loading, DrawEvent.PageExpired)
        assertEquals(DrawStatus.ERROR, pageExpired.status)
        assertTrue(pageExpired.message!!.contains("expiré"))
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
            DrawEvent.PageNetworkError,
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

    private fun vm(store: KeyValueStore) = DrawViewModel(AppPrefs(store))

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
