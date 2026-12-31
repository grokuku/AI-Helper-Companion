package com.aih.companion

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import com.aih.companion.core.AppGraph
import com.aih.companion.nav.AppNav
import com.aih.companion.ui.AihTheme
import com.aih.companion.ui.AihZones

/**
 * Point d'entrée : thème Material 3 (l'un des 6 thèmes choisis dans les
 * Réglages — Minuit / Ardoise / Carbone, sombre ou clair ; défaut Minuit
 * sombre) puis la navigation applicative (garde d'entrée, Réglages, 4 onglets).
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = AppGraph(applicationContext)
        setContent {
            val theme by app.themeState.theme.collectAsState()
            AihTheme(theme) {
                // Les barres système suivent le thème choisi (voir SystemBarsEffect).
                SystemBarsEffect(zones = theme.zones, dark = theme.isDark)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppNav(app)
                }
            }
        }
    }
}

/**
 * Aligne les barres système (statut + navigation) sur le thème courant :
 * couleur = fond des barres ([AihZones.bars]) et icônes claires/sombres selon
 * `isDark`.
 *
 * Depuis Android 15 (targetSdk 36) l'app est dessinée bord à bord : les
 * `Surface` des barres de l'app s'étendent derrière les barres système
 * (`statusBarsPadding()` / `navigationBarsPadding()` À L'INTÉRIEUR de la
 * Surface), donc la couleur visible est déjà celle du thème — les
 * `statusBarColor` / `navigationBarColor` ci-dessous couvrent les versions
 * antérieures, où la barre système est peinte par la fenêtre.
 */
@Composable
private fun SystemBarsEffect(zones: AihZones, dark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val window = (view.context as? ComponentActivity)?.window ?: return
    SideEffect {
        @Suppress("DEPRECATION")
        window.statusBarColor = zones.bars.toArgb()
        @Suppress("DEPRECATION")
        window.navigationBarColor = zones.bars.toArgb()
        val controller = WindowInsetsControllerCompat(window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
}
