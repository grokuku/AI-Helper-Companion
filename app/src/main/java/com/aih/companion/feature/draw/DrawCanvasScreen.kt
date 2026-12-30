package com.aih.companion.feature.draw

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Écran de dessin NATIF (aucune WebView) : canvas Compose, gestes au doigt,
 * pinceau/gomme/palette/épaisseur, annuler/rétablir/effacer, import d'image,
 * mode Dessin ↔ Déplacer-Zoom, panneaux pliables (repliés par défaut) et envoi
 * du PNG vers le pack (direct) ou le relais AI-Helper.
 *
 * Le canvas est AJUSTÉ au viewport (« contain ») : il tient entièrement à
 * l'écran, en portrait comme en paysage, sans déborder. Zoomer agrandit autour
 * du point touché et les coordonnées du doigt sont converties par la
 * géométrie inverse ([DrawCanvasGeometry]) : le tracé tombe toujours au bon
 * endroit, même zoomé.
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
        DrawCanvasToolbar(
            state = state,
            onToggleMode = vm::toggleInputMode,
            onResetView = vm::resetView,
            onToggleTools = { vm.togglePanel(DrawPanel.TOOLS) },
            onToggleResolution = { vm.togglePanel(DrawPanel.RESOLUTION) },
            onSend = { vm.send { DrawCanvasRender.exportPng(state, images) } },
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                // Le canvas zoomé déborde de son cadre : on coupe (jamais par-dessus
                // la barre d'outils ni les panneaux).
                .clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceVariant),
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
                        .onSizeChanged { viewport = it }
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
                    // n'efface que le calque d'encre). Sinon : fond PLEIN brun
                    // pastel clair, identique à l'export PNG.
                    if (state.transparent) {
                        DrawCanvasRender.drawCheckerboard(native, state.width, state.height)
                    }
                    DrawCanvasRender.render(native, state, images, paper = !state.transparent)
                    native.restoreToCount(save)
                }
            }

            // Message : erreur (rouge) ou succès discret (« envoyé »).
            val message = state.message
            val notice = state.notice
            if (message != null || notice != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    shape = MaterialTheme.shapes.medium,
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

        when (state.panel) {
            DrawPanel.TOOLS -> DrawToolsPanel(
                state = state,
                onTool = vm::selectTool,
                onColor = vm::selectColor,
                onBrush = vm::setBrush,
                onTransparent = vm::setTransparent,
                onUndo = vm::undo,
                onRedo = vm::redo,
                onClear = vm::clear,
                onImport = { picker.launch("image/*") },
            )

            DrawPanel.RESOLUTION -> DrawResolutionPanel(
                state = state,
                onSize = vm::setCanvasSize,
                onResizeMode = vm::setResizeMode,
            )

            DrawPanel.NONE -> Unit
        }
    }
}

/** Barre d'outils : mode, recentrage, zoom, panneaux pliables, envoi. */
@Composable
private fun DrawCanvasToolbar(
    state: DrawCanvasState,
    onToggleMode: () -> Unit,
    onResetView: () -> Unit,
    onToggleTools: () -> Unit,
    onToggleResolution: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 2.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onToggleMode) {
                    Icon(
                        imageVector = if (state.inputMode == DrawInputMode.DRAW) {
                            Icons.Filled.Brush
                        } else {
                            Icons.Filled.PanTool
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(state.inputMode.label, modifier = Modifier.padding(start = 6.dp))
                }
                IconButton(onClick = onResetView) {
                    Icon(
                        imageVector = Icons.Filled.CenterFocusStrong,
                        contentDescription = "Recentrer",
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = String.format(Locale.ROOT, "×%.1f", state.zoom),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 4.dp),
                )
                PanelButton(
                    label = "Outils",
                    expanded = state.panel == DrawPanel.TOOLS,
                    onClick = onToggleTools,
                )
                PanelButton(
                    label = "Résolution",
                    expanded = state.panel == DrawPanel.RESOLUTION,
                    onClick = onToggleResolution,
                )
            }
            Button(
                onClick = onSend,
                enabled = state.canDraw && state.hasContent,
                modifier = Modifier.padding(start = 4.dp),
            ) {
                if (state.sending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text("Envoyer", modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** Bouton de panneau pliable (dit s'il est ouvert). */
@Composable
private fun PanelButton(label: String, expanded: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(if (expanded) "$label ▾" else "$label ▸")
    }
}

/** Panneau « Outils » : pinceau/gomme, couleurs, épaisseur, historique, import. */
@Composable
private fun DrawToolsPanel(
    state: DrawCanvasState,
    onTool: (DrawTool) -> Unit,
    onColor: (Int) -> Unit,
    onBrush: (Float) -> Unit,
    onTransparent: (Boolean) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClear: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = { onTool(DrawTool.PEN) },
                    colors = if (state.tool == DrawTool.PEN) {
                        androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        androidx.compose.material3.ButtonDefaults.outlinedButtonColors()
                    },
                ) {
                    Icon(Icons.Filled.Brush, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Pinceau", modifier = Modifier.padding(start = 6.dp))
                }
                OutlinedButton(onClick = { onTool(DrawTool.ERASER) }) {
                    Icon(Icons.Filled.AutoFixNormal, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Gomme", modifier = Modifier.padding(start = 6.dp))
                }
                IconButton(onClick = onUndo, enabled = state.canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Annuler")
                }
                IconButton(onClick = onRedo, enabled = state.canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Rétablir")
                }
                IconButton(onClick = onClear, enabled = state.strokes.isNotEmpty()) {
                    Icon(Icons.Filled.Delete, contentDescription = "Effacer tout")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (color in DrawCanvas.PALETTE) {
                    val selected = state.tool == DrawTool.PEN && state.color == color
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(color))
                            .border(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = CircleShape,
                            )
                            .clickable { onColor(color) },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Épaisseur",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = state.brush,
                    onValueChange = onBrush,
                    valueRange = DrawCanvas.MIN_BRUSH..DrawCanvas.MAX_BRUSH,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text(
                    text = "${Math.round(state.brush * state.width)} px",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onImport, enabled = state.hasSize && !state.sending) {
                    Icon(
                        imageVector = Icons.Filled.AddPhotoAlternate,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text("Importer", modifier = Modifier.padding(start = 6.dp))
                }
                Text(
                    text = "Fond transparent",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Switch(checked = state.transparent, onCheckedChange = onTransparent)
            }
            Text(
                text = if (state.transparent) {
                    "Fond transparent : le damier n'est qu'un affichage, le PNG envoyé garde son alpha (masque)."
                } else {
                    "Fond plein (brun pastel clair) dans le PNG envoyé, comme à l'écran."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Panneau « Résolution » : cible du pack, taille du canvas, mode de conversion. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DrawResolutionPanel(
    state: DrawCanvasState,
    onSize: (Int, Int) -> Unit,
    onResizeMode: (DrawResizeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = remember(state.targetWidth, state.targetHeight) {
        canvasSizeOptions(state.targetWidth, state.targetHeight)
    }
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Cible du pack : ${state.targetWidth} × ${state.targetHeight} px" +
                    "   ·   Canvas : ${state.width} × ${state.height} px",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (option in options) {
                    FilterChip(
                        selected = state.width == option.width && state.height == option.height,
                        onClick = { onSize(option.width, option.height) },
                        label = { Text(option.label) },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (mode in DrawResizeMode.entries) {
                    FilterChip(
                        selected = state.resizeMode == mode,
                        onClick = { onResizeMode(mode) },
                        label = { Text(mode.label) },
                    )
                }
            }
            Text(
                text = "Le mode de conversion dit comment le pack adapte ton dessin à la cible de la node.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
