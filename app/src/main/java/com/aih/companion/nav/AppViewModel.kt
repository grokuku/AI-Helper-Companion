package com.aih.companion.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.auth.AuthApi
import com.aih.companion.core.auth.AuthUser
import com.aih.companion.core.auth.HealthInfo
import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.AppNet
import com.aih.companion.core.net.Http
import com.aih.companion.core.net.errorText
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.AppSettings
import com.aih.companion.core.prefs.TransportMode
import com.aih.companion.feature.settings.PairEvent
import com.aih.companion.feature.settings.PairMessages
import com.aih.companion.feature.settings.PairParseResult
import com.aih.companion.feature.settings.PairPayload
import com.aih.companion.feature.settings.PairState
import com.aih.companion.feature.settings.parsePairPayload
import com.aih.companion.feature.settings.reducePair
import com.aih.companion.feature.settings.withPairing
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

    private val _pair = MutableStateFlow(PairState())
    val pair: StateFlow<PairState> = _pair.asStateFlow()

    /** Jeton de vérification : une réponse périmée n'écrase pas la plus récente. */
    private var checkToken = 0

    /** Génération de l'appairage : idem pour la vérification du jeton scanné. */
    private var pairToken = 0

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

    /**
     * Mode de transport (sélecteur UNIQUE du chemin réseau : API et dessin).
     *
     * Enregistré TOUT DE SUITE : les puces n'ont pas de bouton « Enregistrer »
     * à côté, et l'onglet Dessin lit le mode au moment d'ouvrir un lien. Sans
     * ça, choisir « Direct ComfyUI » puis quitter les Réglages ne changeait
     * RIEN (le mode n'était écrit que par « Tester la connexion »).
     */
    fun setTransportMode(mode: TransportMode) {
        if (prefs.getTransportMode() == mode) return
        prefs.setTransportMode(mode)
        // Nouveau mode = nouvelle chance : le « direct KO sur ce réseau »
        // mémorisé (5 min) ne doit pas court-circuiter la sonde du mode choisi.
        if (prefs.getDirectKoUntil() > 0L) prefs.setDirectKoUntil(0L)
        _settings.update { it.copy(transportMode = mode) }
    }

    /**
     * Adresse du pack ComfyUI — RÉGLAGE UNIQUE de l'app (bloc Serveur/Transport,
     * champ « URL ComfyUI directe »). C'est elle que lit l'onglet Dessin.
     *
     * Gardée TELLE QUE saisie (le `/` final est retiré à la résolution) et
     * enregistrée à chaque frappe : sans ça, choisir « Direct ComfyUI » puis une
     * adresse restait sans effet tant que « Tester la connexion » n'était pas
     * pressé.
     */
    fun setComfyUrl(raw: String) {
        val clean = raw.trim()
        if (prefs.getComfyUrl() == clean) return
        prefs.setComfyUrl(clean)
        // Nouvelle adresse = nouvelle chance : le « direct KO sur ce réseau »
        // mémorisé (5 min) avait été posé pour l'ANCIENNE adresse (faute de
        // frappe, mauvais port…) — le garder court-circuiterait la sonde.
        if (prefs.getDirectKoUntil() > 0L) prefs.setDirectKoUntil(0L)
        _settings.update { it.copy(comfyUrl = clean) }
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

    // ── appairage par QR code (écran Réglages) ─────────────────────────────

    /**
     * QR d'appairage scanné.
     *
     * 1. le contenu est validé par [parsePairPayload] (refus → message clair,
     *    aucune requête, aucune préférence touchée) ;
     * 2. le payload valide est exposé dans [pair] pour PRÉ-REMPLIR les champs
     *    URL + clé (rien n'est enregistré à ce stade) ;
     * 3. le jeton est vérifié par `GET /api/auth/me` : 200 → préférences
     *    enregistrées + garde d'entrée autorisée ; sinon message d'erreur et
     *    configuration existante intacte.
     */
    fun onPairScanned(raw: String) {
        when (val parsed = parsePairPayload(raw)) {
            is PairParseResult.Invalid ->
                _pair.value = reducePair(_pair.value, PairEvent.Rejected(parsed.message))

            is PairParseResult.Valid -> verifyPairing(parsed.payload)
        }
    }

    /** Scan annulé (retour depuis la capture) : aucun message, rien ne change. */
    fun onPairCancelled() {
        _pair.value = reducePair(_pair.value, PairEvent.Cancelled)
    }

    /** Permission caméra refusée : message clair, aucun crash. */
    fun onPairCameraDenied() {
        _pair.value = reducePair(_pair.value, PairEvent.CameraDenied)
    }

    /** Aucune activité de capture disponible sur l'appareil. */
    fun onPairScannerUnavailable() {
        _pair.value = reducePair(_pair.value, PairEvent.ScannerUnavailable)
    }

    /** Efface le message d'appairage affiché. */
    fun dismissPairMessage() {
        _pair.value = reducePair(_pair.value, PairEvent.Dismissed)
    }

    private fun verifyPairing(payload: PairPayload) {
        val token = ++pairToken
        _pair.value = reducePair(
            reducePair(_pair.value, PairEvent.Parsed(payload)),
            PairEvent.VerifyStarted,
        )

        viewModelScope.launch {
            // Le jeton du QR n'est pas encore dans les préférences : il est posé
            // en en-tête par un intercepteur dédié (aucun état statique touché).
            val api = AuthApi(pairClient(payload.token), payload.baseUrl)
            val result = withContext(io) { api.me() }
            if (token != pairToken) return@launch

            val user = result.valueOrNull()
            if (user != null) {
                savePairing(payload)
                _pair.value = reducePair(_pair.value, PairEvent.Verified)
                _session.value = SessionUiState(testing = false, user = user)
                dispatch(NavAction.CheckResult(AuthGate.AUTHORIZED))
            } else {
                _pair.value = reducePair(
                    _pair.value,
                    PairEvent.VerifyFailed(pairErrorText(result)),
                )
            }
        }
    }

    /** Client de vérification : le jeton scanné prime sur la clé enregistrée. */
    private fun pairClient(token: String): OkHttpClient =
        client.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("Authorization", "Bearer ${token.trim()}")
                    .build()
                chain.proceed(request)
            }
            .build()

    /** Enregistre l'appairage validé : URL + jeton, les autres réglages restent. */
    private fun savePairing(payload: PairPayload) {
        val updated = _settings.value.withPairing(payload)
        prefs.write(updated)
        _settings.value = updated
        AppNet.setApiKey(updated.apiKey)
    }

    private fun pairErrorText(result: ApiResult<*>): String = when (result) {
        is ApiResult.Ok<*> -> ""
        is ApiResult.HttpError ->
            if (result.isUnauthorized) {
                PairMessages.UNAUTHORIZED
            } else {
                "Serveur AI-Helper : ${result.message} (${result.code})"
            }

        is ApiResult.Failure -> "${PairMessages.UNREACHABLE} : ${result.message}"
    }
}
