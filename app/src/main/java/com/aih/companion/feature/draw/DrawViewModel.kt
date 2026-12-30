package com.aih.companion.feature.draw

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.prefs.AppPrefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * État de l'onglet Dessin : validation du lien de la node AIH Phone Canvas,
 * RÉSOLUTION du mode (direct sur le réseau local ou relais/tunnel), phases de
 * l'écran et mémorisation du dernier lien (préférences).
 *
 * Toute la logique de transition est dans [reduceDraw] (pure, testée en JVM) ;
 * ce ViewModel ne fait que dispatcher les évènements, lancer la sonde du pack
 * (dispatcher IO) et persister les préférences.
 *
 * @param probe sonde du pack ComfyUI `(url, timeoutMs) -> code HTTP` (voir
 *   [DrawPackProbe]) ; `null` (tests, ou pack absent) ⇒ aucune tentative
 *   directe, l'app ouvre le lien du QR (relais).
 */
class DrawViewModel(
    private val prefs: AppPrefs,
    private val probe: ((url: String, timeoutMs: Long) -> Int?)? = null,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _state = MutableStateFlow(
        reduceDraw(DrawState(), DrawEvent.Restore(prefs.getLastDrawUrl().ifBlank { null }))
    )
    val state: StateFlow<DrawState> = _state.asStateFlow()

    /** Résolution en cours (annulée si l'utilisateur ferme ou ouvre un autre lien). */
    private var resolveJob: Job? = null

    fun onDraftChanged(text: String) = dispatch(DrawEvent.DraftChanged(text))

    /**
     * Ouvre un lien (issu du scan du QR code ou du champ collé).
     *
     * Le mode n'est PAS encore connu : si le réglage « Préférer le direct sur
     * le réseau local » est actif et que le lien pointe sur le relais, l'écran
     * passe par [DrawStatus.RESOLVING] et la sonde du pack démarre ICI — avant
     * toute ouverture de la WebView (sinon le chien de garde de 30 s partirait
     * pendant la sonde et déclencherait un faux timeout).
     */
    fun open(raw: String) {
        resolveJob?.cancel()
        resolveJob = null
        dispatch(DrawEvent.Open(raw, resolve = prefs.getPreferDirect()))
        persistLastUrl()
        if (_state.value.resolving) startResolution()
    }

    fun pageLoaded() {
        // Une session DIRECT a abouti : le « direct KO sur ce réseau » mémorisé
        // par un échec antérieur n'a plus lieu d'être (sinon la sonde resterait
        // court-circuitée cinq minutes alors que le pack répond).
        if (_state.value.mode == DrawMode.DIRECT && prefs.getDirectKoUntil() > 0L) {
            prefs.setDirectKoUntil(0L)
        }
        dispatch(DrawEvent.PageLoaded)
    }

    /**
     * Erreur HTTP de l'ouverture de la session.
     *
     * @param code statut HTTP reçu.
     * @param reason motif machine de l'en-tête ``X-AIH-Reason`` (relais
     *   AI-Helper), ``null`` si absent (portail, proxy, pack…).
     * @param detail message du serveur (``{"error": "…"}``), affiché pour le
     *   diagnostic.
     */
    fun pageHttpError(code: Int, reason: String? = null, detail: String? = null) =
        dispatch(DrawEvent.PageHttpError(code, reason, detail))

    /** Le serveur n'a pas pu être joint : [detail] dit pourquoi (réseau, TLS, timeout). */
    fun pageNetworkError(detail: String? = null) =
        dispatchWithFallback(DrawEvent.PageNetworkError(detail))

    /**
     * Le certificat TLS du serveur a été refusé par la WebView (échec
     * silencieux par défaut côté Android : sans ce relais, l'écran reste vide
     * sans aucun message).
     */
    fun pageSslError() = dispatchWithFallback(DrawEvent.PageSslError)

    /** Le moteur de rendu de la WebView s'est arrêté (page devenue inaffichable). */
    fun pageRendererGone() = dispatch(DrawEvent.PageRendererGone)

    /** La page n'a pas fini de charger dans le délai imparti (WebView muette). */
    fun pageTimeout() = dispatchWithFallback(DrawEvent.PageTimeout)
    fun pageExpired() = dispatch(DrawEvent.PageExpired)

    fun closePage() {
        resolveJob?.cancel()
        resolveJob = null
        dispatch(DrawEvent.Close)
    }

    /**
     * Réessayer.
     *
     * En mode RELAIS avec une adresse de pack configurée, on RE-SONDE le direct
     * au lieu de rejouer le lien du relais : l'adresse du pack a très bien pu
     * être corrigée dans les Réglages pendant que l'erreur était affichée, et
     * rejouer le relais en boucle laisserait l'utilisateur sans direct.
     */
    fun retry() {
        val state = _state.value
        val relayUrl = state.relayUrl
        if (state.mode == DrawMode.RELAY && relayUrl != null &&
            prefs.getPreferDirect() && prefs.getDrawDirectUrl().isNotBlank()
        ) {
            resolveJob?.cancel()
            resolveJob = null
            dispatch(DrawEvent.Open(relayUrl, resolve = true))
            persistLastUrl()
            if (_state.value.resolving) startResolution()
            return
        }
        dispatch(DrawEvent.Retry)
    }

    fun scanUnavailable() = dispatch(DrawEvent.ScanUnavailable)

    // ── résolution (sonde du pack local) ───────────────────────────────────

    private fun startResolution() {
        val state = _state.value
        val relayUrl = state.relayUrl ?: return
        val token = state.token ?: return
        val link = DrawLinkResult.Valid(url = relayUrl, token = token, relayed = true)
        val directBase = prefs.getDrawDirectUrl()
        val preferDirect = prefs.getPreferDirect()
        val directKoUntil = prefs.getDirectKoUntil()

        resolveJob = viewModelScope.launch {
            // La sonde est BLOQUANTE (OkHttp) : elle porte son propre délai
            // court (≈1,2 s, plafonné par le budget) → l'IO thread est rendu.
            val resolution = withContext(io) {
                DrawResolver.resolve(
                    link = link,
                    directBase = directBase,
                    preferDirect = preferDirect,
                    directKoUntil = directKoUntil,
                    now = now,
                    probe = { url, timeoutMs -> probe?.invoke(url, timeoutMs) },
                )
            }
            dispatch(DrawEvent.Resolved(resolution, token))
        }
    }

    // ── interne ────────────────────────────────────────────────────────────

    /**
     * Applique un évènement d'échec de chargement puis mémorise le « direct KO
     * sur ce réseau » quand le chargement DIRECT vient d'échouer (bascule vers
     * le relais, ou erreur si la bascule était déjà consommée).
     */
    private fun dispatchWithFallback(event: DrawEvent) {
        val before = _state.value
        dispatch(event)
        val after = _state.value
        val directFailed = before.mode == DrawMode.DIRECT && (
            after.mode == DrawMode.RELAY || after.status == DrawStatus.ERROR
            )
        if (directFailed) {
            prefs.setDirectKoUntil(now() + DrawResolver.DIRECT_KO_TTL_MS)
        }
    }

    private fun dispatch(event: DrawEvent) {
        _state.value = reduceDraw(_state.value, event)
    }

    /** Seul un lien VALIDE (déjà normalisé par le reduce) est persisté. */
    private fun persistLastUrl() {
        val last = _state.value.lastUrl ?: return
        if (last != prefs.getLastDrawUrl()) prefs.setLastDrawUrl(last)
    }
}
