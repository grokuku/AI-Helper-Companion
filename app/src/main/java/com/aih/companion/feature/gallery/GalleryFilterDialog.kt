package com.aih.companion.feature.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aih.companion.data.gallery.GalleryFilters
import com.aih.companion.data.gallery.TagsMode

/**
 * Filtres de la galerie (dossiers, formats, tags, favori, recherche).
 *
 * Les options viennent des endpoints `/api/media/folders|formats|tags` : aucun
 * vocabulaire n'est déduit de la page déjà chargée.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryFilterDialog(
    state: GalleryUiState,
    onApply: (GalleryFilters) -> Unit,
    onDismiss: () -> Unit,
) {
    val filters = state.filters
    var draft by remember(filters) { mutableStateOf(filters) }
    var query by remember(filters.query) { mutableStateOf(filters.query) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filtres") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Recherche (nom de fichier)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (state.folders.isNotEmpty()) {
                    SectionTitle("Dossiers")
                    ChipRows(
                        items = state.folders.map { it.subfolder },
                        labelOf = { subfolder ->
                            val count = state.folders.firstOrNull { it.subfolder == subfolder }?.count ?: 0
                            val name = subfolder.ifBlank { "(racine)" }
                            "$name ($count)"
                        },
                        selected = { draft.subfolders.contains(it) },
                        onToggle = { draft = draft.toggleFolder(it) },
                    )
                }

                if (state.formats.isNotEmpty()) {
                    SectionTitle("Formats")
                    ChipRows(
                        items = state.formats.map { it.ext },
                        labelOf = { ext ->
                            val count = state.formats.firstOrNull { it.ext == ext }?.count ?: 0
                            "${ext.ifBlank { "(sans ext.)" }} ($count)"
                        },
                        selected = { draft.formats.contains(it) },
                        onToggle = { draft = draft.toggleFormat(it) },
                    )
                }

                if (state.tags.isNotEmpty()) {
                    SectionTitle("Tags")
                    ChipRows(
                        items = state.tags.map { it.tag },
                        labelOf = { tag ->
                            val count = state.tags.firstOrNull { it.tag == tag }?.count ?: 0
                            "$tag ($count)"
                        },
                        selected = { draft.tags.contains(it) },
                        onToggle = { draft = draft.toggleTag(it) },
                    )
                    if (draft.tags.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TagsMode.values().forEach { mode ->
                                FilterChip(
                                    selected = draft.tagsMode == mode,
                                    onClick = { draft = draft.copy(tagsMode = mode) },
                                    label = { Text(mode.label) },
                                )
                            }
                        }
                    }
                }

                SectionTitle("Favori")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = draft.favorite == null,
                        onClick = { draft = draft.copy(favorite = null) },
                        label = { Text("Tous") },
                    )
                    FilterChip(
                        selected = draft.favorite == true,
                        onClick = { draft = draft.copy(favorite = true) },
                        label = { Text("Favoris") },
                    )
                    FilterChip(
                        selected = draft.favorite == false,
                        onClick = { draft = draft.copy(favorite = false) },
                        label = { Text("Sans favori") },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(draft.withQuery(query)) }) { Text("Appliquer") }
        },
        dismissButton = {
            TextButton(onClick = { onApply(filters.cleared()) }) { Text("Effacer") }
        },
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

// FilterChip est expérimental en material3 1.1.2 : l'opt-in est requis dans
// CHAQUE fonction qui l'utilise (l'annotation de GalleryFilterDialog ne couvre pas ici).
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ChipRows(
    items: List<T>,
    labelOf: (T) -> String,
    selected: (T) -> Boolean,
    onToggle: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pair.forEach { value ->
                    FilterChip(
                        selected = selected(value),
                        onClick = { onToggle(value) },
                        label = {
                            Text(
                                text = labelOf(value),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}
