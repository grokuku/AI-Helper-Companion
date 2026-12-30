package com.aih.companion.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aih.companion.core.AppGraph
import com.aih.companion.core.net.AppNet
import com.aih.companion.core.net.errorText
import com.aih.companion.feature.chat.ChatScreen
import com.aih.companion.feature.chat.ChatViewModel
import com.aih.companion.feature.draw.DrawCanvasViewModel
import com.aih.companion.feature.draw.DrawScreen
import com.aih.companion.feature.draw.DrawViewModel
import com.aih.companion.feature.gallery.GalleryScreen
import com.aih.companion.feature.gallery.GalleryViewModel
import com.aih.companion.feature.gallery.PhotoViewerScreen
import com.aih.companion.feature.gallery.ShareHelper
import com.aih.companion.feature.monitor.MonitorScreen
import com.aih.companion.feature.monitor.MonitorViewModel
import com.aih.companion.feature.settings.SettingsScreen
import kotlinx.coroutines.launch

/**
 * Racine de l'interface : garde d'entrée → Réglages → onglets.
 *
 * Navigation par ÉTAT (pas de navigation-compose : Compose 1.5.0 est figé et
 * 4 onglets + un engrenage n'ont besoin ni de routes ni de deep links).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNav(app: AppGraph, modifier: Modifier = Modifier) {
    val appVm: AppViewModel = remember { AppViewModel(app.prefs, AppNet.normal) }
    val galleryVm: GalleryViewModel = remember { GalleryViewModel(app.galleryRepository()) }
    val drawProbe = remember { app.drawProbe() }
    val drawVm: DrawViewModel = remember {
        DrawViewModel(
            prefs = app.prefs,
            probe = { url, timeoutMs -> drawProbe.probe(url, timeoutMs) },
        )
    }
    // Canvas de dessin NATIF (aucune WebView) : état conservé entre les onglets.
    val drawCanvasVm: DrawCanvasViewModel = remember { DrawCanvasViewModel(app.drawCanvasApi()) }
    val chatVm: ChatViewModel = remember { ChatViewModel(app.chatRepository(), app.prefs) }
    val monitorVm: MonitorViewModel = remember { MonitorViewModel(app.monitorRepository()) }

    val nav by appVm.nav.collectAsState()
    val settings by appVm.settings.collectAsState()
    val session by appVm.session.collectAsState()
    val pair by appVm.pair.collectAsState()
    val viewer by galleryVm.viewer.collectAsState()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shareBusy by remember { mutableStateOf(false) }
    var shareMessage by remember { mutableStateOf<String?>(null) }

    // 1) Vérification en cours : ni onglets ni Réglages.
    if (nav.busy && !nav.showSettings) {
        LoadingGate(modifier)
        return
    }

    // 2) Écran de garde (config absente, 401, serveur injoignable) ou Réglages.
    if (nav.showSettings || nav.settingsLocked) {
        // Retour Android : les Réglages ouverts depuis l'engrenage sont une
        // surcouche plein écran, le retour revient aux onglets. Une garde
        // verrouillée (accès refusé) n'a pas d'échappatoire : rien à fermer.
        BackHandler(enabled = nav.gate == AuthGate.AUTHORIZED) { appVm.closeSettings() }
        SettingsScreen(
            settings = settings,
            session = session,
            locked = nav.settingsLocked,
            onTest = { draft -> appVm.saveAndTest(draft) },
            onClose = { appVm.closeSettings() },
            modifier = modifier,
            pair = pair,
            onPairScan = { raw -> appVm.onPairScanned(raw) },
            onPairCancelled = { appVm.onPairCancelled() },
            onPairCameraDenied = { appVm.onPairCameraDenied() },
            onPairScannerUnavailable = { appVm.onPairScannerUnavailable() },
            onPreferDirectChange = { enabled -> appVm.setPreferDirect(enabled) },
            onDrawDirectUrlChange = { url -> appVm.setDrawDirectUrl(url) },
        )
        return
    }

    // 3) Visionneuse plein écran (remplace onglets et barres).
    val selected = viewer
    if (selected != null) {
        PhotoViewerScreen(
            item = selected,
            baseUrl = settings.baseUrl,
            busy = shareBusy,
            message = shareMessage,
            onClose = {
                shareMessage = null
                galleryVm.closeViewer()
            },
            onToggleFavorite = { galleryVm.toggleFavorite(selected) },
            onTrash = { galleryVm.trash(selected) },
            onRestore = { galleryVm.restore(selected) },
            onShare = {
                if (!shareBusy) {
                    shareBusy = true
                    shareMessage = null
                    scope.launch {
                        val result = ShareHelper.shareItem(
                            context = context,
                            repo = app.galleryRepository(),
                            item = selected,
                        )
                        shareBusy = false
                        if (!result.isOk) shareMessage = result.errorText()
                    }
                }
            },
            modifier = modifier,
        )
        return
    }

    // 4) Application : 4 onglets + engrenage Réglages.
    // Monitoring : la boucle de sondage démarre à l'entrée dans l'application et
    // suit la visibilité de l'onglet (2 s affiché, 10 s sinon) + le cycle de vie
    // (arrêt complet en arrière-plan).
    LaunchedEffect(Unit) { monitorVm.start() }
    LaunchedEffect(nav.tab) { monitorVm.setVisible(nav.tab == AppTab.MONITOR) }
    ForegroundEffect(monitorVm)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(nav.tab.label) },
                actions = {
                    IconButton(onClick = { appVm.openSettings() }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Réglages")
                    }
                },
            )
        },
        bottomBar = {
            if (nav.tabsVisible) {
                NavigationBar {
                    AppTab.values().forEach { tab ->
                        NavigationBarItem(
                            selected = nav.tab == tab,
                            onClick = { appVm.selectTab(tab) },
                            icon = { Icon(tabIcon(tab), contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (nav.tab) {
                AppTab.GALLERY -> GalleryScreen(vm = galleryVm, baseUrl = settings.baseUrl)
                AppTab.CHAT -> ChatScreen(vm = chatVm)
                AppTab.DRAW -> DrawScreen(vm = drawVm, canvasVm = drawCanvasVm)
                AppTab.MONITOR -> MonitorScreen(vm = monitorVm)
            }
        }
    }
}

@Composable
private fun LoadingGate(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(
                text = "Connexion au serveur…",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

private fun tabIcon(tab: AppTab): ImageVector = when (tab) {
    AppTab.GALLERY -> Icons.Filled.PhotoLibrary
    AppTab.CHAT -> Icons.AutoMirrored.Filled.Chat
    AppTab.DRAW -> Icons.Filled.Brush
    AppTab.MONITOR -> Icons.Filled.Speed
}

/**
 * Transmet l'état « app au premier plan » au monitoring : ON_START → sondage
 * autorisé, ON_STOP → sondage arrêté (aucune requête en arrière-plan).
 */
@Composable
private fun ForegroundEffect(monitorVm: MonitorViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, monitorVm) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> monitorVm.setForeground(true)
                Lifecycle.Event.ON_STOP -> monitorVm.setForeground(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        monitorVm.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose { lifecycle.removeObserver(observer) }
    }
}
