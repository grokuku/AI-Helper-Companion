package com.aih.companion.ui

import com.aih.companion.core.prefs.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thème courant de l'application — source UNIQUE, lue à la fois par la racine
 * (`MainActivity` : `MaterialTheme` + barres système) et par les Réglages (le
 * sélecteur), ce qui rend le choix IMMÉDIAT : changer de thème recompose toute
 * l'application sans redémarrage.
 *
 * Persisté par [AppPrefs] (clé `app_theme`), relu au démarrage : l'identifiant
 * stocké inconnu retombe sur [AihTheme.DEFAULT].
 */
class AppThemeState(private val prefs: AppPrefs) {

    private val _theme = MutableStateFlow(prefs.getTheme())

    /** Thème à appliquer ; émet à chaque changement. */
    val theme: StateFlow<AihTheme> = _theme.asStateFlow()

    /**
     * Choisit un thème : enregistré tout de suite (aucun bouton « Enregistrer »
     * à côté du sélecteur) puis diffusé à la composition.
     */
    fun select(theme: AihTheme) {
        if (_theme.value == theme) return
        prefs.setTheme(theme)
        _theme.value = theme
    }

    /** Relit la préférence (le magasin a pu être modifié hors de ce porteur). */
    fun reload() {
        _theme.value = prefs.getTheme()
    }
}
