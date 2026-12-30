package com.aih.companion.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.aih.companion.ui.PlaceholderPanel

/** Onglet Chat — P2 : streaming NDJSON sur le client « stream » + historique serveur. */
@Composable
fun ChatScreen(modifier: Modifier = Modifier) {
    PlaceholderPanel(
        title = "Chat",
        subtitle = "À venir (P2) : streaming NDJSON via /api/keywords/llm-process/stream et historique de discussion.",
        modifier = modifier,
    )
}
