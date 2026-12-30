package com.aih.companion.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.auth.AuthApi
import com.aih.companion.core.auth.AuthUser
import com.aih.companion.core.auth.HealthInfo
import com.aih.companion.core.net.AppNet
import com.aih.companion.core.net.Http
import com.aih.companion.core.net.errorText
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.AppSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Résultat du dernier test de connexion (affiché dans les Réglages). */
data class SessionUiState(
    val testing: Boolean = false,
    val user: AuthUser? = null,
    val health: HealthInfo? = null,
    val error: String? = null,
)

/**
 * État applicatif : navigation (via [reduce]), préférences et garde d'entrée.
 *
 * Le test de connexion enchaîne `GET /api/health` (sans auth) puis
 * `GET /api/auth/me` (Bearer) : 401 → garde « clé refusée ».
 */
class AppViewModel(
    private val prefs: AppPrefs,
    private val client: OkHttpClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _nav = MutableStateFlow(NavState())
    val nav: StateFlow<NavState> = _nav.asStateFlow()

    private val _settings = MutableStateFlow(prefs.read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _session = MutableStateFlow(SessionUiState())
    val session: StateFlow<SessionUiState> = _session.asStateFlow()

    /** Jeton de vérification : une réponse périmée n'écrase pas la plus récente. */
    private var checkToken = 0

    init {
        val initial = prefs.read()
        _settings.value = initial
        AppNet.setApiKey(initial.apiKey)
        dispatch(NavAction.SelectTab(AppTab.fromKey(initial.lastTab)))
        if (initial.configured) {
            checkConnection()
        } else {
            dispatch(NavAction.CheckResult(AuthGate.MISSING_CONFIG))
        }
    }

    // ── navigation ─────────────────────────────────────────────────────────

    fun selectTab(tab: AppTab) {
        dispatch(NavAction.SelectTab(tab))
        if (_settings.value.lastTab != tab.key) {
            prefs.setLastTab(tab.key)
            _settings.update { it.copy(lastTab = tab.key) }
        }
    }

    fun openSettings() = dispatch(NavAction.OpenSettings)

    fun closeSettings() = dispatch(NavAction.CloseSettings)

    private fun dispatch(action: NavAction) {
        _nav.update { reduce(it, action) }
    }

    // ── réglages + test de connexion ───────────────────────────────────────

    /** Enregistre les réglages saisis puis relance le test de connexion. */
    fun saveAndTest(draft: AppSettings) {
        val normalized = draft.copy(
            baseUrl = Http.normalizeBase(draft.baseUrl),
            apiKey = draft.apiKey.trim(),
            comfyUrl = Http.normalizeBase(draft.comfyUrl),
            presetId = draft.presetId.trim(),
        )
        prefs.write(normalized)
        _settings.value = normalized
        AppNet.setApiKey(normalized.apiKey)
        checkConnection()
    }

    /** Relance la vérification avec les réglages courants. */
    fun checkConnection() {
        val current = _settings.value
        AppNet.setApiKey(current.apiKey)
        if (!current.configured) {
            dispatch(NavAction.CheckResult(AuthGate.MISSING_CONFIG))
            _session.value = SessionUiState(error = "URL du serveur et clé API requises")
            return
        }
        val token = ++checkToken
        dispatch(NavAction.CheckStarted)
        _session.update { it.copy(testing = true, error = null) }

        viewModelScope.launch {
            val api = AuthApi(client) { _settings.value.baseUrl }
            var user: AuthUser? = null
            var gate: AuthGate = AuthGate.FAILED

            val healthResult = withContext(io) { api.health() }
            val health: HealthInfo? = healthResult.valueOrNull()
            var error: String? = if (health == null) healthResult.errorText() else null

            if (health != null) {
                val meResult = withContext(io) { api.me() }
                val meValue = meResult.valueOrNull()
                if (meValue != null) {
                    user = meValue
                    gate = AuthGate.AUTHORIZED
                } else {
                    error = meResult.errorText()
                    gate = if (meResult.isUnauthorized) AuthGate.UNAUTHORIZED else AuthGate.FAILED
                }
            }

            if (token != checkToken) return@launch

            _session.value = SessionUiState(
                testing = false,
                user = user,
                health = health,
                error = if (user == null) error else null,
            )
            dispatch(NavAction.CheckResult(gate))
        }
    }
}
