package com.aih.companion.feature.monitor

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aih.companion.data.monitor.LastRun
import com.aih.companion.data.monitor.MonitorSnapshot
import com.aih.companion.data.monitor.PreviewInfo
import com.aih.companion.data.monitor.QueueStats
import com.aih.companion.feature.gallery.PullRefreshBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Onglet Monitoring (P4) : file d'attente ComfyUI, mémoire/charge du serveur,
 * aperçu du rendu en cours et derniers rendus.
 *
 * Toutes les mesures viennent de `GET /api/comfy/monitor` (relais AI-Helper) ;
 * l'aperçu est servi en octets par `GET /api/comfy/monitor/preview`. Les champs
 * nullables sont affichés « n/d » : aucune mesure absente ne casse l'écran.
 *
 * Le sondage et le cycle de vie sont pilotés par [MonitorViewModel] (2 s onglet
 * visible, 10 s sinon, arrêté en arrière-plan) ; l'écran ne fait qu'afficher et
 * déclencher un rafraîchissement manuel (pull-to-refresh ou bouton).
 */
@Composable
fun MonitorScreen(
    vm: MonitorViewModel,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsState()
    val frame by vm.preview.collectAsState()
    val snapshot = state.snapshot

    when {
        state.notConfigured -> NoticePanel(
            title = "Monitoring non configuré",
            body = state.error ?: MONITOR_NOT_CONFIGURED,
            hint = "Renseignez « URL du pack ComfyUI » dans les réglages du serveur AI-Helper, " +
                "puis appuyez sur Réessayer.",
            onRetry = vm::refresh,
            modifier = modifier,
        )

        state.firstLoad -> LoadingPanel(modifier = modifier)

        state.errorOnly -> NoticePanel(
            title = "Monitoring injoignable",
            body = state.error.orEmpty(),
            hint = "Vérifiez la connexion au serveur : les dernières mesures restent affichées " +
                "dès qu'elles ont été reçues une fois.",
            onRetry = vm::refresh,
            modifier = modifier,
        )

        snapshot == null -> NoticePanel(
            title = "Aucune donnée",
            body = "Le serveur n'a pas encore fourni d'instantané de monitoring.",
            hint = null,
            onRetry = vm::refresh,
            modifier = modifier,
        )

        else -> MonitorContent(
            state = state,
            snapshot = snapshot,
            frame = frame,
            onRefresh = vm::refresh,
            onDismissError = vm::dismissError,
            modifier = modifier,
        )
    }
}

// ── contenu ────────────────────────────────────────────────────────────────

@Composable
private fun MonitorContent(
    state: MonitorUiState,
    snapshot: MonitorSnapshot,
    frame: PreviewBytes?,
    onRefresh: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PullRefreshBox(
        refreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { StatusRow(state = state, onRefresh = onRefresh) }

            val error = state.error
            if (error != null) {
                item { ErrorBanner(message = error, onDismiss = onDismissError) }
            }

            if (state.idle) {
                item {
                    InfoLine("File vide : aucun rendu en cours, aucun aperçu, aucun rendu récent.")
                }
            }

            item { QueueCard(snapshot.queue) }

            val previewInfo = snapshot.preview
            if (previewInfo != null) {
                item { PreviewCard(previewInfo, frame) }
            }

            item { MetricsSection(snapshot) }
            item { SourceCard(state) }

            if (snapshot.lastRuns.isNotEmpty()) {
                item { SectionTitle("Derniers rendus (${snapshot.lastRuns.size})") }
                items(snapshot.lastRuns) { run -> RunCard(run) }
            }
        }
    }
}

@Composable
private fun StatusRow(state: MonitorUiState, onRefresh: () -> Unit) {
    val now = System.currentTimeMillis()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Dernière mise à jour : ${MonitorMetrics.clockText(state.lastSuccessAt)}" +
                    " (${MonitorMetrics.ageText(state.lastSuccessAt, now)})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (state.polling) {
                    "Sondage ${POLL_ACTIVE_MS / 1000} s (onglet affiché) · " +
                        "${POLL_IDLE_MS / 1000} s sinon"
                } else {
                    "Sondage en pause (app en arrière-plan)"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.refreshing) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        IconButton(onClick = onRefresh) {
            Icon(Icons.Filled.Refresh, contentDescription = "Rafraîchir le monitoring")
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    MonitorCard(background = MaterialTheme.colorScheme.surfaceVariant) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
            TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

@Composable
private fun QueueCard(queue: QueueStats) {
    MonitorCard {
        Text(
            text = "File d'attente",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.padding(top = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            CountBlock(label = "En cours", count = queue.runningCount)
            CountBlock(label = "En attente", count = queue.pendingCount)
        }
        if (queue.running.isNotEmpty()) {
            Text(
                text = "En cours : " + queue.running.joinToString(", ") { it.promptId.take(8) },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (queue.pending.isNotEmpty()) {
            Text(
                text = "En attente : " + queue.pending.take(4).joinToString(", ") { it.promptId.take(8) },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CountBlock(label: String, count: Int) {
    Column {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.headlineSmall,
            color = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PreviewCard(info: PreviewInfo, frame: PreviewBytes?) {
    MonitorCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Aperçu du rendu en cours",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (info.stale) Chip(text = "figée", color = MaterialTheme.colorScheme.error)
            info.nodeId?.let { Chip(text = "nœud $it", color = MaterialTheme.colorScheme.primary) }
        }
        if (frame == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .padding(top = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Chargement de l'aperçu…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            // Une trame d'une version antérieure (nouvelle trame en cours de
            // téléchargement) est estompée, comme une trame figée côté serveur.
            PreviewImage(bytes = frame.bytes, faded = info.stale || frame.key != info.key)
        }
    }
}

/**
 * Décodage de la trame JPEG/PNG/WEBP hors du thread principal (le serveur
 * annonce « no-store » : ces octets ne passent par aucun cache).
 */
@Composable
private fun PreviewImage(bytes: ByteArray, faded: Boolean) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = bytes) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val image = bitmap
    if (image == null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(90.dp)
                .padding(top = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Aperçu illisible",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    } else {
        Image(
            bitmap = image,
            contentDescription = "Aperçu du rendu en cours",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .alpha(if (faded) 0.35f else 1f),
        )
    }
}

@Composable
private fun MetricsSection(snapshot: MonitorSnapshot) {
    val vramTotal = MonitorMetrics.vramTotal(snapshot)
    val vramUsed = MonitorMetrics.vramUsed(snapshot)
    val vramPercent = MonitorMetrics.vramPercent(snapshot)

    val ramTotal = snapshot.system.ramTotal
    val ramUsed = MonitorMetrics.ramUsed(snapshot)
    val ramPercent = MonitorMetrics.ramPercent(snapshot)

    val cpuPercent = MonitorMetrics.percentOf(snapshot.system.cpuPercent)
    val gpu = snapshot.gpu
    val gpuPercent = MonitorMetrics.percentOf(gpu?.utilPercent)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                title = "VRAM",
                value = MonitorMetrics.percentText(vramPercent),
                subtitle = "${MonitorMetrics.bytesText(vramUsed)} / ${MonitorMetrics.bytesText(vramTotal)}",
                fraction = MonitorMetrics.fraction(vramUsed, vramTotal),
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = "RAM",
                value = MonitorMetrics.percentText(ramPercent),
                subtitle = "${MonitorMetrics.bytesText(ramUsed)} / ${MonitorMetrics.bytesText(ramTotal)}",
                fraction = MonitorMetrics.fraction(ramUsed, ramTotal),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                title = "CPU",
                value = MonitorMetrics.percentText(cpuPercent),
                subtitle = "charge processeur",
                fraction = cpuPercent?.let { it / 100f },
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = "GPU",
                value = MonitorMetrics.percentText(gpuPercent),
                subtitle = when {
                    gpu == null -> "sonde nvidia absente"
                    gpu.vramUsed != null -> "sonde : ${MonitorMetrics.bytesText(gpu.vramUsed)}"
                    else -> "utilisation GPU"
                },
                fraction = gpuPercent?.let { it / 100f },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    subtitle: String,
    fraction: Float?,
    modifier: Modifier = Modifier,
) {
    MonitorCard(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = gaugeColor(fraction),
                trackColor = MaterialTheme.colorScheme.surface,
            )
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun gaugeColor(fraction: Float): Color = when {
    fraction >= 0.9f -> MaterialTheme.colorScheme.error
    fraction >= 0.7f -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.primary
}

@Composable
private fun SourceCard(state: MonitorUiState) {
    MonitorCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Source",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Chip(
                text = if (state.polling) "sondage ${POLL_ACTIVE_MS / 1000} s" else "sondage en pause",
                color = if (state.polling) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "AI-Helper (relais proxy) → pack ComfyUI. Aucun champ absent n'est inventé : " +
                "les mesures manquantes s'affichent « $NOT_AVAILABLE ».",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun RunCard(run: LastRun) {
    MonitorCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = run.shortId.ifBlank { "(sans identifiant)" },
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
            )
            val label = MonitorMetrics.runStatusText(run.status, run.completed)
            Chip(
                text = label,
                color = when {
                    label == "réussi" || label == "terminé" -> MaterialTheme.colorScheme.primary
                    label == "échec" -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        if (run.images.isEmpty()) {
            Text(
                text = "Aucune image produite",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            run.images.forEach { image ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Icon(
                        Icons.Filled.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = image.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}

// ── briques ────────────────────────────────────────────────────────────────

@Composable
private fun MonitorCard(
    modifier: Modifier = Modifier,
    background: Color = MaterialTheme.colorScheme.surfaceVariant,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = background,
    ) {
        Column(modifier = Modifier.padding(12.dp)) { content() }
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun InfoLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun LoadingPanel(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Text(
            text = "Lecture du monitoring…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun NoticePanel(
    title: String,
    body: String,
    hint: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        TextButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
            Text("Réessayer")
        }
    }
}
