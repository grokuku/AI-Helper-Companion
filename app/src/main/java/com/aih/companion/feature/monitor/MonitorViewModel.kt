package com.aih.companion.feature.monitor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.errorText
import com.aih.companion.data.monitor.MonitorRepository
import com.aih.companion.data.monitor.MonitorSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Octets de la dernière trame de prévisualisation, avec sa clé de version. */
class PreviewBytes(
    val key: String,
    val bytes: ByteArray,
) {
    val size: Int get() = bytes.size

    override fun equals(other: Any?): Boolean =
        other is PreviewBytes && other.key == key && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = 31 * key.hashCode() + bytes.contentHashCode()
}

/**
 * View model de l'onglet Monitoring.
 *
 * Sondage (voir [monitorPollMode]) : 2 s quand l'onglet est visible, 10 s
 * quand l'app est au premier plan sur un autre onglet, ARRÊTÉ quand l'app passe
 * en arrière-plan (le mode est un flux : `collectLatest` annule la boucle et
 * repart aussitôt au retour, sans attendre la fin du `delay`).
 *
 * La trame de prévisualisation n'est retéléchargée que lorsque sa clé de
 * version (`ts|node_id`) change : un poll « au repos » ne coûte qu'un JSON,
 * même si le serveur répond `no-store`.
 */
class MonitorViewModel(
    private val repo: MonitorRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _state = MutableStateFlow(MonitorUiState())
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()

    private val _preview = MutableStateFlow<PreviewBytes?>(null)
    val preview: StateFlow<PreviewBytes?> = _preview.asStateFlow()

    private val tabVisible = MutableStateFlow(false)
    private val appForeground = MutableStateFlow(false)

    /** Sérialise les sondages : la boucle et un refresh manuel ne se doublent pas. */
    private val pollLock = Mutex()

    private var loopJob: Job? = null
    private var manualJob: Job? = null
    private var started = false
    private var previewKey: String? = null

    /** Démarre la boucle de sondage (idempotent). */
    fun start() {
        if (started) return
        started = true
        loopJob = viewModelScope.launch {
            combine(tabVisible, appForeground) { visible, foreground ->
                monitorPollMode(visible, foreground)
            }
                .distinctUntilChanged()
                .collectLatest { mode -> pollLoop(mode) }
        }
    }

    /** L'onglet Monitoring est-il affiché ? (piloté par la navigation) */
    fun setVisible(visible: Boolean) {
        if (tabVisible.value != visible) tabVisible.value = visible
    }

    /** L'app est-elle au premier plan ? (piloté par le cycle de vie) */
    fun setForeground(foreground: Boolean) {
        if (appForeground.value != foreground) appForeground.value = foreground
    }

    /** Bouton rafraîchir / pull-to-refresh : sondage immédiat, sans attendre la cadence. */
    fun refresh() {
        if (!started) start()
        manualJob?.cancel()
        manualJob = viewModelScope.launch { pollOnce(manual = true) }
    }

    fun dismissError() = dispatch(MonitorAction.ErrorDismissed)

    // ── interne ────────────────────────────────────────────────────────────

    private suspend fun pollLoop(mode: MonitorPollMode) {
        dispatch(MonitorAction.PollingChanged(mode != MonitorPollMode.STOPPED))
        if (mode == MonitorPollMode.STOPPED) return
        while (currentCoroutineContext().isActive) {
            pollOnce(manual = false)
            delay(mode.intervalMs)
        }
    }

    private suspend fun pollOnce(manual: Boolean) {
        pollLock.withLock {
            // Un poll périodique silencieux n'allume pas d'indicateur : seul un
            // premier chargement ou une demande manuelle est visible.
            if (manual || _state.value.snapshot == null) {
                dispatch(MonitorAction.PollStarted(manual))
            }
            val result = withContext(io) { repo.snapshot() }
            val snapshot = result.valueOrNull()
            if (snapshot != null) {
                dispatch(MonitorAction.Loaded(snapshot, now()))
                syncPreview(snapshot, force = manual)
            } else {
                val code = (result as? ApiResult.HttpError)?.code
                val message = if (code == 503) MONITOR_NOT_CONFIGURED else result.errorText()
                dispatch(MonitorAction.Failed(message, code))
                // 503 / 401 : plus rien à montrer de fiable, on oublie la trame.
                if (code == 503 || code == 401) clearPreview()
            }
        }
    }

    /**
     * Aligne la trame affichée sur le descripteur `preview` de l'instantané.
     *
     * - `preview` null → rien à afficher, on vide la trame ;
     * - même clé (`ts|node_id`) → on garde les octets déjà en mémoire ;
     * - 404 → aucune trame en cours (pas une erreur d'écran) ;
     * - autre échec → on conserve la trame précédente (erreur transitoire).
     */
    private suspend fun syncPreview(snapshot: MonitorSnapshot, force: Boolean) {
        val info = snapshot.preview
        if (info == null) {
            clearPreview()
            return
        }
        if (!force && info.key == previewKey && _preview.value != null) return
        val result = withContext(io) { repo.preview() }
        val bytes = result.valueOrNull()
        when {
            bytes != null -> {
                previewKey = info.key
                _preview.value = PreviewBytes(info.key, bytes)
            }

            (result as? ApiResult.HttpError)?.code == 404 -> clearPreview()

            else -> Unit
        }
    }

    private fun clearPreview() {
        previewKey = null
        _preview.value = null
    }

    private fun dispatch(action: MonitorAction) {
        _state.value = reduceMonitor(_state.value, action)
    }
}
