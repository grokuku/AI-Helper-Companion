package com.aih.companion.nav

import com.aih.companion.core.net.AppNet
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import com.aih.companion.core.prefs.TransportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Réglages qui pilotent l'onglet Dessin : le mode de transport et l'UNIQUE
 * adresse du pack ComfyUI (« URL ComfyUI directe »). Ils sont enregistrés AU FIL
 * DE LA SAISIE (aucun bouton « Enregistrer » à côté) et l'état `settings` des
 * Réglages suit immédiatement — sans ça, choisir « Direct ComfyUI » ou saisir
 * l'adresse n'avait aucun effet tant que « Tester la connexion » n'était pas
 * pressé.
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
    fun le_mode_de_transport_est_enregistre_aussitot() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)
        assertEquals("défaut AUTO", TransportMode.AUTO, vm.settings.value.transportMode)

        vm.setTransportMode(TransportMode.DIRECT)
        assertEquals(TransportMode.DIRECT, vm.settings.value.transportMode)
        assertEquals("persisté", TransportMode.DIRECT, prefs.getTransportMode())

        vm.setTransportMode(TransportMode.PROXY)
        assertEquals(TransportMode.PROXY, prefs.getTransportMode())
        assertEquals(TransportMode.PROXY, vm.settings.value.transportMode)
    }

    @Test
    fun changer_de_mode_efface_le_direct_connu_KO() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)
        prefs.setDirectKoUntil(1_000_000L)

        vm.setTransportMode(TransportMode.DIRECT)
        assertEquals(
            "un nouveau mode ne doit pas rester court-circuité par un vieux KO",
            0L,
            prefs.getDirectKoUntil(),
        )
    }

    @Test
    fun l_adresse_du_pack_est_enregistree_a_chaque_frappe() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)

        vm.setComfyUrl("http://10.10.0.5:9001")
        assertEquals("http://10.10.0.5:9001", prefs.getComfyUrl())
        assertEquals("http://10.10.0.5:9001", vm.settings.value.comfyUrl)

        // Saisie incomplète (l'utilisateur tape encore) : gardée telle quelle,
        // c'est la RÉSOLUTION qui refuse une adresse invalide, pas la frappe.
        vm.setComfyUrl("http://10.10.0.5:90")
        assertEquals("http://10.10.0.5:90", vm.settings.value.comfyUrl)

        vm.setComfyUrl("   ")
        assertEquals("", prefs.getComfyUrl())
        assertEquals("", vm.settings.value.comfyUrl)
    }

    @Test
    fun une_nouvelle_adresse_efface_le_direct_connu_KO() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)
        prefs.setDirectKoUntil(1_000_000L)

        vm.setComfyUrl("http://10.10.0.5:9001")
        assertEquals(0L, prefs.getDirectKoUntil())
    }

    @Test
    fun enregistrer_les_reglages_ne_perd_pas_les_reglages_du_dessin() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val vm = viewModel(store)
        vm.setTransportMode(TransportMode.DIRECT)
        vm.setComfyUrl("http://10.10.0.5:9001")

        // Le bouton « Tester la connexion » réécrit tout le snapshot.
        prefs.write(vm.settings.value.copy(baseUrl = "http://192.168.1.100:5000", apiKey = "k"))
        assertEquals("http://10.10.0.5:9001", prefs.getComfyUrl())
        assertEquals(TransportMode.DIRECT, prefs.getTransportMode())
        assertTrue("la clé API n'est pas perdue", prefs.read().apiKey.isNotEmpty())
        assertFalse("l'adresse du pack reste celle du dessin", prefs.getComfyUrl().isEmpty())
    }
}
