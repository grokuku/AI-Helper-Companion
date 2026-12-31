package com.aih.companion.ui

import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Le thème APPLIQUÉ à la racine suit la préférence : [AppThemeState] lit
 * `app_theme` au démarrage, persiste chaque choix et rediffuse aussitôt.
 */
class AppThemeStateTest {

    @Test
    fun le_theme_par_defaut_est_minuit_sombre() {
        val state = AppThemeState(AppPrefs(InMemoryKeyValueStore()))
        assertEquals(AihTheme.MINUIT_DARK, state.theme.value)
    }

    @Test
    fun choisir_un_theme_l_applique_aussitot_et_le_persiste() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val state = AppThemeState(prefs)

        state.select(AihTheme.CARBONE_LIGHT)
        assertEquals("diffusé à la composition", AihTheme.CARBONE_LIGHT, state.theme.value)
        assertEquals("écrit dans les préférences", "carbone_light", store.getString(AppPrefs.KEY_THEME))
        assertEquals("relu des préférences", AihTheme.CARBONE_LIGHT, AppPrefs(store).getTheme())

        // Retour à un thème sombre : même mécanique.
        state.select(AihTheme.ARDOISE_DARK)
        assertEquals(AihTheme.ARDOISE_DARK, state.theme.value)
        assertEquals(AihTheme.ARDOISE_DARK, prefs.getTheme())
    }

    @Test
    fun le_theme_enregistre_est_repris_au_demarrage_suivant() {
        val store = InMemoryKeyValueStore()
        AppThemeState(AppPrefs(store)).select(AihTheme.ARDOISE_LIGHT)

        // Nouvelle instance (redémarrage de l'app) : même thème, sans le réécrire.
        val restarted = AppThemeState(AppPrefs(store))
        assertEquals(AihTheme.ARDOISE_LIGHT, restarted.theme.value)

        // Un identifiant inconnu laissé par une version antérieure → défaut.
        val bogus = AppThemeState(AppPrefs(InMemoryKeyValueStore(mapOf(AppPrefs.KEY_THEME to "solarized"))))
        assertEquals(AihTheme.DEFAULT, bogus.theme.value)
    }

    @Test
    fun reselectionner_le_theme_courant_ne_touche_a_rien() {
        val store = InMemoryKeyValueStore()
        val state = AppThemeState(AppPrefs(store))
        state.select(AihTheme.MINUIT_DARK)
        assertEquals("déjà le thème courant : rien n'est écrit", null, store.getString(AppPrefs.KEY_THEME))
    }

    @Test
    fun reload_relit_la_preference() {
        val store = InMemoryKeyValueStore()
        val prefs = AppPrefs(store)
        val state = AppThemeState(prefs)
        prefs.setTheme(AihTheme.CARBONE_DARK)
        assertEquals("pas encore relu", AihTheme.MINUIT_DARK, state.theme.value)
        state.reload()
        assertEquals(AihTheme.CARBONE_DARK, state.theme.value)
    }
}
