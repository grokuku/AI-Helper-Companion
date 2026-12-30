package com.aih.companion.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aih.companion.BuildConfig
import com.aih.companion.core.prefs.AppSettings
import com.aih.companion.core.prefs.TransportMode
import com.aih.companion.nav.SessionUiState

/**
 * Écran Réglages : URL AI-Helper + clé API (masquée), mode de transport,
 * URL ComfyUI directe (visible seulement en DIRECT/AUTO), preset chat, bouton
 * « Tester » (health puis auth/me) et compte connecté.
 *
 * @param locked vrai quand l'accès n'est pas autorisé : onglets masqués, aucun
 *               retour possible (l'écran EST la garde d'entrée).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    session: SessionUiState,
    locked: Boolean,
    onTest: (AppSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var comfyUrl by remember(settings.comfyUrl) { mutableStateOf(settings.comfyUrl) }
    var mode by remember(settings.transportMode) { mutableStateOf(settings.transportMode) }
    var presetId by remember(settings.presetId) { mutableStateOf(settings.presetId) }
    var showKey by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Réglages") },
                navigationIcon = {
                    if (!locked) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Retour")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (locked) {
                Text(
                    text = "Connexion requise : renseignez l'URL du serveur AI-Helper et une clé API valide.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("URL AI-Helper") },
                placeholder = { Text("http://192.168.1.100:5000") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("Clé API") },
                placeholder = { Text("aih_…") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { showKey = !showKey }) {
                        Text(if (showKey) "Masquer" else "Afficher")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Transport", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TransportMode.values().forEach { candidate ->
                    FilterChip(
                        selected = mode == candidate,
                        onClick = { mode = candidate },
                        label = { Text(candidate.label) },
                    )
                }
            }

            if (mode != TransportMode.PROXY) {
                OutlinedTextField(
                    value = comfyUrl,
                    onValueChange = { comfyUrl = it },
                    label = { Text("URL ComfyUI directe") },
                    placeholder = { Text("http://192.168.1.100:8188") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(
                value = presetId,
                onValueChange = { presetId = it },
                label = { Text("Preset chat par défaut") },
                placeholder = { Text("identifiant du preset") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = {
                    // settings.copy conserve lastTab (les champs ne le portent pas).
                    onTest(
                        settings.copy(
                            baseUrl = baseUrl,
                            apiKey = apiKey,
                            comfyUrl = comfyUrl,
                            transportMode = mode,
                            presetId = presetId,
                        )
                    )
                },
                enabled = baseUrl.isNotBlank() && apiKey.isNotBlank() && !session.testing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Tester la connexion")
            }

            SessionResult(session)

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Version ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SessionResult(session: SessionUiState) {
    if (session.testing) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text("Test de la connexion…", style = MaterialTheme.typography.bodyMedium)
        }
    }

    val error = session.error
    if (error != null && !session.testing) {
        Text(
            text = error,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }

    val user = session.user
    if (user != null) {
        val account = if (user.username.isBlank()) {
            "Connecté : ${user.label}"
        } else {
            "Connecté : ${user.label} (@${user.username})"
        }
        Text(account, style = MaterialTheme.typography.bodyMedium)
        if (user.role.isNotBlank()) {
            Text(
                text = "Rôle : ${user.role}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val health = session.health
    if (health != null) {
        val parts = ArrayList<String>()
        parts.add(health.service.ifBlank { "AI-Helper" })
        if (health.build.isNotBlank()) parts.add(health.build)
        health.git?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        Text(
            text = "Backend : ${parts.joinToString(" · ")}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
