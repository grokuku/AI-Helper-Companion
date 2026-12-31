package com.aih.companion.feature.draw

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aih.companion.ui.LocalAihTheme
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay

/**
 * Délai maximal laissé au chargement de la session de dessin (ms).
 *
 * Une session peut rester « en chargement » sans jamais répondre (moteur
 * bloqué, réseau à moitié ouvert) : au-delà de ce délai on rend la main
 * (message + bouton Réessayer) plutôt que de laisser un écran vide.
 */
private const val DRAW_LOAD_TIMEOUT_MS = 30_000L

/**
 * Onglet Dessin (P3) : dessiner sur le téléphone avec l'application.
 *
 * La node ComfyUI « AIHImageCanvas » (bouton « Dessiner sur le téléphone »)
 * affiche un QR code dont l'URL porte le jeton de la session
 * (`/api/comfy/draw/<jeton>` en relais, `/aih/draw/<jeton>` en direct sur le
 * pack). Cet écran :
 *
 *  1. laisse SCANNER le QR code (caméra, permission à l'exécution) ou COLLER
 *     le lien ; le lien est validé (http/https + chemin de dessin) — le QR ne
 *     sert qu'à récupérer le JETON et l'adresse ;
 *  2. RÉSOUT le mode (direct sur le réseau local ou relais AI-Helper) ;
 *  3. ouvre l'écran de dessin NATIF ([DrawCanvasScreen], Compose) : canvas,
 *     gestes, outils, envoi du PNG par multipart ;
 *  4. gère les états : pas de lien, résolution, chargement de la session,
 *     erreur réseau / session expirée (410), retour à la saisie ;
 *  5. mémorise le dernier lien pour rouvrir vite.
 */
@Composable
fun DrawScreen(
    vm: DrawViewModel,
    canvasVm: DrawCanvasViewModel,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current

    // ── scan du QR code (zxing-android-embedded, ScanContract) ─────────────
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) vm.open(contents)
    }

    val launchScan: () -> Unit = {
        val options = ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Scannez le QR code de la node AIHImageCanvas")
            .setBeepEnabled(false)
            .setOrientationLocked(false)
        try {
            scanLauncher.launch(options)
        } catch (e: Exception) {
            // CaptureActivity indisponible (AAR amputé, appareil exotique) :
            // on ne laisse pas l'utilisateur bloqué, la saisie du lien reste là.
            vm.scanUnavailable()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchScan() else vm.scanUnavailable()
    }

    val requestScan: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) launchScan() else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // ── chien de garde du chargement de la session ─────────────────────────
    // Une session muette laisserait l'utilisateur devant un canvas vide : si le
    // chargement ne s'achève pas dans le délai, on rend la main (message +
    // Réessayer). L'effet est annulé dès que le statut change.
    LaunchedEffect(state.url, state.status) {
        if (state.url != null && state.status == DrawStatus.LOADING) {
            delay(DRAW_LOAD_TIMEOUT_MS)
            vm.pageTimeout()
        }
    }

    // ── retour : on quitte le dessin pour revenir à la saisie du lien ──────
    BackHandler(enabled = state.url != null || state.resolving) { vm.closePage() }

    Box(modifier = modifier.fillMaxSize()) {
        val url = state.url
        if (state.canvasVisible && url != null) {
            key(url) {
                DrawCanvasScreen(
                    url = url,
                    vm = canvasVm,
                    onSessionReady = { vm.pageLoaded() },
                    onHttpError = { code, reason, detail ->
                        if (code == 410) vm.pageExpired() else vm.pageHttpError(code, reason, detail)
                    },
                    onNetworkError = { detail -> vm.pageNetworkError(detail) },
                )
            }
            // Message discret de RÉSOLUTION (bascule direct ↔ relais, adresse
            // du pack invalide) : il doit rester visible sous le canvas, sinon
            // l'utilisateur ne sait ni que le direct a échoué ni pourquoi.
            val notice = state.notice
            if (notice != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp),
                    color = LocalAihTheme.current.zones.card,
                    tonalElevation = 0.dp,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, LocalAihTheme.current.zones.divider),
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        } else if (state.resolving) {
            // Résolution en cours (sonde du pack local, ≤ ~2,5 s).
            DrawResolvingVeil()
        } else {
            DrawLinkEntry(
                state = state,
                onScan = requestScan,
                onDraftChange = { vm.onDraftChanged(it) },
                onOpen = { raw -> vm.open(raw) },
                onRetry = { vm.retry() },
                onClosePage = { vm.closePage() },
            )
        }
    }
}

/** Voile affiché pendant la résolution (sonde du pack local). */
@Composable
private fun DrawResolvingVeil(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxSize(), color = LocalAihTheme.current.zones.content) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Text(
                text = "Connexion au pack de dessin…",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

/** Écran de saisie du lien (scan du QR code / collage) et d'erreur. */
@Composable
private fun DrawLinkEntry(
    state: DrawState,
    onScan: () -> Unit,
    onDraftChange: (String) -> Unit,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit,
    onClosePage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Dessin",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "Sur la node « AIHImageCanvas », clique sur « Dessiner sur le téléphone » " +
                "puis scanne le QR code : le canvas de dessin s'ouvre directement dans " +
                "l'application, sur l'image courante de la node.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        // Message d'erreur (lien refusé, 410, réseau, caméra indisponible).
        val message = state.message
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Contexte de la résolution (bascule direct → relais, adresse du pack
        // refusée) : sans lui, un échec du relais cache que le DIRECT a échoué
        // avant.
        val notice = state.notice
        if (notice != null && message != null) {
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Échec d'ouverture (lien pourtant valide) OU résolution sans cible
        // ouvrable (mode « Direct ComfyUI » : adresse manquante/invalide ou pack
        // injoignable) : réessayer / quitter.
        if (state.status == DrawStatus.ERROR && (state.url != null || state.relayUrl != null)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = onRetry) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Réessayer", modifier = Modifier.padding(start = 8.dp))
                }
                TextButton(onClick = onClosePage) { Text("Saisir un autre lien") }
            }
        }

        Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Scanner le QR code", modifier = Modifier.padding(start = 8.dp))
        }

        OutlinedTextField(
            value = state.pasted,
            onValueChange = onDraftChange,
            label = { Text("ou coller le lien") },
            placeholder = { Text("http://192.168.1.100:5000/api/comfy/draw/<jeton>") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onOpen(state.pasted) },
            enabled = state.pasted.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Ouvrir ce lien")
        }

        val lastUrl = state.lastUrl
        if (lastUrl != null) {
            OutlinedButton(
                onClick = { onOpen(lastUrl) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Rouvrir le dernier lien\n$lastUrl",
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "Le lien reste valable tant que la node « AIHImageCanvas » est ouverte : " +
                    "tu peux envoyer plusieurs dessins de suite.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
