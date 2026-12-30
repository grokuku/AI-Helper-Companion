package com.aih.companion.feature.draw

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.aih.companion.BuildConfig
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * Onglet Dessin (P3) : dessiner sur le téléphone avec l'application.
 *
 * La node ComfyUI « AIH Phone Canvas » affiche un QR code dont l'URL pointe
 * vers sa page de dessin (relais AI-Helper `/api/comfy/draw/<jeton>` ou pack
 * `/aih/draw/<jeton>`). Cet écran :
 *
 *  1. laisse SCANNER le QR code (caméra, permission à l'exécution) ou COLLER
 *     le lien ; le lien est validé (http/https + chemin de dessin) ;
 *  2. ouvre la page de dessin dans une WebView intégrée (la page du pack fait
 *     tout : canvas tactile, pinceau, gomme, couleurs, épaisseur, import
 *     d'image, résolution, bouton « Envoyer » qui POSTe le PNG → la node se
 *     met à jour) ;
 *  3. gère les états : pas de lien, chargement, erreur réseau, page expirée
 *     (410), retour (historique WebView puis retour à la saisie) ;
 *  4. mémorise le dernier lien pour rouvrir vite.
 */
@Composable
fun DrawScreen(vm: DrawViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }

    // ── scan du QR code (zxing-android-embedded, ScanContract) ─────────────
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) vm.open(contents)
    }

    val launchScan: () -> Unit = {
        val options = ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Scannez le QR code de la node AIH Phone Canvas")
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

    // ── retour : historique de la WebView, sinon retour à la saisie ────────
    BackHandler(enabled = state.url != null) {
        val view = webView
        if (state.webVisible && view != null && view.canGoBack()) {
            view.goBack()
        } else {
            vm.closePage()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (state.webVisible && state.url != null) {
            val url = state.url!!
            key(url) {
                DrawWebView(
                    url = url,
                    onPageLoaded = { vm.pageLoaded() },
                    onHttpError = { code, reason ->
                        if (code == 410) vm.pageExpired() else vm.pageHttpError(code, reason)
                    },
                    onNetworkError = { vm.pageNetworkError() },
                    onCreated = { webView = it },
                )
            }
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

        // Voile de chargement : la WebView reste montée dessous pour ne pas
        // perdre la page (le canvas) au passage LOADING → READY.
        if (state.webVisible && state.status == DrawStatus.LOADING) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = "Chargement de la page de dessin…",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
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
            text = "Sur la node « AIH Phone Canvas », affiche le QR code puis scanne-le : " +
                "la page de dessin s'ouvre dans l'application.",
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

        // Échec d'ouverture d'un lien pourtant valide : réessayer / quitter.
        if (state.status == DrawStatus.ERROR && state.url != null) {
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
                text = "Le jeton d'un dessin est à usage unique : un lien déjà envoyé ou trop " +
                    "ancien répond « expiré ».",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** En-tête par lequel le relais AI-Helper dit POURQUOI il refuse la page. */
private const val REASON_HEADER = "X-AIH-Reason"

/**
 * Motif machine d'une réponse HTTP en erreur (en-tête [REASON_HEADER]), ou
 * `null` s'il est absent (portail de connexion, proxy, pack en direct…).
 * La comparaison de nom est insensible à la casse (Android peut normaliser).
 */
private fun errorReason(errorResponse: WebResourceResponse): String? = try {
    errorResponse.responseHeaders
        ?.entries
        ?.firstOrNull { it.key.equals(REASON_HEADER, ignoreCase = true) }
        ?.value
        ?.takeIf { it.isNotBlank() }
} catch (e: Exception) {
    null
}

/**
 * WebView de la page de dessin : JavaScript + DOM storage, import d'image
 * (`<input type="file">` → sélecteur d'images), erreurs HTTP/réseau remontées
 * à l'écran, destruction propre à la sortie.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DrawWebView(
    url: String,
    onPageLoaded: () -> Unit,
    onHttpError: (Int, String?) -> Unit,
    onNetworkError: () -> Unit,
    onCreated: (WebView) -> Unit,
    modifier: Modifier = Modifier,
) {
    var current by remember { mutableStateOf<WebView?>(null) }
    val pendingFileCallback = remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val fileChooser = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFileCallback.value
        pendingFileCallback.value = null
        if (callback != null) {
            val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
            callback.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val view = current
            current = null
            if (view != null) {
                pendingFileCallback.value?.onReceiveValue(null)
                pendingFileCallback.value = null
                (view.parent as? ViewGroup)?.removeView(view)
                view.stopLoading()
                view.destroy()
            }
        }
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.parseColor("#002B36"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.setSupportZoom(false)
                settings.builtInZoomControls = false
                settings.displayZoomControls = false
                if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean {
                        // La page de dessin ne sort jamais du http(s) : tout autre
                        // schéma (intent:, javascript:, file:) est bloqué.
                        val scheme = request.url.scheme?.lowercase()
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageFinished(view: WebView, pageUrl: String) {
                        onPageLoaded()
                    }

                    override fun onReceivedHttpError(
                        view: WebView,
                        request: WebResourceRequest,
                        errorResponse: WebResourceResponse,
                    ) {
                        // Seule la page principale compte (pas les sous-ressources).
                        if (!request.isForMainFrame) return
                        onHttpError(errorResponse.statusCode, errorReason(errorResponse))
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (request.isForMainFrame) onNetworkError()
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onShowFileChooser(
                        webView: WebView?,
                        filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?,
                    ): Boolean {
                        val callback = filePathCallback ?: return false
                        // Un sélecteur déjà en cours ne doit pas rester bloqué.
                        pendingFileCallback.value?.onReceiveValue(null)
                        pendingFileCallback.value = callback
                        return try {
                            val intent = Intent(Intent.ACTION_GET_CONTENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("image/*")
                            fileChooser.launch(intent)
                            true
                        } catch (e: Exception) {
                            pendingFileCallback.value = null
                            callback.onReceiveValue(null)
                            false
                        }
                    }
                }

                current = this
                onCreated(this)
                loadUrl(url)
            }
        },
    )
}
