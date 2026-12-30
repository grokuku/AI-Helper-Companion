package com.aih.companion.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aih.companion.data.chat.ChatMessage
import com.aih.companion.data.chat.ChatRole
import com.aih.companion.data.chat.LocalDiscussion
import com.aih.companion.data.chat.MemoryItem
import com.aih.companion.data.chat.RemoteDiscussion

/**
 * Onglet Chat (P2) : conversation en streaming NDJSON sur
 * `POST /api/keywords/llm-process/stream`.
 *
 * - les messages s'affichent bulle par bulle (chaque `delta` complète la bulle
 *   assistant en cours) ; le bouton Stop coupe l'appel ;
 * - le sélecteur de modèle alimente `preset_id` (mémorisé dans les Réglages) ;
 * - le panneau Historique liste les discussions LOCALES (supprimables) et
 *   l'historique du NAVIGATEUR Blobby, en LECTURE SEULE (copiable en local) ;
 * - le compteur de souvenirs Blobby est affiché dans l'en-tête.
 */
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsState()

    LaunchedEffect(Unit) { vm.start() }

    // Retour Android : le panneau Historique recouvre la conversation, le
    // retour le referme au lieu de quitter l'app ; ailleurs (conversation),
    // comportement Android par défaut.
    BackHandler(enabled = state.historyOpen) { vm.setHistoryOpen(false) }

    Column(modifier = modifier.fillMaxSize()) {
        ChatHeader(state = state, vm = vm)

        val error = state.error
        if (error != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.dismissError() }) { Text("Masquer") }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (state.empty) {
                EmptyChat(state = state)
            } else {
                MessageList(state = state)
            }
            if (state.historyOpen) {
                HistoryPanel(state = state, vm = vm, modifier = Modifier.fillMaxSize())
            }
        }

        ChatInput(state = state, vm = vm)
    }
}

// ── en-tête : modèle, souvenirs, actions ──────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatHeader(state: ChatUiState, vm: ChatViewModel) {
    var showModels by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.weight(1f, fill = false)) {
            FilterChip(
                selected = false,
                onClick = { showModels = true },
                label = {
                    Text(
                        text = state.selectedModel?.label
                            ?: modelChipPlaceholder(state),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            DropdownMenu(expanded = showModels, onDismissRequest = { showModels = false }) {
                if (state.models.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Aucun modèle disponible") },
                        onClick = { showModels = false },
                    )
                } else {
                    state.models.forEach { model ->
                        DropdownMenuItem(
                            text = { Text(model.label) },
                            onClick = {
                                showModels = false
                                vm.selectModel(model.presetId)
                            },
                        )
                    }
                }
            }
        }

        state.memoryCount?.let { count ->
            Text(
                text = if (count == 1) "1 souvenir" else "$count souvenirs",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }

        IconButton(onClick = { vm.newDiscussion() }) {
            Icon(Icons.Filled.Add, contentDescription = "Nouvelle discussion")
        }
        IconButton(onClick = { vm.setHistoryOpen(!state.historyOpen) }) {
            Icon(Icons.Filled.History, contentDescription = "Historique et souvenirs")
        }
    }
}

private fun modelChipPlaceholder(state: ChatUiState): String = when {
    state.modelsLoading -> "Chargement des modèles…"
    state.modelId.isBlank() -> "Aucun modèle"
    // Modèle mémorisé dans les Réglages mais absent de la liste reçue.
    else -> "Modèle ${state.modelId}"
}

// ── fil de discussion ─────────────────────────────────────────────────────

@Composable
private fun MessageList(state: ChatUiState) {
    val listState = rememberLazyListState()
    val messages = state.messages
    val last = messages.lastOrNull()

    // Suit le bas du fil pendant le streaming (saut immédiat, pas d'animation par delta).
    LaunchedEffect(state.activeId, messages.size, last?.text?.length) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(messages) { index, message ->
            val waiting = state.streaming &&
                index == messages.lastIndex &&
                message.role == ChatRole.ASSISTANT &&
                message.text.isEmpty()
            MessageBubble(message = message, waiting = waiting)
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, waiting: Boolean) {
    val isUser = message.role == ChatRole.USER
    val isError = message.role == ChatRole.ERROR
    val background = when {
        isUser -> MaterialTheme.colorScheme.primaryContainer
        isError -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val foreground = when {
        isUser -> MaterialTheme.colorScheme.onPrimaryContainer
        isError -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = background,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (waiting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.5.dp,
                    )
                }
                Text(
                    text = when {
                        message.text.isNotEmpty() -> message.text
                        isError -> "Erreur"
                        else -> "…"
                    },
                    color = foreground,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun EmptyChat(state: ChatUiState) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Assistant AI-Helper",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "Posez une question, demandez un prompt d'image ou un coup de main sur un workflow.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (state.noModel) {
            Text(
                text = "Aucun modèle disponible : vérifiez le preset chat dans les Réglages.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

// ── saisie ────────────────────────────────────────────────────────────────

@Composable
private fun ChatInput(state: ChatUiState, vm: ChatViewModel) {
    Surface(tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = state.input,
                onValueChange = { vm.onInputChange(it) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Votre message…") },
                maxLines = 4,
            )
            if (state.streaming) {
                IconButton(onClick = { vm.stop() }) {
                    Icon(Icons.Filled.Stop, contentDescription = "Arrêter la réponse")
                }
            } else {
                IconButton(onClick = { vm.send() }, enabled = state.canSend) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer")
                }
            }
        }
    }
}

// ── panneau Historique + mémoire ──────────────────────────────────────────

@Composable
private fun HistoryPanel(state: ChatUiState, vm: ChatViewModel, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Historique",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { vm.setHistoryOpen(false) }) {
                    Icon(Icons.Filled.Close, contentDescription = "Fermer")
                }
            }
            HorizontalDivider()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { SectionLabel("Discussions locales (${state.discussions.size})") }
                if (state.discussions.isEmpty()) {
                    item { HintLine("Aucune discussion locale") }
                }
                items(state.discussions, key = { it.id }) { discussion ->
                    LocalDiscussionRow(
                        discussion = discussion,
                        active = discussion.id == state.activeId,
                        onSelect = { vm.selectDiscussion(discussion.id) },
                        onDelete = { vm.deleteDiscussion(discussion.id) },
                    )
                }

                item { SectionLabel("Historique du navigateur · lecture seule") }
                if (state.remoteLoading && state.remote.isEmpty()) {
                    item { HintLine("Chargement…") }
                } else if (state.remote.isEmpty()) {
                    item { HintLine("Aucune discussion du navigateur") }
                }
                items(state.remote, key = { "remote-${it.id}" }) { discussion ->
                    RemoteDiscussionRow(
                        discussion = discussion,
                        onCopy = { vm.copyRemote(discussion) },
                    )
                }

                item { SectionLabel("Souvenirs (${state.memoryCount ?: 0})") }
                if (state.memoriesLoading && state.memories.isEmpty()) {
                    item { HintLine("Chargement…") }
                } else if (state.memories.isEmpty()) {
                    item { HintLine("Aucun souvenir") }
                }
                items(state.memories) { memory ->
                    MemoryRow(memory = memory)
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun HintLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun LocalDiscussionRow(
    discussion: LocalDiscussion,
    active: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = discussion.displayTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${discussion.msgs.size} message(s)" + if (active) " · ouverte" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = "Supprimer la discussion",
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun RemoteDiscussionRow(discussion: RemoteDiscussion, onCopy: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = discussion.displayTitle,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${discussion.msgs.size} message(s) · issu du navigateur",
                style = MaterialTheme.typography.labelSmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (discussion.hasMessages) {
                TextButton(onClick = onCopy) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text("Copier", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun MemoryRow(memory: MemoryItem) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "${memory.typeLabel} · importance ${memory.importance}/5",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = memory.content,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
