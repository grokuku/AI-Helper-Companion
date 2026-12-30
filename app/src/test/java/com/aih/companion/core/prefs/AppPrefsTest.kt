package com.aih.companion.core.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Préférences applicatives sur un magasin factice (aucune dépendance Android). */
class AppPrefsTest {

    private fun appPrefs(store: KeyValueStore = InMemoryKeyValueStore()) = AppPrefs(store)

    @Test
    fun valeurs_par_defaut_quand_rien_n_est_enregistre() {
        val settings = appPrefs().read()
        assertEquals("", settings.baseUrl)
        assertEquals("", settings.apiKey)
        assertEquals("", settings.comfyUrl)
        assertEquals(TransportMode.PROXY, settings.transportMode)
        assertEquals("", settings.presetId)
        assertEquals(AppPrefs.DEFAULT_TAB, settings.lastTab)
        assertFalse("configuration vide ⇒ non configuré", settings.configured)
        assertFalse("mode PROXY ⇒ champ ComfyUI masqué", settings.showComfyUrl)
    }

    @Test
    fun aller_retour_enregistrement() {
        val store = InMemoryKeyValueStore()
        val prefs = appPrefs(store)
        prefs.write(
            AppSettings(
                baseUrl = "http://192.168.1.100:5000",
                apiKey = "aih_abcdef",
                comfyUrl = "http://192.168.1.100:8188",
                transportMode = TransportMode.DIRECT,
                presetId = "preset-1",
                lastTab = "chat",
            )
        )

        val settings = prefs.read()
        assertEquals("http://192.168.1.100:5000", settings.baseUrl)
        assertEquals("aih_abcdef", settings.apiKey)
        assertEquals("http://192.168.1.100:8188", settings.comfyUrl)
        assertEquals(TransportMode.DIRECT, settings.transportMode)
        assertEquals("preset-1", settings.presetId)
        assertEquals("chat", settings.lastTab)
        assertTrue(settings.configured)
        assertTrue("mode DIRECT ⇒ champ ComfyUI visible", settings.showComfyUrl)
    }

    @Test
    fun normalisation_de_l_url_de_base_et_de_la_cle() {
        val store = InMemoryKeyValueStore()
        val prefs = appPrefs(store)
        prefs.write(AppSettings(baseUrl = "  http://host:5000///  ", apiKey = "  aih_key \n"))
        assertEquals("http://host:5000", store.getString(AppPrefs.KEY_BASE_URL))
        assertEquals("aih_key", store.getString(AppPrefs.KEY_API_KEY))
        assertEquals("http://host:5000", prefs.read().baseUrl)
    }

    @Test
    fun transport_inconnu_retombe_sur_proxy() {
        val store = InMemoryKeyValueStore(mapOf(AppPrefs.KEY_TRANSPORT to "N_IMPORTE_QUOI"))
        assertEquals(TransportMode.PROXY, appPrefs(store).read().transportMode)
    }

    @Test
    fun dernier_onglet_et_effacement() {
        val store = InMemoryKeyValueStore()
        val prefs = appPrefs(store)
        prefs.write(AppSettings(baseUrl = "http://host", apiKey = "k", lastTab = "gallery"))
        prefs.setLastTab("monitor")
        assertEquals("monitor", prefs.read().lastTab)

        prefs.clear()
        val cleared = prefs.read()
        assertEquals("", cleared.baseUrl)
        assertEquals("", cleared.apiKey)
        assertEquals(AppPrefs.DEFAULT_TAB, cleared.lastTab)
    }
}
