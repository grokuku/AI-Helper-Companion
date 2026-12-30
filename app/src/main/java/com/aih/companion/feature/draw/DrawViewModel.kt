package com.aih.companion.feature.draw

import androidx.lifecycle.ViewModel
import com.aih.companion.core.prefs.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * État de l'onglet Dessin : validation du lien de la node AIH Phone Canvas,
 * phases de l'écran et mémorisation du dernier lien (préférences).
 *
 * Toute la logique de transition est dans [reduceDraw] (pure, testée en JVM) ;
 * ce ViewModel ne fait que dispatcher les évènements et persister le lien.
 */
class DrawViewModel(private val prefs: AppPrefs) : ViewModel() {

    private val _state = MutableStateFlow(
        reduceDraw(DrawState(), DrawEvent.Restore(prefs.getLastDrawUrl().ifBlank { null }))
    )
    val state: StateFlow<DrawState> = _state.asStateFlow()

    fun onDraftChanged(text: String) = dispatch(DrawEvent.DraftChanged(text))

    /** Ouvre un lien (issu du scan du QR code ou du champ collé). */
    fun open(raw: String) {
        dispatch(DrawEvent.Open(raw))
        persistLastUrl()
    }

    fun pageLoaded() = dispatch(DrawEvent.PageLoaded)

    /**
     * Erreur HTTP de la page principale.
     *
     * @param code statut HTTP reçu par la WebView.
     * @param reason motif machine de l'en-tête ``X-AIH-Reason`` (relais
     *   AI-Helper), ``null`` si absent (portail, proxy, pack…).
     */
    fun pageHttpError(code: Int, reason: String? = null) =
        dispatch(DrawEvent.PageHttpError(code, reason))

    fun pageNetworkError() = dispatch(DrawEvent.PageNetworkError)

    fun pageExpired() = dispatch(DrawEvent.PageExpired)

    fun closePage() = dispatch(DrawEvent.Close)

    fun retry() = dispatch(DrawEvent.Retry)

    fun scanUnavailable() = dispatch(DrawEvent.ScanUnavailable)

    private fun dispatch(event: DrawEvent) {
        _state.value = reduceDraw(_state.value, event)
    }

    /** Seul un lien VALIDE (déjà normalisé par le reduce) est persisté. */
    private fun persistLastUrl() {
        val last = _state.value.lastUrl ?: return
        if (last != prefs.getLastDrawUrl()) prefs.setLastDrawUrl(last)
    }
}
