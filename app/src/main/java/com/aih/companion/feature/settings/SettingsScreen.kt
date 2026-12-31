package com.aih.companion.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.aih.companion.ui.AihTheme
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * Écran Réglages : URL AI-Helper + clé API (masquée), mode de transport,
 * URL ComfyUI directe (visible seulement en DIRECT/AUTO), preset chat, bouton
 * « Tester », bouton « Connecter par QR » (scan du QR d'appairage : URL + jeton
 * pré-remplis puis vérifiés par `GET /api/auth/me`) et compte connecté.
 *
 * Il n'y a qu'UN SEUL réglage d'adresse du pack ComfyUI dans toute l'app : le
 * champ « URL ComfyUI directe » du bloc Serveur/Transport (mode ≠ Proxy). La
 * section « Dessin » n'en est qu'un RAPPEL (lecture seule) : elle montre
 * l'adresse réellement utilisée par l'onglet Dessin et la sonde qui sera faite.
 *
 * @param locked vrai quand l'accès n'est pas autorisé : onglets masqués, aucun
 *               retour possible (l'écran EST la garde d'entrée).
 * @param pair état de l'appairage par QR code.
 * @param onTransportModeChange sélecteur « Transport » (enregistré aussitôt).
 * @param onComfyUrlChange adresse du pack ComfyUI (enregistrée à la frappe).
 * @param theme thème d'habillage courant (sélecteur « Thème »).
 * @param onThemeChange choix d'un des 6 thèmes (appliqué et enregistré aussitôt).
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
    onTransportModeChange: (TransportMode) -> Unit = {},
    onComfyUrlChange: (String) -> Unit = {},
    theme: AihTheme = AihTheme.DEFAULT,
    onThemeChange: (AihTheme) -> Unit = {},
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
                        onClick = {
                            mode = candidate
                            // Enregistré AUSSITÔT : le mode pilote l'onglet Dessin
                            // (sonde/direct/relais) sans bouton « Enregistrer ».
                            onTransportModeChange(candidate)
                        },
                        label = { Text(candidate.label) },
                    )
                }
            }
            Text(
                text = when (mode) {
                    TransportMode.PROXY ->
                        "Proxy AI-Helper : tout passe par le serveur AI-Helper (le pack n'est jamais contacté)."
                    TransportMode.AUTO ->
                        "Auto : sonde le pack sur le réseau local, sinon passage par le relais AI-Helper."
                    TransportMode.DIRECT ->
                        "Direct ComfyUI : le pack seulement, aucun repli sur le relais (erreur si injoignable)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (mode != TransportMode.PROXY) {
                OutlinedTextField(
                    value = comfyUrl,
                    onValueChange = {
                        comfyUrl = it
                        // Enregistré à la frappe : c'est l'adresse que lit l'onglet
                        // Dessin ET la sonde du mode direct — pas besoin d'appuyer
                        // sur « Tester la connexion » pour qu'elle prenne effet.
                        onComfyUrlChange(it)
                    },
                    label = { Text("URL ComfyUI directe") },
                    placeholder = { Text("http://10.10.0.5:9001") },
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
                transportMode = mode,
                comfyUrl = settings.comfyUrl,
            )

            ThemeSettings(theme = theme, onThemeChange = onThemeChange)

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
 * Rappel (LECTURE SEULE) de ce que fera l'onglet Dessin.
 *
 * L'adresse du pack est le SEUL réglage « URL ComfyUI directe » (bloc
 * Serveur/Transport ci-dessus) : la section Dessin n'a pas de deuxième champ —
 * elle montre l'adresse réellement utilisée et la sonde qui sera faite selon le
 * mode de transport :
 *
 *  - « Proxy AI-Helper » : l'adresse n'est jamais utilisée (relais seulement) ;
 *  - « Auto » : sonde `GET {adresse}/aih/draw-session/<jeton>` (≤ 1,2 s), repli sur
 *    le relais si le pack ne répond pas ;
 *  - « Direct ComfyUI » : le pack seulement — adresse injoignable = erreur
 *    franche, JAMAIS de repli sur le relais.
 *
 * L'app ne fait AUCUNE découverte réseau : c'est l'utilisateur qui saisit
 * l'adresse de son pack (ex. `http://10.10.0.5:9001`).
 */
@Composable
private fun DrawDirectSettings(
    transportMode: TransportMode,
    comfyUrl: String,
) {
    val check = DrawResolver.parseBase(comfyUrl)

    Text("Dessin", style = MaterialTheme.typography.titleSmall)

    Text(
        text = if (comfyUrl.isBlank()) {
            "Adresse du pack ComfyUI : non renseignée (champ « URL ComfyUI directe » ci-dessus)."
        } else {
            "Adresse du pack ComfyUI : $comfyUrl"
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = "Même réglage que « URL ComfyUI directe » ci-dessus : l'onglet Dessin lit cette adresse.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    val hint = when (check) {
        is DirectBaseResult.Invalid -> check.message
        is DirectBaseResult.Blank -> when (transportMode) {
            TransportMode.PROXY ->
                "Mode « Proxy AI-Helper » : le dessin passe par le relais (adresse inutilisée)."
            TransportMode.DIRECT ->
                "Mode « Direct ComfyUI » : renseigne cette adresse, sinon le dessin s'arrête sur une erreur."
            TransportMode.AUTO ->
                "Mode « Auto » : aucune tentative directe, le dessin passe par le relais."
        }
        is DirectBaseResult.Ok -> when (transportMode) {
            TransportMode.PROXY ->
                "Mode « Proxy AI-Helper » : cette adresse n'est pas utilisée."
            TransportMode.DIRECT ->
                "Sonde : GET ${check.baseUrl}/aih/draw-session/<jeton> (≤ 1,2 s) — " +
                    "injoignable ⇒ erreur, sans repli sur le relais."
            TransportMode.AUTO ->
                "Sonde : GET ${check.baseUrl}/aih/draw-session/<jeton> (≤ 1,2 s) — " +
                    "échec ⇒ repli sur le relais AI-Helper."
        }
    }
    Text(
        text = hint,
        style = MaterialTheme.typography.bodySmall,
        color = if (check is DirectBaseResult.Invalid) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

/**
 * Section « Thème » : les 6 thèmes (3 sombres groupés, 3 clairs groupés).
 *
 * Le choix s'applique TOUT DE SUITE (aucun bouton « Enregistrer ») et reste
 * mémorisé dans les préférences : la racine recompose avec le nouveau
 * `ColorScheme`, cette page comprise.
 *
 * Chaque ligne porte un APERÇU — 3 carrés (`background`, surface des barres,
 * `primary`) pris dans la palette du thème PROPOSÉ, pas dans celle du thème
 * courant.
 */
@Composable
private fun ThemeSettings(
    theme: AihTheme,
    onThemeChange: (AihTheme) -> Unit,
) {
    Text("Thème", style = MaterialTheme.typography.titleSmall)
    Text(
        text = "S'applique immédiatement et reste mémorisé. Le fond papier du canvas de " +
            "dessin (#E6D5BC) est un réglage du dessin : il ne change pas avec le thème.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ThemeGroup("Sombres", AihTheme.darkThemes, theme, onThemeChange)
    ThemeGroup("Clairs", AihTheme.lightThemes, theme, onThemeChange)
}

/** Groupe de thèmes (une même famille claire ou sombre), sélection unique. */
@Composable
private fun ThemeGroup(
    title: String,
    themes: List<AihTheme>,
    selected: AihTheme,
    onSelect: (AihTheme) -> Unit,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        themes.forEach { candidate ->
            ThemeRow(
                theme = candidate,
                selected = candidate == selected,
                onClick = { onSelect(candidate) },
            )
        }
    }
}

/** Une ligne du sélecteur : aperçu 3 carrés + nom + coche si c'est le thème actif. */
@Composable
private fun ThemeRow(
    theme: AihTheme,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            // Conteneur / bordure des contrôles du mockup : primaryContainer
            // quand le thème est actif, sinon surface + outlineVariant.
            .background(if (selected) cs.primaryContainer else cs.surfaceContainerLow)
            .border(
                width = 1.dp,
                color = if (selected) cs.primary else cs.outlineVariant,
                shape = MaterialTheme.shapes.medium,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = theme.fullLabel }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            theme.preview.forEach { color ->
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(color)
                        // Liseré : un carré clair reste visible sur une ligne sombre
                        // (et inversement) sans dénaturer la couleur d'origine.
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(4.dp)),
                )
            }
        }
        Text(
            text = theme.label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) cs.onPrimaryContainer else cs.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = cs.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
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
