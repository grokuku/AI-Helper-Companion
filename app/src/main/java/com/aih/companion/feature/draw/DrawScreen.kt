package com.aih.companion.feature.draw

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.aih.companion.ui.PlaceholderPanel

/** Onglet Dessin — P3 : saisie d'un prompt, envoi de la génération, suivi dans la galerie. */
@Composable
fun DrawScreen(modifier: Modifier = Modifier) {
    PlaceholderPanel(
        title = "Dessin",
        subtitle = "À venir (P3) : lancement d'une génération ComfyUI depuis le téléphone.",
        modifier = modifier,
    )
}
