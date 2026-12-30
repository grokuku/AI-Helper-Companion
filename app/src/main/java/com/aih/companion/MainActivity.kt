package com.aih.companion

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.aih.companion.core.AppGraph
import com.aih.companion.nav.AppNav
import com.aih.companion.ui.AihTheme

/**
 * Point d'entrée : thème Material 3 (palette Solarized dark) puis la navigation
 * applicative (garde d'entrée, Réglages, 4 onglets).
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = AppGraph(applicationContext)
        setContent {
            AihTheme {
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
