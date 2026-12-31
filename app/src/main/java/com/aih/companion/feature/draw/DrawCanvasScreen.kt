package com.aih.companion.feature.draw

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.aih.companion.ui.HolafIcons
import com.aih.companion.ui.LocalAihTheme
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Écran de dessin NATIF (aucune WebView) : canvas Compose, gestes au doigt,
 * pinceau/gomme/main, palette, épaisseur, annuler/rétablir/effacer, import
 * d'image, mode Dessin ↔ Déplacer-Zoom et envoi du PNG vers le pack (direct) ou
 * le relais AI-Helper.
 *
 * DISPOSITION COMPACTE (le canvas occupe l'essentiel de l'écran) :
 *
 *  - le TITRE (barre de titre de l'app) porte le zoom et l'Envoi en icônes ;
 *  - le CANVAS occupe tout l'espace restant, options PAR-DESSUS l'image ;
 *  - une BARRE D'OUTILS BASSE d'une rangée d'icônes (aucun texte) : outil
 *    courant (main / crayon / gomme) · épaisseur · couleur (fenêtre : trait +
 *    fond + transparence) · résolution, puis annuler / rétablir à droite.
 *
 * Le canvas est AJUSTÉ au viewport (« contain ») : il tient entièrement à
 * l'écran, en portrait comme en paysage, sans déborder. Zoomer agrandit autour
 * du point touché et les coordonnées du doigt sont converties par la géométrie
 * inverse ([DrawCanvasGeometry]) : le tracé tombe toujours au bon endroit, même
 * zoomé. En mode « main », un DOUBLE TAP bascule entre l'image entière (fit) et
 * le zoom 100 %, ancré sur le point touché.
 *
 * @param onSessionReady session chargée (cible + image de départ) → l'onglet
 *   Dessin passe en « prêt ».
 * @param onHttpError échec HTTP du chargement : code, motif `X-AIH-Reason` du
 *   relais (sinon `null`) et message du serveur (410 = session expirée…).
 * @param onNetworkError serveur injoignable : détail technique de l'échec
 *   (hôte/port refusé, timeout, TLS…), sinon `null`.
 */
@Composable
fun DrawCanvasScreen(
    url: String,
    vm: DrawCanvasViewModel,
    onSessionReady: () -> Unit,
    onHttpError: (Int, String?, String?) -> Unit,
    onNetworkError: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsState()
    val images by vm.images.collectAsState()
    val context = LocalContext.current
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    // Ouvre la session (se signale au pack, lit la cible, récupère l'image de départ).
    LaunchedEffect(url) { vm.open(url) }

    // Issue du chargement → machine à états de l'onglet Dessin (repli/erreurs).
    LaunchedEffect(state.outcome) {
        when (val outcome = state.outcome) {
            is DrawSessionOutcome.Ready -> onSessionReady()
            is DrawSessionOutcome.HttpError -> onHttpError(outcome.code, outcome.reason, outcome.detail)
            is DrawSessionOutcome.NetworkError -> onNetworkError(outcome.detail)
            null -> Unit
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            readImageBytes(context, uri)?.let { bytes -> vm.importImage(bytes) }
        }
    }

    // Placement courant du canvas (viewport + zoom + pan) : recalculé à chaque
    // recomposition, lu par les gestes via rememberUpdatedState (jamais périmé).
    val fit = if (viewport.width > 0 && viewport.height > 0) {
        DrawCanvasGeometry.fit(
            viewportW = viewport.width.toFloat(),
            viewportH = viewport.height.toFloat(),
            canvasW = state.width,
            canvasH = state.height,
            view = DrawView(state.zoom, state.panX, state.panY),
        )
    } else {
        DrawFit(1f, 0f, 0f)
    }
    val fitState = rememberUpdatedState(fit)
    val viewportState = rememberUpdatedState(viewport)
    val canvasSizeState = rememberUpdatedState(IntSize(state.width, state.height))

    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                // Le canvas zoomé déborde de son cadre : on coupe (jamais par-dessus
                // la barre d'outils ni les overlays).
                .clipToBounds()
                // Zone de contenu = palier le plus ÉLOIGNÉ des barres (mockup) :
                // en sombre `surfaceContainerLowest`, en clair `surfaceContainerHighest`.
                // Le fond PAPIER du canvas (#E6D5BC) est un réglage du dessin :
                // il ne vient pas du thème.
                .background(LocalAihTheme.current.zones.content),
        ) {
            if (!state.hasSize) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = "Préparation du canvas…",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            viewport = size
                            // Le zoom (double-tap, bouton du titre) est ancré sur
                            // un point ÉCRAN : le view model doit connaître la taille.
                            vm.setViewport(size.width, size.height)
                        }
                        // 1) Tracé (crayon / gomme) OU déplacement-zoom (main).
                        .pointerInput(state.inputMode) {
                            if (state.inputMode == DrawInputMode.DRAW) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val size = canvasSizeState.value
                                    val current = fitState.value
                                    if (!DrawCanvasGeometry.isInside(
                                            down.position.x,
                                            down.position.y,
                                            current,
                                            size.width,
                                            size.height,
                                        )
                                    ) {
                                        return@awaitEachGesture
                                    }
                                    vm.strokeStart(
                                        DrawCanvasGeometry.toNormalized(
                                            down.position.x,
                                            down.position.y,
                                            current,
                                            size.width,
                                            size.height,
                                        )
                                    )
                                    down.consume()
                                    drag(down.id) { change ->
                                        val live = fitState.value
                                        vm.strokeMove(
                                            DrawCanvasGeometry.toNormalized(
                                                change.position.x,
                                                change.position.y,
                                                live,
                                                size.width,
                                                size.height,
                                            )
                                        )
                                        change.consume()
                                    }
                                    vm.strokeEnd()
                                }
                            } else {
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    val area = viewportState.value
                                    vm.transform(
                                        viewportW = area.width.toFloat(),
                                        viewportH = area.height.toFloat(),
                                        centroidX = centroid.x,
                                        centroidY = centroid.y,
                                        zoomFactor = zoom,
                                        panDx = pan.x,
                                        panDy = pan.y,
                                    )
                                }
                            }
                        }
                        // 2) DOUBLE TAP en mode « main » : fit ↔ 100 % ancré sur le
                        //    point touché. Détecteur OBSERVATEUR (il ne consomme
                        //    aucun évènement) : le pincement/glissement ci-dessus
                        //    garde la main sur le geste.
                        .pointerInput(state.inputMode) {
                            if (state.inputMode != DrawInputMode.PAN) return@pointerInput
                            var lastTapTime = 0L
                            var lastTapX = 0f
                            var lastTapY = 0f
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var isTap = true
                                var upTime = down.uptimeMillis
                                var pressed = true
                                while (pressed) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.size > 1) isTap = false
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if ((change.position - down.position).getDistance() >
                                        viewConfiguration.touchSlop
                                    ) {
                                        isTap = false
                                    }
                                    pressed = change.pressed
                                    upTime = change.uptimeMillis
                                }
                                if (!isTap) return@awaitEachGesture
                                val elapsed = upTime - lastTapTime
                                val near = abs(down.position.x - lastTapX) <= DOUBLE_TAP_SLOP_PX &&
                                    abs(down.position.y - lastTapY) <= DOUBLE_TAP_SLOP_PX
                                if (lastTapTime > 0L && elapsed in 0..viewConfiguration.doubleTapTimeoutMillis && near) {
                                    lastTapTime = 0L
                                    vm.toggleZoomAt(down.position.x, down.position.y)
                                } else {
                                    lastTapTime = upTime
                                    lastTapX = down.position.x
                                    lastTapY = down.position.y
                                }
                            }
                        },
                ) {
                    if (!state.hasSize) return@Canvas
                    val placement = fitState.value
                    if (placement.scale <= 0f) return@Canvas
                    val native = drawContext.canvas.nativeCanvas
                    val save = native.save()
                    native.translate(placement.offsetX, placement.offsetY)
                    native.scale(placement.scale, placement.scale)
                    // « Fond transparent » : le DAMIER occupe la place du papier et
                    // reste visible là où le dessin est transparent (la gomme
                    // n'efface que le calque d'encre). Sinon : fond PLEIN
                    // [DrawCanvasState.paper] (brun pastel #E6D5BC par défaut),
                    // identique à l'export PNG.
                    if (state.transparent) {
                        DrawCanvasRender.drawCheckerboard(native, state.width, state.height)
                    }
                    DrawCanvasRender.render(native, state, images, paper = !state.transparent)
                    native.restoreToCount(save)
                }
            }

            // Options de l'outil : PAR-DESSUS l'image, refermées dès que le choix
            // est fait (ou par un appui à côté).
            val overlay = state.panel
            if (state.hasSize && overlay in OVERLAYS_OVER_IMAGE) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { vm.togglePanel(overlay) },
                        )
                )
                when (overlay) {
                    DrawPanel.TOOL -> DrawToolOverlay(
                        state = state,
                        onTool = vm::selectTool,
                        onImport = {
                            vm.togglePanel(DrawPanel.TOOL)
                            picker.launch("image/*")
                        },
                        onClear = {
                            vm.togglePanel(DrawPanel.TOOL)
                            vm.clear()
                        },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )

                    DrawPanel.BRUSH -> DrawBrushOverlay(
                        state = state,
                        onBrush = vm::setBrush,
                        onDone = { vm.togglePanel(DrawPanel.BRUSH) },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )

                    DrawPanel.SIZE -> DrawResolutionOverlay(
                        state = state,
                        onModel = vm::setModel,
                        onHd = vm::setHd,
                        onMegapixels = vm::setMegapixels,
                        onMultipleOf = vm::setMultipleOf,
                        onRatio = vm::setAspectRatio,
                        onOrientation = vm::setOrientation,
                        onResizeMode = vm::setResizeMode,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )

                    else -> Unit
                }
            }

            // Fenêtre « couleur » : couleur du TRAIT, couleur du FOND, transparence.
            if (state.hasSize && state.panel == DrawPanel.COLOR) {
                DrawColorDialog(
                    state = state,
                    onColor = vm::selectColor,
                    onPaper = vm::selectPaper,
                    onTransparent = vm::setTransparent,
                    onClose = { vm.togglePanel(DrawPanel.COLOR) },
                )
            }

            // Message : erreur (rouge) ou succès discret (« envoyé »).
            val message = state.message
            val notice = state.notice
            if (message != null || notice != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(8.dp),
                    color = LocalAihTheme.current.zones.card,
                    tonalElevation = 0.dp,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(
                        text = message ?: notice.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (message != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        DrawBottomBar(
            state = state,
            onTool = { vm.togglePanel(DrawPanel.TOOL) },
            onBrush = { vm.togglePanel(DrawPanel.BRUSH) },
            onColor = { vm.togglePanel(DrawPanel.COLOR) },
            onSize = { vm.togglePanel(DrawPanel.SIZE) },
            onUndo = vm::undo,
            onRedo = vm::redo,
        )
    }
}

/** Décalage maximal (px) entre les deux appuis d'un double-tap. */
private const val DOUBLE_TAP_SLOP_PX = 48f

/** Overlays affichés PAR-DESSUS l'image (la fenêtre couleur est une Dialog). */
private val OVERLAYS_OVER_IMAGE = setOf(DrawPanel.TOOL, DrawPanel.BRUSH, DrawPanel.SIZE)

/**
 * Barre d'outils BASSE : une seule rangée d'icônes (aucun texte), 48 dp.
 *
 * Un bouton par outil, qui ouvre ses options en overlay sur l'image :
 * 1) outil courant (main / crayon / gomme) · 2) épaisseur · 3) couleur (fenêtre
 * trait + fond + transparence) · 4) résolution. À DROITE : annuler puis rétablir.
 */
@Composable
private fun DrawBottomBar(
    state: DrawCanvasState,
    onTool: () -> Unit,
    onBrush: () -> Unit,
    onColor: () -> Unit,
    onSize: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = LocalAihTheme.current.zones.toolbar,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Trait 1 dp `outlineVariant` : la barre d'outils se détache du canvas
            // par un palier tonal PLUS un trait, pas par la teinte seule.
            HorizontalDivider(thickness = 1.dp, color = LocalAihTheme.current.zones.divider)
            Row(
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarIcon(
                    icon = toolIcon(state.tool),
                    label = state.tool.label,
                    selected = state.panel == DrawPanel.TOOL,
                    onClick = onTool,
                )
                BarIcon(
                    icon = HolafIcons.LineWeight,
                    label = "Épaisseur",
                    selected = state.panel == DrawPanel.BRUSH,
                    onClick = onBrush,
                )
                BarIcon(
                    icon = HolafIcons.Palette,
                    label = "Couleur du trait et du fond",
                    selected = state.panel == DrawPanel.COLOR,
                    // Pastille de la couleur de TRAIT courante : la teinter directement
                    // rendrait l'icône invisible sur fond sombre avec l'encre par défaut
                    // (#111111).
                    badge = Color(state.color),
                    onClick = onColor,
                )
                BarIcon(
                    icon = HolafIcons.Maximize,
                    label = "Résolution",
                    selected = state.panel == DrawPanel.SIZE,
                    onClick = onSize,
                )
                Spacer(modifier = Modifier.weight(1f))
                BarIcon(
                    icon = HolafIcons.Undo2,
                    label = "Annuler",
                    enabled = state.canUndo,
                    onClick = onUndo,
                )
                BarIcon(
                    icon = HolafIcons.Redo2,
                    label = "Rétablir",
                    enabled = state.canRedo,
                    onClick = onRedo,
                )
            }
        }
    }
}

/** Icône de barre d'outils (48 dp de cible tactile, icône 22 dp, aucun texte). */
@Composable
private fun BarIcon(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    enabled: Boolean = true,
    badge: Color? = null,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(22.dp),
                tint = when {
                    !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f)
                    selected -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            if (badge != null) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(badge)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
            }
        }
    }
}

/** Icône du sélecteur d'outil (main / crayon / gomme). */
private fun toolIcon(tool: DrawTool): ImageVector = when (tool) {
    DrawTool.HAND -> HolafIcons.Hand
    DrawTool.PEN -> HolafIcons.Pencil
    DrawTool.ERASER -> HolafIcons.Eraser
}

/** Carte flottante d'options : petit panneau posé SUR l'image, près de la barre. */
@Composable
private fun OverlayCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        // Un appui SUR la carte ne doit pas la refermer (seul un appui à côté
        // le fait) : le clic est donc consommé ici, sans indication visuelle.
        modifier = modifier
            .padding(8.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        shape = MaterialTheme.shapes.medium,
        // Carte des overlays : palier le plus contrasté du thème (`surfaceContainerHighest`
        // en sombre, `surfaceContainerLowest` en clair) + trait 1 dp `outlineVariant`
        // (mockup) : la carte se détache du canvas sans dépendre d'une ombre.
        color = LocalAihTheme.current.zones.card,
        border = BorderStroke(1.dp, LocalAihTheme.current.zones.divider),
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
    ) {
        Box(modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) { content() }
    }
}

/** Overlay « outil » : main / crayon / gomme + import d'image + effacer tout. */
@Composable
private fun DrawToolOverlay(
    state: DrawCanvasState,
    onTool: (DrawTool) -> Unit,
    onImport: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OverlayCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (tool in DrawTool.entries) {
                BarIcon(
                    icon = toolIcon(tool),
                    label = tool.label,
                    selected = state.tool == tool,
                    onClick = { onTool(tool) },
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            BarIcon(
                icon = HolafIcons.Upload,
                label = "Importer une image",
                enabled = state.hasSize && !state.sending,
                onClick = onImport,
            )
            BarIcon(
                icon = HolafIcons.Trash2,
                label = "Effacer tout",
                enabled = state.strokes.isNotEmpty(),
                onClick = onClear,
            )
        }
    }
}

/** Overlay « épaisseur » : curseur + épaisseur en pixels (refermé au relâcher). */
@Composable
private fun DrawBrushOverlay(
    state: DrawCanvasState,
    onBrush: (Float) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OverlayCard(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Slider(
                value = state.brush,
                onValueChange = onBrush,
                onValueChangeFinished = onDone,
                valueRange = DrawCanvas.MIN_BRUSH..DrawCanvas.MAX_BRUSH,
                modifier = Modifier.width(200.dp),
            )
            Text(
                text = "${(state.brush * state.width).roundToInt()} px",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Overlay « Résolution » : les SIX réglages de résolution de la node ComfyUI
 * ``AIHImageCanvas`` (modèle, version HD, budget en mégapixels, multiple
 * d'arrondi, ratio, orientation) + le mode de conversion, à part.
 *
 * Les listes sont CELLES de la node (Resolution Preset v2, source unique dans
 * ``aih/node_image.py``) : mêmes valeurs, mêmes libellés, mêmes défauts. La
 * CIBLE n'est jamais calculée ici : chaque choix part vers
 * ``GET …/node-image/size`` et le pack la rend (ligne « Cible »).
 *
 * Comme sur la node, l'affichage suit le modèle : « Version HD » hors mode
 * « Megapixels » (désactivée pour les modèles sans variante HD), et « Budget en
 * mégapixels » + « Multiple d'arrondi » EN mode « Megapixels ».
 */
@Composable
private fun DrawResolutionOverlay(
    state: DrawCanvasState,
    onModel: (String) -> Unit,
    onHd: (Boolean) -> Unit,
    onMegapixels: (Float) -> Unit,
    onMultipleOf: (Int) -> Unit,
    onRatio: (String) -> Unit,
    onOrientation: (DrawOrientation) -> Unit,
    onResizeMode: (DrawResizeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val resolution = state.resolution
    OverlayCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .widthIn(max = 380.dp)
                .heightIn(max = 400.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = state.targetLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = state.canvasLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.sizeError?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            OptionRow(label = "Modèle") {
                OptionChips(
                    options = DrawResolutionOptions.MODELS,
                    selected = resolution.modelType,
                    onPick = onModel,
                )
            }

            if (resolution.isMegapixels) {
                OptionRow(label = "Budget en mégapixels") {
                    MegapixelsControl(value = resolution.megapixels, onMegapixels = onMegapixels)
                }
                OptionRow(label = "Multiple d'arrondi") {
                    OptionChips(
                        options = DrawResolutionOptions.MULTIPLES.map { it.toString() },
                        selected = resolution.multipleOf.toString(),
                        onPick = { onMultipleOf(it.toIntOrNull() ?: DrawResolutionOptions.DEFAULT_MULTIPLE) },
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Version HD",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = resolution.useHd && resolution.hdAvailable,
                        enabled = resolution.hdAvailable,
                        onCheckedChange = onHd,
                    )
                }
            }

            OptionRow(label = "Ratio") {
                OptionChips(
                    options = DrawResolutionOptions.ASPECT_RATIOS,
                    selected = resolution.aspectRatio,
                    onPick = onRatio,
                )
            }
            OptionRow(label = "Orientation") {
                OptionChips(
                    options = DrawOrientation.entries.map { it.label },
                    selected = resolution.orientation.label,
                    onPick = { label ->
                        DrawOrientation.entries.firstOrNull { it.label == label }?.let(onOrientation)
                    },
                )
            }
            OptionRow(label = "Mode de conversion") {
                OptionChips(
                    options = DrawResizeMode.entries.map { it.label },
                    // Mode inconnu : le pack garde le sien, on affiche le défaut.
                    selected = (state.resizeMode ?: DrawResizeMode.LETTERBOX).label,
                    onPick = { label ->
                        DrawResizeMode.entries.firstOrNull { it.label == label }?.let(onResizeMode)
                    },
                )
            }
        }
    }
}

/** Une ligne de l'overlay : libellé à gauche, contrôles à droite. */
@Composable
private fun OptionRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp),
        )
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

/** Rangée de pastilles à choix unique (défilement horizontal). */
@Composable
private fun OptionChips(
    options: List<String>,
    selected: String,
    onPick: (String) -> Unit,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (option in options) {
            FilterChip(
                selected = option == selected,
                onClick = { onPick(option) },
                label = {
                    Text(text = option, style = MaterialTheme.typography.labelSmall)
                },
            )
        }
    }
}

/**
 * Budget en mégapixels : curseur (plage du pack, 0,25 → 64) + raccourcis.
 *
 * Le curseur ne déclenche le calcul de cible qu'au RELÂCHER
 * (`onValueChangeFinished`) : glisser ne spamme pas le pack de requêtes.
 */
@Composable
private fun MegapixelsControl(value: Float, onMegapixels: (Float) -> Unit) {
    var dragValue by remember(value) { mutableStateOf(value) }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Slider(
                value = dragValue,
                onValueChange = { dragValue = it },
                onValueChangeFinished = {
                    val rounded = Math.round(dragValue * 100f) / 100f
                    if (rounded != value) onMegapixels(rounded)
                },
                valueRange = DrawResolutionOptions.MIN_MEGAPIXELS..DrawResolutionOptions.MAX_MEGAPIXELS,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${DrawResolutionOptions.megapixelsLabel(dragValue)} Mpx",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (preset in DrawResolutionOptions.MEGAPIXEL_PRESETS) {
                FilterChip(
                    selected = preset == value,
                    onClick = { onMegapixels(preset) },
                    label = {
                        Text(
                            text = DrawResolutionOptions.megapixelsLabel(preset),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                )
            }
        }
    }
}

/**
 * Fenêtre « couleur » : couleur du TRAIT, couleur du FOND du canvas (enregistrée
 * dans les préférences, elle devient le défaut des prochaines ouvertures) et
 * interrupteur « Fond transparent » (enregistré aussi).
 */
@Composable
private fun DrawColorDialog(
    state: DrawCanvasState,
    onColor: (Int) -> Unit,
    onPaper: (Int) -> Unit,
    onTransparent: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
            modifier = Modifier.padding(8.dp),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Couleur du trait",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    BarIcon(icon = HolafIcons.X, label = "Fermer", onClick = onClose)
                }
                SwatchRow(
                    colors = DrawCanvas.PALETTE,
                    selected = state.color,
                    onPick = onColor,
                )

                Text(
                    text = "Couleur du fond",
                    style = MaterialTheme.typography.labelLarge,
                )
                SwatchRow(
                    colors = DrawCanvas.PAPER_PALETTE,
                    selected = if (state.transparent) null else state.paper,
                    onPick = onPaper,
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Fond transparent",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = state.transparent, onCheckedChange = onTransparent)
                }
            }
        }
    }
}

/** Rangée de pastilles de couleur (défilement horizontal, anneau sur l'élue). */
@Composable
private fun SwatchRow(
    colors: List<Int>,
    selected: Int?,
    onPick: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (color in colors) {
            val active = selected == color
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(color))
                    .border(
                        width = if (active) 3.dp else 1.dp,
                        color = if (active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                        shape = CircleShape,
                    )
                    .clickable { onPick(color) },
            )
        }
    }
}

/** Lit les octets d'une image choisie (borne mémoire : 32 Mio). */
private fun readImageBytes(context: Context, uri: Uri, maxBytes: Int = 32 * 1024 * 1024): ByteArray? = try {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    }
} catch (e: Exception) {
    null
}
