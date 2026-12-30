package com.aih.companion.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aih.companion.BuildConfig
import com.aih.companion.core.prefs.AppSettings
import com.aih.companion.core.prefs.TransportMode
import com.aih.companion.feature.draw.DirectBaseResult
import com.aih.companion.feature.draw.DrawResolver
import com.aih.companion.nav.SessionUiState
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * Écran Réglages : URL AI-Helper + clé API (masquée), mode de transport,
 * URL ComfyUI directe (visible seulement en DIRECT/AUTO), preset chat, bouton
 * « Tester », bouton « Connecter par QR » (scan du QR d'appairage : URL + jeton
 * pré-remplis puis vérifiés par `GET /api/auth/me`) et compte connecté.
 *
 * Une section « Dessin » porte les réglages du mode DIRECT de l'onglet Dessin :
 * l'adresse du pack ComfyUI sur le réseau local (saisie par l'utilisateur, aucune
 * découverte LAN) et la case « Préférer le direct sur le réseau local ».
 *
 * @param locked vrai quand l'accès n'est pas autorisé : onglets masqués, aucun
 *               retour possible (l'écran EST la garde d'entrée).
 * @param pair état de l'appairage par QR code.
 * @param onPreferDirectChange case « Préférer le direct » (enregistrée aussitôt).
 * @param onDrawDirectUrlChange adresse du pack ComfyUI local (enregistrée à la frappe).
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
    pair: PairState = PairState(),
    onPairScan: (String) -> Unit = {},
    onPairCancelled: () -> Unit = {},
    onPairCameraDenied: () -> Unit = {},
    onPairScannerUnavailable: () -> Unit = {},
    onPreferDirectChange: (Boolean) -> Unit = {},
    onDrawDirectUrlChange: (String) -> Unit = {},
) {
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var comfyUrl by remember(settings.comfyUrl) { mutableStateOf(settings.comfyUrl) }
    var mode by remember(settings.transportMode) { mutableStateOf(settings.transportMode) }
    var presetId by remember(settings.presetId) { mutableStateOf(settings.presetId) }
    var showKey by remember { mutableStateOf(false) }

    val context = LocalContext.current

    // ── scan du QR d'appairage (même scanner zxing que l'onglet Dessin) ────
    val pairScanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            // Retour / annulation depuis la capture : aucun message d'erreur.
            onPairCancelled()
        } else {
            onPairScan(contents)
        }
    }

    val launchPairScan: () -> Unit = {
        val options = ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Scannez le QR d'appairage affiché dans AI-Helper")
            .setBeepEnabled(false)
            .setOrientationLocked(false)
        try {
            pairScanLauncher.launch(options)
        } catch (e: Exception) {
            // CaptureActivity indisponible : la saisie manuelle reste possible.
            onPairScannerUnavailable()
        }
    }

    val pairPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchPairScan() else onPairCameraDenied()
    }

    val requestPairScan: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) launchPairScan() else pairPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // Pré-remplissage des champs dès qu'un QR valide est scanné : les
    // préférences ne sont écrites qu'après vérification du jeton.
    LaunchedEffect(pair.draft) {
        val draft = pair.draft ?: return@LaunchedEffect
        baseUrl = draft.baseUrl
        apiKey = draft.token
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Réglages") },
                navigationIcon = {
                    if (!locked) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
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

            DrawDirectSettings(
                preferDirect = settings.preferDirect,
                drawDirectUrl = settings.drawDirectUrl,
                onPreferDirectChange = onPreferDirectChange,
                onDrawDirectUrlChange = onDrawDirectUrlChange,
            )

            OutlinedButton(
                onClick = requestPairScan,
                enabled = !pair.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                Text("Connecter par QR", modifier = Modifier.padding(start = 8.dp))
            }

            PairResult(pair)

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

/**
 * Réglages du mode DIRECT de l'onglet Dessin.
 *
 * L'app ne fait AUCUNE découverte réseau : c'est l'utilisateur qui saisit
 * l'adresse de son pack ComfyUI sur son réseau local (ex. `http://192.168.1.20:8188`).
 * Au moment d'ouvrir un lien de dessin, l'app sonde
 * `GET {adresse}/aih/draw-session/<jeton>` (≤ 1,2 s) : 200 → direct, sinon relais.
 * Les deux réglages sont enregistrés AU FIL DE LA SAISIE (pas de bouton
 * « Enregistrer » à côté) et relus par l'onglet Dessin à chaque ouverture.
 */
@Composable
private fun DrawDirectSettings(
    preferDirect: Boolean,
    drawDirectUrl: String,
    onPreferDirectChange: (Boolean) -> Unit,
    onDrawDirectUrlChange: (String) -> Unit,
) {
    // État local : l'adresse est gardée TELLE QUE saisie (la normalisation est
    // faite à la résolution) pour ne pas effacer un « / » en cours de frappe.
    var url by remember(drawDirectUrl) { mutableStateOf(drawDirectUrl) }
    val check = DrawResolver.parseBase(url)

    Text("Dessin", style = MaterialTheme.typography.titleSmall)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = preferDirect,
            onCheckedChange = { onPreferDirectChange(it) },
        )
        Text(
            text = "Préférer le direct sur le réseau local",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 4.dp),
        )
    }

    OutlinedTextField(
        value = url,
        onValueChange = {
            url = it
            onDrawDirectUrlChange(it)
        },
        label = { Text("Adresse de mon ComfyUI sur le réseau local") },
        placeholder = { Text("http://192.168.1.20:8188") },
        singleLine = true,
        isError = check is DirectBaseResult.Invalid,
        supportingText = {
            val hint = when (check) {
                is DirectBaseResult.Invalid -> check.message
                is DirectBaseResult.Blank ->
                    "Vide : l'app passe par le relais AI-Helper (ou le tunnel)."
                is DirectBaseResult.Ok ->
                    "Sonde : GET ${check.baseUrl}/aih/draw-session/<jeton> (≤ 1,2 s)."
            }
            Text(hint, style = MaterialTheme.typography.bodySmall)
        },
        modifier = Modifier.fillMaxWidth(),
    )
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

/**
 * Retour de l'appairage par QR code : vérification en cours, erreur claire
 * (QR refusé, 401, serveur injoignable, caméra) ou succès « Connecté à <hôte> ».
 */
@Composable
private fun PairResult(pair: PairState) {
    if (pair.busy) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                text = "Vérification du QR d'appairage…",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    pair.error?.let { message ->
        if (!pair.busy) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    pair.success?.let { message ->
        Text(text = message, style = MaterialTheme.typography.bodyMedium)
        val name = pair.draft?.name
        if (!name.isNullOrBlank()) {
            Text(
                text = "Serveur : $name",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
