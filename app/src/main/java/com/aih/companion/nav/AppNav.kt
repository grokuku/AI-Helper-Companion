package com.aih.companion.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aih.companion.core.AppGraph
import com.aih.companion.core.net.AppNet
import com.aih.companion.core.net.errorText
import com.aih.companion.feature.chat.ChatScreen
import com.aih.companion.feature.chat.ChatViewModel
import com.aih.companion.feature.draw.DrawCanvasRender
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
import com.aih.companion.ui.HolafIcons
import com.aih.companion.ui.LocalAihTheme
import kotlinx.coroutines.launch

/**
 * Racine de l'interface : garde d'entrée → Réglages → onglets.
 *
 * Navigation par ÉTAT (pas de navigation-compose : Compose 1.5.0 est figé et
 * 4 onglets + un engrenage n'ont besoin ni de routes ni de deep links).
 *
 * Interface COMPACTE : barre de titre de 48 dp (titre court + actions de
 * l'onglet + engrenage) et barre d'onglets basse en ICÔNES SEULES (aucun
 * libellé), pour laisser le plus de place possible au contenu — en particulier
 * au canvas de dessin.
 */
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
    // Les préférences portent le fond du canvas (couleur + transparence).
    val drawCanvasVm: DrawCanvasViewModel = remember {
        DrawCanvasViewModel(app.drawCanvasApi(), app.prefs)
    }
    val chatVm: ChatViewModel = remember { ChatViewModel(app.chatRepository(), app.prefs) }
    val monitorVm: MonitorViewModel = remember { MonitorViewModel(app.monitorRepository()) }

    val nav by appVm.nav.collectAsState()
    val settings by appVm.settings.collectAsState()
    val theme by app.themeState.theme.collectAsState()
    val session by appVm.session.collectAsState()
    val pair by appVm.pair.collectAsState()
    val viewer by galleryVm.viewer.collectAsState()
    // Onglet Dessin : état du canvas (zoom, envoi) lu par la barre de titre.
    val drawState by drawVm.state.collectAsState()
    val canvasState by drawCanvasVm.state.collectAsState()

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
            onTransportModeChange = { mode -> appVm.setTransportMode(mode) },
            onComfyUrlChange = { url -> appVm.setComfyUrl(url) },
            // Thème : appliqué à la racine (MainActivity) et enregistré aussitôt.
            theme = theme,
            onThemeChange = { choice -> app.themeState.select(choice) },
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
        // Zone de contenu = le palier le plus ÉLOIGNÉ des barres (mockup) : la
        // séparation barres ↔ contenu tient au palier tonal, pas à une bordure.
        containerColor = theme.zones.content,
        topBar = {
            CompactTopBar(title = nav.tab.label) {
                // Onglet Dessin, canvas ouvert : le ZOOM et l'ENVOI sont dans la
                // barre de titre (icônes seules), pas dans une barre en dessous.
                if (nav.tab == AppTab.DRAW && drawState.canvasVisible) {
                    val zoomed = canvasState.zoom > 1.0001f || canvasState.panX != 0f || canvasState.panY != 0f
                    IconButton(
                        onClick = { drawCanvasVm.toggleZoomCenter() },
                        enabled = canvasState.hasSize,
                    ) {
                        Icon(
                            imageVector = if (zoomed) HolafIcons.ZoomOut else HolafIcons.ZoomIn,
                            contentDescription = if (zoomed) {
                                "Afficher l'image entière"
                            } else {
                                "Zoom 100 %"
                            },
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    if (canvasState.sending) {
                        Box(
                            modifier = Modifier.size(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        IconButton(
                            onClick = {
                                val state = canvasState
                                val images = drawCanvasVm.images.value
                                drawCanvasVm.send { DrawCanvasRender.exportPng(state, images) }
                            },
                            enabled = canvasState.canDraw && canvasState.hasContent,
                        ) {
                            Icon(
                                imageVector = HolafIcons.Send,
                                contentDescription = "Envoyer le dessin",
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                IconButton(onClick = { appVm.openSettings() }) {
                    Icon(
                        imageVector = HolafIcons.Gear,
                        contentDescription = "Réglages",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
        bottomBar = {
            if (nav.tabsVisible) {
                CompactTabBar(selected = nav.tab, onSelect = { tab -> appVm.selectTab(tab) })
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
    AppTab.GALLERY -> HolafIcons.Image
    AppTab.CHAT -> HolafIcons.MessageSquare
    AppTab.DRAW -> HolafIcons.Pencil
    AppTab.MONITOR -> HolafIcons.Activity
}

/**
 * Barre de titre COMPACTE : 48 dp utiles (au lieu des 64 dp de `TopAppBar`),
 * titre court à gauche (tronqué au besoin), actions de l'onglet puis engrenage à
 * droite. Aucun libellé de bouton : des icônes seules.
 */
@Composable
private fun CompactTopBar(
    title: String,
    actions: @Composable RowScope.() -> Unit,
) {
    // Barres sur `surfaceContainer` (sombre) / `surfaceContainerLowest` (clair),
    // AUCUNE élévation tonale : la couleur affichée est celle de la palette, et
    // la séparation avec le contenu tient au palier tonal + au trait de 1 dp.
    val zones = LocalAihTheme.current.zones
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = zones.bars,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(48.dp)
                    .padding(start = 12.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                actions()
            }
            // Trait 1 dp `outlineVariant` : la séparation barre ↔ contenu ne dépend
            // plus de la seule teinte (palier tonal + trait).
            HorizontalDivider(thickness = 1.dp, color = zones.divider)
        }
    }
}

/**
 * Barre d'onglets BASSE compacte : ICÔNES SEULES (plus de libellés « Galerie /
 * Chat / Dessin / Monitoring »), 52 dp de haut — la cible tactile reste
 * largement au-dessus des 48 dp recommandés.
 */
@Composable
private fun CompactTabBar(
    selected: AppTab,
    onSelect: (AppTab) -> Unit,
) {
    val zones = LocalAihTheme.current.zones
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = zones.bars,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = zones.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(52.dp)
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppTab.values().forEach { tab ->
                    val active = tab == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .selectable(
                                selected = active,
                                role = Role.Tab,
                                onClick = { onSelect(tab) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Onglet actif : pastille `primaryContainer` / icône
                        // `onPrimaryContainer` (56 × 32, rayon 16 dp) — l'indicateur
                        // ne repose plus sur la seule couleur de l'icône.
                        Box(
                            modifier = Modifier
                                .size(width = 56.dp, height = 32.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) cs.primaryContainer else Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = tabIcon(tab),
                                contentDescription = tab.label,
                                modifier = Modifier.size(24.dp),
                                tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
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
