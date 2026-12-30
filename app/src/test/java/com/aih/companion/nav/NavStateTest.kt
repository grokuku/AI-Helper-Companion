package com.aih.companion.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Réduction pure de la navigation : onglets, Réglages, garde d'entrée. */
class NavStateTest {

    @Test
    fun etat_initial_verifie_la_connexion() {
        val state = NavState()
        assertEquals(AuthGate.CHECKING, state.gate)
        assertTrue("pendant la vérification : occupé", state.busy)
        assertFalse("aucun onglet tant que ce n'est pas autorisé", state.tabsVisible)
    }

    @Test
    fun configuration_absente_force_les_reglages_et_masque_les_onglets() {
        val state = reduce(NavState(), NavAction.CheckResult(AuthGate.MISSING_CONFIG))
        assertEquals(AuthGate.MISSING_CONFIG, state.gate)
        assertTrue("Réglages forcés", state.showSettings)
        assertTrue("Réglages verrouillés", state.settingsLocked)
        assertFalse("onglets masqués", state.tabsVisible)
    }

    @Test
    fun cle_refusee_401_force_les_reglages() {
        val authorized = reduce(NavState(), NavAction.CheckResult(AuthGate.AUTHORIZED))
        assertTrue("autorisation ⇒ application", authorized.tabsVisible)

        val denied = reduce(authorized, NavAction.CheckResult(AuthGate.UNAUTHORIZED))
        assertEquals(AuthGate.UNAUTHORIZED, denied.gate)
        assertTrue(denied.showSettings)
        assertFalse(denied.tabsVisible)
    }

    @Test
    fun serveur_injoignable_force_les_reglages() {
        val failed = reduce(NavState(), NavAction.CheckResult(AuthGate.FAILED))
        assertEquals(AuthGate.FAILED, failed.gate)
        assertTrue(failed.showSettings)
        assertFalse(failed.tabsVisible)
    }

    @Test
    fun autorisation_ouvre_l_application() {
        val state = reduce(
            reduce(NavState(), NavAction.CheckResult(AuthGate.UNAUTHORIZED)),
            NavAction.CheckResult(AuthGate.AUTHORIZED),
        )
        assertEquals(AuthGate.AUTHORIZED, state.gate)
        assertFalse("un test réussi referme l'écran de garde", state.showSettings)
        assertTrue(state.tabsVisible)
    }

    @Test
    fun retour_impossible_depuis_la_garde() {
        val locked = reduce(NavState(), NavAction.CheckResult(AuthGate.MISSING_CONFIG))
        val stayed = reduce(locked, NavAction.CloseSettings)
        assertTrue("l'écran de garde ne se ferme pas", stayed.showSettings)
        assertEquals(AuthGate.MISSING_CONFIG, stayed.gate)
    }

    @Test
    fun les_reglages_s_ouvrent_et_se_ferment_quand_l_acces_est_autorise() {
        val app = reduce(NavState(), NavAction.CheckResult(AuthGate.AUTHORIZED))

        val opened = reduce(app, NavAction.OpenSettings)
        assertTrue(opened.showSettings)
        assertFalse("barre d'onglets masquée sur les Réglages", opened.tabsVisible)
        assertFalse("Réglages non verrouillés", opened.settingsLocked)

        val closed = reduce(opened, NavAction.CloseSettings)
        assertFalse(closed.showSettings)
        assertTrue(closed.tabsVisible)
    }

    @Test
    fun changer_d_onglet_quitte_les_reglages_quand_autorise() {
        val app = reduce(NavState(), NavAction.CheckResult(AuthGate.AUTHORIZED))
        val onSettings = reduce(app, NavAction.OpenSettings)
        val onChat = reduce(onSettings, NavAction.SelectTab(AppTab.CHAT))

        assertEquals(AppTab.CHAT, onChat.tab)
        assertFalse(onChat.showSettings)
        assertTrue(onChat.tabsVisible)
    }

    @Test
    fun changer_d_onglet_ne_quitte_pas_la_garde() {
        val locked = reduce(NavState(), NavAction.CheckResult(AuthGate.UNAUTHORIZED))
        val next = reduce(locked, NavAction.SelectTab(AppTab.MONITOR))

        assertEquals(AppTab.MONITOR, next.tab)
        assertTrue("la garde reste affichée", next.showSettings)
        assertFalse(next.tabsVisible)
    }

    @Test
    fun nouveau_test_depuis_l_application_ne_masque_pas_les_onglets() {
        val app = reduce(NavState(), NavAction.CheckResult(AuthGate.AUTHORIZED))
        val checking = reduce(app, NavAction.CheckStarted)
        assertEquals("un test déjà autorisé ne repasse pas en vérification", AuthGate.AUTHORIZED, checking.gate)
        assertTrue(checking.tabsVisible)
    }

    @Test
    fun nouveau_test_depuis_la_garde_repasse_en_verification() {
        val locked = reduce(NavState(), NavAction.CheckResult(AuthGate.UNAUTHORIZED))
        val checking = reduce(locked, NavAction.CheckStarted)
        assertEquals(AuthGate.CHECKING, checking.gate)
        assertTrue("les Réglages restent affichés", checking.showSettings)
    }

    @Test
    fun onglet_inconnu_retombe_sur_la_galerie() {
        assertEquals(AppTab.GALLERY, AppTab.fromKey(null))
        assertEquals(AppTab.GALLERY, AppTab.fromKey(""))
        assertEquals(AppTab.GALLERY, AppTab.fromKey("inconnu"))
        assertEquals(AppTab.MONITOR, AppTab.fromKey("monitor"))
    }
}
