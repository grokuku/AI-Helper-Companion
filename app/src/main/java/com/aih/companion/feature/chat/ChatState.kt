package com.aih.companion.feature.chat

import com.aih.companion.data.chat.ChatMessage
import com.aih.companion.data.chat.ChatModel
import com.aih.companion.data.chat.ChatRole
import com.aih.companion.data.chat.ChatUsage
import com.aih.companion.data.chat.LocalDiscussion
import com.aih.companion.data.chat.MemoryItem
import com.aih.companion.data.chat.RemoteDiscussion

/**
 * État complet de l'onglet Chat. Aucune référence Android : tout est testable en
 * JVM (voir [reduceChat]).
 *
 * - [discussions] : discussions LOCALES (jamais poussées vers `/api/settings`) ;
 * - [remote] : discussions du navigateur, LECTURE SEULE (copiables en local) ;
 * - [streaming] : un tour est en cours (bulle assistant en cours de remplissage) ;
 * - [error] : erreur d'ÉCRAN (modèles, historique…) ; les erreurs de flux sont
 *   des bulles `ChatRole.ERROR` dans le fil.
 */
data class ChatUiState(
    val discussions: List<LocalDiscussion> = emptyList(),
    val activeId: String? = null,
    val streaming: Boolean = false,
    val input: String = "",
    val error: String? = null,
    val models: List<ChatModel> = emptyList(),
    val modelsLoading: Boolean = false,
    val modelId: String = "",
    val remote: List<RemoteDiscussion> = emptyList(),
    val remoteLoading: Boolean = false,
    val memories: List<MemoryItem> = emptyList(),
    val memoriesLoading: Boolean = false,
    val historyOpen: Boolean = false,
) {
    /** Discussion locale ouverte (null tant qu'aucune n'a été créée). */
    val active: LocalDiscussion? get() = discussions.firstOrNull { it.id == activeId }

    /** Messages du fil affiché. */
    val messages: List<ChatMessage> get() = active?.msgs.orEmpty()

    val selectedModel: ChatModel? get() = models.firstOrNull { it.presetId == modelId }

    /** Nombre de souvenirs (null tant que la mémoire n'a pas répondu). */
    val memoryCount: Int? get() = if (memoriesLoading && memories.isEmpty()) null else memories.size

    /** Envoi possible : texte non vide, pas de flux en cours, modèle sélectionné. */
    val canSend: Boolean get() = input.isNotBlank() && !streaming && modelId.isNotBlank()

    /** Fil vide (état d'accueil). */
    val empty: Boolean get() = messages.isEmpty()

    /** Aucun modèle disponible et chargement terminé : l'envoi est impossible. */
    val noModel: Boolean get() = models.isEmpty() && !modelsLoading
}

/** Actions de l'onglet Chat (réduction pure, cf. [reduceChat]). */
sealed class ChatAction {

    /** Saisie dans le champ de message. */
    data class InputChanged(val text: String) : ChatAction()

    /** Ouvre une discussion locale vide (titre dérivé du premier message). */
    data class NewDiscussion(val id: String, val createdAt: Long) : ChatAction()

    /** Sélectionne une discussion locale. */
    data class SelectDiscussion(val id: String) : ChatAction()

    /** Supprime une discussion locale. */
    data class DeleteDiscussion(val id: String) : ChatAction()

    /**
     * Envoie [text] : crée la discussion si aucune n'est ouverte (id/titre
     * dérivés), ajoute le message utilisateur et vide le champ.
     */
    data class Send(val text: String, val discussionId: String, val createdAt: Long) : ChatAction()

    /** Le flux démarre : bulle assistant vide ajoutée, `streaming = true`. */
    object StreamStarted : ChatAction()

    /** Fragment de contenu reçu : concaténé dans la bulle assistant. */
    data class Delta(val text: String) : ChatAction()

    /** Fin nominale : [output] (texte complet) fait autorité s'il est non vide. */
    data class Done(val output: String, val usage: ChatUsage? = null) : ChatAction()

    /** Échec du flux : bulle d'erreur ajoutée dans le fil. */
    data class StreamError(val message: String, val code: String = "") : ChatAction()

    /** Arrêt demandé par l'utilisateur (bouton Stop). */
    object Stopped : ChatAction()

    /** Copie une discussion du navigateur en discussion locale. */
    data class CopyRemote(val discussion: RemoteDiscussion, val newId: String, val createdAt: Long) : ChatAction()

    object ModelsLoading : ChatAction()
    data class ModelsLoaded(val models: List<ChatModel>) : ChatAction()
    data class ModelsFailed(val message: String) : ChatAction()
    data class ModelSelected(val id: String) : ChatAction()

    object RemoteLoading : ChatAction()
    data class RemoteLoaded(val discussions: List<RemoteDiscussion>) : ChatAction()
    data class RemoteFailed(val message: String) : ChatAction()

    object MemoriesLoading : ChatAction()
    data class MemoriesLoaded(val items: List<MemoryItem>) : ChatAction()

    /** Erreur d'écran (bandeau) ; `null` pour l'effacer. */
    data class ScreenError(val message: String?) : ChatAction()

    /** Ouvre / ferme le panneau Historique. */
    data class HistoryToggled(val open: Boolean) : ChatAction()
}

/**
 * Réduction pure : (état, action) → nouvel état.
 *
 * Règles NOTABLES du streaming :
 * - `Delta` vide ou hors streaming : ignoré (un serveur bavard ne pollue pas le fil) ;
 * - `Done` avec `output` non vide : le texte complet REMPLACE les deltas accumulés
 *   (le serveur fait autorité) ; un `output` vide conserve l'accumulé ;
 * - `StreamError` : la bulle assistant VIDE est retirée, une bulle d'erreur est
 *   ajoutée APRÈS le texte partiel éventuel ;
 * - `Stopped` : le texte partiel est conservé, aucune bulle d'erreur.
 */
fun reduceChat(state: ChatUiState, action: ChatAction): ChatUiState = when (action) {
    is ChatAction.InputChanged -> state.copy(input = action.text)

    is ChatAction.NewDiscussion -> state.copy(
        discussions = listOf(LocalDiscussion(action.id, "", emptyList(), action.createdAt)) + state.discussions,
        activeId = action.id,
        input = "",
        streaming = false,
        historyOpen = false,
        error = null,
    )

    is ChatAction.SelectDiscussion ->
        if (state.discussions.any { it.id == action.id }) {
            state.copy(activeId = action.id, historyOpen = false, error = null)
        } else {
            state
        }

    is ChatAction.DeleteDiscussion -> {
        val remaining = state.discussions.filterNot { it.id == action.id }
        if (remaining.size == state.discussions.size) {
            state
        } else if (state.activeId == action.id) {
            state.copy(discussions = remaining, activeId = remaining.firstOrNull()?.id, streaming = false)
        } else {
            state.copy(discussions = remaining)
        }
    }

    is ChatAction.Send -> reduceSend(state, action)

    ChatAction.StreamStarted -> {
        val active = state.active
        if (active == null) {
            state
        } else {
            state.mapActive(active.id) { it.copy(msgs = it.msgs + ChatMessage(ChatRole.ASSISTANT, "")) }
                .copy(streaming = true, error = null)
        }
    }

    is ChatAction.Delta ->
        if (!state.streaming || action.text.isEmpty()) state else state.appendAssistant(action.text)

    is ChatAction.Done ->
        if (!state.streaming) state else state.finishAssistant(action.output).copy(streaming = false)

    is ChatAction.StreamError -> {
        val active = state.active
        if (active == null) {
            state.copy(streaming = false, error = action.message)
        } else {
            state.mapActive(active.id) {
                it.copy(msgs = dropEmptyAssistant(it.msgs) + ChatMessage(ChatRole.ERROR, action.message))
            }.copy(streaming = false)
        }
    }

    ChatAction.Stopped ->
        if (!state.streaming) state else state.dropEmptyAssistant().copy(streaming = false)

    is ChatAction.CopyRemote -> {
        val msgs = action.discussion.msgs.filter { it.role.conversational }
        val created = LocalDiscussion(
            id = action.newId,
            title = action.discussion.displayTitle,
            msgs = msgs,
            createdAt = action.createdAt,
        )
        state.copy(
            discussions = listOf(created) + state.discussions,
            activeId = created.id,
            historyOpen = false,
            error = null,
        )
    }

    ChatAction.ModelsLoading -> state.copy(modelsLoading = true)

    is ChatAction.ModelsLoaded -> {
        val ids = action.models.map { it.presetId }
        val modelId = if (state.modelId in ids) state.modelId else ids.firstOrNull().orEmpty()
        state.copy(models = action.models, modelsLoading = false, modelId = modelId)
    }

    is ChatAction.ModelsFailed -> state.copy(modelsLoading = false, error = action.message)

    is ChatAction.ModelSelected -> state.copy(modelId = action.id)

    ChatAction.RemoteLoading -> state.copy(remoteLoading = true)

    is ChatAction.RemoteLoaded -> state.copy(remote = action.discussions, remoteLoading = false)

    is ChatAction.RemoteFailed -> state.copy(remoteLoading = false, error = action.message)

    ChatAction.MemoriesLoading -> state.copy(memoriesLoading = true)

    is ChatAction.MemoriesLoaded -> state.copy(memories = action.items, memoriesLoading = false)

    is ChatAction.ScreenError -> state.copy(error = action.message)

    is ChatAction.HistoryToggled -> state.copy(historyOpen = action.open)
}

// ── interne ────────────────────────────────────────────────────────────────

private fun reduceSend(state: ChatUiState, action: ChatAction.Send): ChatUiState {
    val text = action.text.trim()
    if (text.isEmpty() || state.streaming) return state
    val message = ChatMessage(ChatRole.USER, text)
    val current = state.active
    if (current == null) {
        val created = LocalDiscussion(
            id = action.discussionId,
            title = deriveTitle(text),
            msgs = listOf(message),
            createdAt = action.createdAt,
        )
        return state.copy(
            discussions = listOf(created) + state.discussions,
            activeId = created.id,
            input = "",
            error = null,
        )
    }
    // Une discussion encore vide reçoit son titre de son premier message.
    val title = if (current.msgs.isEmpty() && current.title.isBlank()) deriveTitle(text) else current.title
    return state.mapActive(current.id) { it.copy(title = title, msgs = it.msgs + message) }
        .copy(input = "", error = null)
}

/** Remplace la discussion [id] par sa version transformée (no-op si absente). */
private fun ChatUiState.mapActive(id: String, transform: (LocalDiscussion) -> LocalDiscussion): ChatUiState =
    copy(discussions = discussions.map { if (it.id == id) transform(it) else it })

/** Concatène [delta] dans la DERNIÈRE bulle assistant de la discussion active. */
private fun ChatUiState.appendAssistant(delta: String): ChatUiState {
    val active = active ?: return this
    val index = active.msgs.indexOfLast { it.role == ChatRole.ASSISTANT }
    if (index < 0) return this
    val msgs = active.msgs.toMutableList()
    val current = msgs[index]
    msgs[index] = current.copy(text = current.text + delta)
    return mapActive(active.id) { it.copy(msgs = msgs) }
}

/** Fin nominale : `output` non vide remplace le texte accumulé, sinon on le garde. */
private fun ChatUiState.finishAssistant(output: String): ChatUiState {
    val active = active ?: return this
    val index = active.msgs.indexOfLast { it.role == ChatRole.ASSISTANT }
    if (index < 0) return this
    val msgs = active.msgs.toMutableList()
    val current = msgs[index]
    val text = if (output.isNotBlank()) output else current.text
    if (text.isBlank()) {
        // Réponse vide : pas de bulle fantôme.
        msgs.removeAt(index)
    } else {
        msgs[index] = current.copy(text = text)
    }
    return mapActive(active.id) { it.copy(msgs = msgs) }
}

/** Retire la dernière bulle assistant si elle est encore vide (Stop / erreur). */
private fun dropEmptyAssistant(msgs: List<ChatMessage>): List<ChatMessage> {
    val last = msgs.lastOrNull() ?: return msgs
    if (last.role == ChatRole.ASSISTANT && last.text.isEmpty()) return msgs.dropLast(1)
    return msgs
}

private fun ChatUiState.dropEmptyAssistant(): ChatUiState {
    val active = active ?: return this
    return mapActive(active.id) { it.copy(msgs = dropEmptyAssistant(it.msgs)) }
}

/**
 * Titre dérivé du premier message : espaces normalisés, troncature propre
 * (« … »), jamais de génération. Vide si le texte est vide.
 */
fun deriveTitle(text: String, maxLength: Int = DEFAULT_TITLE_LENGTH): String {
    val clean = text.replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty()) return ""
    if (clean.length <= maxLength) return clean
    return clean.substring(0, maxLength - 1).trimEnd() + "…"
}

const val DEFAULT_TITLE_LENGTH = 48
