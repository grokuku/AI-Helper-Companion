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
        assertEquals(TransportMode.AUTO, settings.transportMode)
        assertEquals("", settings.presetId)
        assertEquals(AppPrefs.DEFAULT_TAB, settings.lastTab)
        assertFalse("configuration vide ⇒ non configuré", settings.configured)
        assertTrue("mode AUTO ⇒ champ ComfyUI visible", settings.showComfyUrl)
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
    fun transport_inconnu_retombe_sur_le_mode_par_defaut() {
        val store = InMemoryKeyValueStore(mapOf(AppPrefs.KEY_TRANSPORT to "N_IMPORTE_QUOI"))
        assertEquals(TransportMode.DEFAULT, appPrefs(store).read().transportMode)
        assertEquals(TransportMode.AUTO, TransportMode.DEFAULT)
    }

    // ── réglages du dessin : UNE seule adresse de pack, UN seul mode ────────

    @Test
    fun le_dessin_n_a_plus_d_adresse_a_lui() {
        val settings = appPrefs().read()
        assertEquals("l'adresse du pack est settings.comfyUrl", "", settings.comfyUrl)
        assertEquals("aucun KO mémorisé", 0L, appPrefs().getDirectKoUntil())
    }

    @Test
    fun l_adresse_du_pack_est_gardee_telle_que_saisie() {
        val store = InMemoryKeyValueStore()
        val prefs = appPrefs(store)
        prefs.setComfyUrl("  http://10.10.0.5:9001  ")
        assertEquals("http://10.10.0.5:9001", prefs.getComfyUrl())
        assertEquals("http://10.10.0.5:9001", store.getString(AppPrefs.KEY_COMFY_URL))
        assertEquals("http://10.10.0.5:9001", prefs.read().comfyUrl)

        // Effacer l'adresse retire la clé (aucune tentative directe).
        prefs.setComfyUrl("   ")
        assertEquals("", prefs.getComfyUrl())
        assertTrue(prefs.read().comfyUrl.isEmpty())
    }

    @Test
    fun l_ancienne_adresse_de_la_section_dessin_est_reprise_a_la_migration() {
        // Installation antérieure : l'adresse était dans KEY_DRAW_DIRECT_URL et le
        // bloc Serveur/Transport n'en avait pas. Au premier read(), elle devient
        // l'UNIQUE adresse du pack (et la clé ancienne disparaît).
        val store = InMemoryKeyValueStore(
            mapOf(AppPrefs.KEY_DRAW_DIRECT_URL to " http://10.10.0.5:9001/ ")
        )
        val prefs = appPrefs(store)
        assertEquals("http://10.10.0.5:9001", prefs.read().comfyUrl)
        assertEquals("http://10.10.0.5:9001", store.getString(AppPrefs.KEY_COMFY_URL))
        assertFalse(
            "migration unique : la clé ancienne est retirée",
            store.snapshot().containsKey(AppPrefs.KEY_DRAW_DIRECT_URL),
        )

        // La nouvelle adresse, si elle est renseignée, fait TOUJOURS foi.
        val both = InMemoryKeyValueStore(
            mapOf(
                AppPrefs.KEY_COMFY_URL to "http://10.10.0.7:9001",
                AppPrefs.KEY_DRAW_DIRECT_URL to "http://10.10.0.5:9001",
            )
        )
        assertEquals("http://10.10.0.7:9001", appPrefs(both).read().comfyUrl)
    }

    @Test
    fun l_ancienne_case_preferer_le_direct_devient_un_mode_de_transport() {
        // Cochée (ou absente) → AUTO (sonde puis relais), décochée → PROXY.
        val on = InMemoryKeyValueStore(mapOf(AppPrefs.KEY_PREFER_DIRECT to "1"))
        assertEquals(TransportMode.AUTO, appPrefs(on).read().transportMode)

        val off = InMemoryKeyValueStore(mapOf(AppPrefs.KEY_PREFER_DIRECT to "0"))
        assertEquals(TransportMode.PROXY, appPrefs(off).read().transportMode)

        // Un mode explicitement choisi fait toujours foi sur l'ancienne case.
        val explicit = InMemoryKeyValueStore(
            mapOf(
                AppPrefs.KEY_TRANSPORT to TransportMode.DIRECT.name,
                AppPrefs.KEY_PREFER_DIRECT to "0",
            )
        )
        assertEquals(TransportMode.DIRECT, appPrefs(explicit).read().transportMode)

        // Enregistrer un mode retire l'ancienne clé (plus qu'une source de migration).
        val store = InMemoryKeyValueStore(mapOf(AppPrefs.KEY_PREFER_DIRECT to "0"))
        appPrefs(store).setTransportMode(TransportMode.DIRECT)
        assertEquals("DIRECT", store.getString(AppPrefs.KEY_TRANSPORT))
        assertFalse(store.snapshot().containsKey(AppPrefs.KEY_PREFER_DIRECT))
    }

    @Test
    fun le_KO_du_direct_est_memorise_puis_efface_avec_les_reglages() {
        val store = InMemoryKeyValueStore()
        val prefs = appPrefs(store)
        prefs.setDirectKoUntil(1_000_000L)
        assertEquals(1_000_000L, prefs.getDirectKoUntil())
        prefs.setDirectKoUntil(0L)
        assertEquals(0L, prefs.getDirectKoUntil())
        assertFalse("échéance nulle ⇒ clé retirée", store.snapshot().containsKey(AppPrefs.KEY_DIRECT_KO_UNTIL))

        prefs.setComfyUrl("http://192.168.1.20:8188")
        prefs.setDirectKoUntil(42L)
        prefs.clear()
        assertEquals("", prefs.getComfyUrl())
        assertEquals(0L, prefs.getDirectKoUntil())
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
