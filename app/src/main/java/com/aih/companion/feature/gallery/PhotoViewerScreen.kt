package com.aih.companion.feature.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aih.companion.data.gallery.GalleryItem
import com.aih.companion.data.gallery.GalleryUrls
import com.aih.companion.data.gallery.ThumbSize
import com.aih.companion.ui.AuthAsyncImage

/**
 * Visionneuse plein écran : la vignette 512 s'affiche tout de suite, l'original
 * (`/download`) la remplace dès qu'il est décodé. Pinch-zoom + déplacement.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoViewerScreen(
    item: GalleryItem,
    baseUrl: String,
    busy: Boolean,
    message: String?,
    onClose: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTrash: () -> Unit,
    onRestore: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var scale by remember(item.id) { mutableStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    var showInfo by remember(item.id) { mutableStateOf(false) }

    // Retour Android : la visionneuse est une surcouche plein écran, le retour
    // la referme (le dialogue d'informations d'abord) au lieu de quitter l'app.
    BackHandler(enabled = true) {
        when (galleryBackTarget(viewerOpen = true, infoDialogOpen = showInfo)) {
            GalleryBackTarget.CLOSE_INFO -> showInfo = false
            GalleryBackTarget.CLOSE_VIEWER -> onClose()
            GalleryBackTarget.GRID -> Unit
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = item.filename,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer")
                    }
                },
                actions = {
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (item.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = if (item.favorite) "Retirer des favoris" else "Ajouter aux favoris",
                            tint = if (item.favorite) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    IconButton(onClick = onShare, enabled = !busy) {
                        Icon(Icons.Filled.Share, contentDescription = "Partager")
                    }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Filled.Info, contentDescription = "Informations")
                    }
                    if (item.trashed) {
                        IconButton(onClick = onRestore, enabled = !busy) {
                            Icon(Icons.Filled.RestoreFromTrash, contentDescription = "Restaurer")
                        }
                    } else {
                        IconButton(onClick = onTrash, enabled = !busy) {
                            Icon(Icons.Filled.Delete, contentDescription = "Mettre à la corbeille")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(item.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val next = (scale * zoom).coerceIn(1f, 6f)
                            scale = next
                            offset = if (next <= 1f) {
                                Offset.Zero
                            } else {
                                Offset(offset.x + pan.x, offset.y + pan.y)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                ) {
                    // 1) vignette 512 immédiate (cache disque Coil)
                    AuthAsyncImage(
                        url = GalleryUrls.thumb(baseUrl, item, ThumbSize.VIEWER),
                        contentDescription = item.filename,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                    // 2) original, uniquement pour une image (une vidéo n'est pas décodable par Coil)
                    if (item.isImage) {
                        AuthAsyncImage(
                            url = GalleryUrls.original(baseUrl, item),
                            contentDescription = item.filename,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    }
                }
            }

            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(24.dp),
                )
            }

            val text = message
            if (text != null) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(24.dp),
                )
            }
        }
    }

    if (showInfo) {
        GalleryInfoDialog(item = item, onDismiss = { showInfo = false })
    }
}

@Composable
internal fun GalleryInfoDialog(item: GalleryItem, onDismiss: () -> Unit) {
    val lines = ArrayList<Pair<String, String>>()
    lines.add("Identifiant" to item.id.toString())
    lines.add("Fichier" to item.filename)
    lines.add("Dossier" to item.subfolder.ifBlank { "(racine)" })
    lines.add("Type" to (item.kind + if (item.ext.isBlank()) "" else " ${item.ext}"))
    lines.add("Taille" to formatSize(item.size))
    formatDuration(item.durationMs).takeIf { it.isNotBlank() }?.let { lines.add("Durée" to it) }
    if (item.createdAt.isNotBlank()) lines.add("Créé le" to item.createdAt)
    lines.add("Favori" to if (item.favorite) "oui" else "non")
    if (item.tags.isNotEmpty()) lines.add("Tags" to item.tags.joinToString(", "))
    lines.add("Prompt" to if (item.hasPrompt) "oui" else "non")
    lines.add("Workflow" to if (item.hasWorkflow) "oui" else "non")
    lines.add("Édité" to if (item.hasEdits || item.hasEdition) "oui" else "non")
    lines.add("Statut" to if (item.trashed) "corbeille" else item.status)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Informations") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                lines.forEach { entry ->
                    Row {
                        Text(
                            text = "${entry.first} : ",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = entry.second,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        },
    )
}
