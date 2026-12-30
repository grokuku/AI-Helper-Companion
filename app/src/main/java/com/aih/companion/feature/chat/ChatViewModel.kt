package com.aih.companion.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.net.errorText
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.data.chat.ChatEvent
import com.aih.companion.data.chat.ChatRepository
import com.aih.companion.data.chat.CompanionPrompt
import com.aih.companion.data.chat.RemoteDiscussion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call

/**
 * View model de l'onglet Chat.
 *
 * Toute la logique d'état est dans [reduceChat] (pure, testée en JVM) ; ce view
 * model orchestre le réseau, le streaming et la persistance du modèle choisi
 * (`preset_id` dans [AppPrefs]).
 *
 * STOP : la lecture NDJSON est bloquante — annuler la coroutine ne l'interrompt
 * pas. Le bouton Stop annule donc AUSSI l'appel OkHttp ([Call.cancel]), ce qui
 * débloque la lecture immédiatement et sans bulle d'erreur.
 */
class ChatViewModel(
    private val repo: ChatRepository,
    private val prefs: AppPrefs,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState(modelId = prefs.read().presetId))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    @Volatile
    private var streamCall: Call? = null
    private var streamJob: Job? = null
    private var stopRequested = false
    private var started = false
    private var idCounter = 0

    /** Chargement initial (idempotent : `LaunchedEffect` peut le rappeler). */
    fun start() {
        if (started) return
        started = true
        loadModels()
        loadBrowserHistory()
        loadMemories()
    }

    // ── saisie & envoi ─────────────────────────────────────────────────────

    fun onInputChange(text: String) = dispatch(ChatAction.InputChanged(text))

    fun send() {
        val snapshot = _state.value
        if (snapshot.streaming) return
        val text = snapshot.input.trim()
        if (text.isEmpty()) return
        if (snapshot.modelId.isBlank()) {
            dispatch(
                ChatAction.ScreenError(
                    "Aucun modèle sélectionné : choisissez un modèle (ou renseignez le preset chat dans les Réglages)"
                )
            )
            return
        }

        dispatch(ChatAction.Send(text, newId(), now()))
        // Conversation envoyée : consigne du compagnon en messages[0] + historique.
        val wire = CompanionPrompt.build(_state.value.messages)
        dispatch(ChatAction.StreamStarted)

        val presetId = snapshot.modelId
        stopRequested = false
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            try {
                repo.stream(presetId, wire) { call -> streamCall = call }.collect { handle(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!stopRequested) {
                    dispatch(ChatAction.StreamError(e.message ?: "Erreur de streaming", "client"))
                }
            } finally {
                streamCall = null
                streamJob = null
                // Flux terminé sans `done` ni `error` : réponse tronquée.
                if (_state.value.streaming && !stopRequested) {
                    dispatch(ChatAction.StreamError("Réponse interrompue avant la fin", "eof"))
                }
            }
        }
    }

    /** Bouton Stop : coupe l'appel en cours, conserve le texte déjà reçu. */
    fun stop() {
        if (!_state.value.streaming) return
        stopRequested = true
        streamCall?.cancel()
        streamCall = null
        streamJob?.cancel()
        streamJob = null
        dispatch(ChatAction.Stopped)
    }

    private fun handle(event: ChatEvent) {
        when (event) {
            // `start` (watchdog d'inactivité) et `keepalive` sont de la plomberie.
            is ChatEvent.Start -> Unit
            is ChatEvent.Delta -> dispatch(ChatAction.Delta(event.text))
            is ChatEvent.KeepAlive -> Unit
            is ChatEvent.Done -> dispatch(ChatAction.Done(event.output, event.usage))
            is ChatEvent.Error -> dispatch(ChatAction.StreamError(event.message, event.code))
        }
    }

    // ── discussions ────────────────────────────────────────────────────────

    fun newDiscussion() {
        if (_state.value.streaming) stop()
        dispatch(ChatAction.NewDiscussion(newId(), now()))
    }

    fun selectDiscussion(id: String) {
        if (id == _state.value.activeId) {
            dispatch(ChatAction.HistoryToggled(false))
            return
        }
        if (_state.value.streaming) stop()
        dispatch(ChatAction.SelectDiscussion(id))
    }

    fun deleteDiscussion(id: String) {
        if (id == _state.value.activeId && _state.value.streaming) stop()
        dispatch(ChatAction.DeleteDiscussion(id))
    }

    /** Copie une discussion du navigateur (lecture seule) en discussion locale. */
    fun copyRemote(discussion: RemoteDiscussion) {
        if (_state.value.streaming) stop()
        dispatch(ChatAction.CopyRemote(discussion, newId(), now()))
    }

    // ── modèles ────────────────────────────────────────────────────────────

    fun loadModels() {
        dispatch(ChatAction.ModelsLoading)
        viewModelScope.launch {
            val result = withContext(io) { repo.models() }
            val models = result.valueOrNull()
            if (models != null) {
                dispatch(ChatAction.ModelsLoaded(models))
                persistModelId()
            } else {
                dispatch(ChatAction.ModelsFailed(result.errorText()))
            }
        }
    }

    fun selectModel(id: String) {
        dispatch(ChatAction.ModelSelected(id))
        persistModelId()
    }

    private fun persistModelId() {
        val id = _state.value.modelId
        if (id.isNotBlank() && prefs.read().presetId != id) prefs.setPresetId(id)
    }

    // ── historique du navigateur (lecture seule) ───────────────────────────

    fun loadBrowserHistory() {
        dispatch(ChatAction.RemoteLoading)
        viewModelScope.launch {
            val result = withContext(io) { repo.browserDiscussions() }
            val discussions = result.valueOrNull()
            if (discussions != null) {
                dispatch(ChatAction.RemoteLoaded(discussions))
            } else {
                dispatch(ChatAction.RemoteFailed(result.errorText()))
            }
        }
    }

    // ── mémoire Blobby ─────────────────────────────────────────────────────

    fun loadMemories() {
        dispatch(ChatAction.MemoriesLoading)
        viewModelScope.launch {
            val result = withContext(io) { repo.memories() }
            // La mémoire est un bonus : un échec ne pollue pas l'écran de chat.
            dispatch(ChatAction.MemoriesLoaded(result.valueOrNull().orEmpty()))
        }
    }

    // ── panneau historique ─────────────────────────────────────────────────

    fun setHistoryOpen(open: Boolean) {
        dispatch(ChatAction.HistoryToggled(open))
        if (open) {
            loadBrowserHistory()
            loadMemories()
        }
    }

    fun dismissError() = dispatch(ChatAction.ScreenError(null))

    private fun dispatch(action: ChatAction) {
        _state.value = reduceChat(_state.value, action)
    }

    private fun newId(): String = "local-${now()}-${++idCounter}"
}
