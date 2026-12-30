package com.aih.companion.nav

import com.aih.companion.core.net.AppNet
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Réglages du mode DIRECT de l'onglet Dessin dans les Réglages : ils sont
 * enregistrés AU FIL DE LA SAISIE (aucun bouton « Enregistrer » à côté) et
 * l'état `settings` des Réglages suit immédiatement.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelDrawPrefsTest {

    @After
    fun tearDown() {
        AppNet.setApiKey("")
        Dispatchers.resetMain()
    }

    /** View model non configuré : aucun appel réseau au démarrage. */
    private fun viewModel(store: InMemoryKeyValueStore): AppViewModel =
        AppViewModel(AppPrefs(store), AppNet.testClient())

    @Test
    fun la_case_preferer_le_direct_est_enregistree_aussitot() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)
        assertTrue("défaut ON", vm.settings.value.preferDirect)

        vm.setPreferDirect(false)
        assertFalse(vm.settings.value.preferDirect)
        assertFalse("persisté", prefs.getPreferDirect())

        vm.setPreferDirect(true)
        assertTrue(prefs.getPreferDirect())
        assertTrue(vm.settings.value.preferDirect)
    }

    @Test
    fun l_adresse_du_pack_est_enregistree_a_chaque_frappe() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)

        vm.setDrawDirectUrl("http://192.168.1.20:8188")
        assertEquals("http://192.168.1.20:8188", prefs.getDrawDirectUrl())
        assertEquals("http://192.168.1.20:8188", vm.settings.value.drawDirectUrl)

        // Saisie incomplète (l'utilisateur tape encore) : gardée telle quelle,
        // c'est la RÉSOLUTION qui refuse une adresse invalide, pas la frappe.
        vm.setDrawDirectUrl("http://192.168.1.20:81")
        assertEquals("http://192.168.1.20:81", vm.settings.value.drawDirectUrl)

        vm.setDrawDirectUrl("   ")
        assertEquals("", prefs.getDrawDirectUrl())
        assertEquals("", vm.settings.value.drawDirectUrl)
    }

    @Test
    fun enregistrer_les_reglages_ne_perd_pas_les_reglages_du_dessin() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)
        vm.setPreferDirect(false)
        vm.setDrawDirectUrl("http://192.168.1.20:8188")

        // Le bouton « Tester la connexion » réécrit tout le snapshot.
        prefs.write(vm.settings.value.copy(baseUrl = "http://192.168.1.100:5000", apiKey = "k"))
        assertEquals("http://192.168.1.20:8188", prefs.getDrawDirectUrl())
        assertFalse(prefs.getPreferDirect())
    }
}
