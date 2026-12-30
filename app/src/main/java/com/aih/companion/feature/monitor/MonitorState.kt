package com.aih.companion.feature.monitor

import com.aih.companion.data.monitor.MonitorSnapshot

/** Cadence de sondage de l'onglet Monitoring (millisecondes). */
const val POLL_ACTIVE_MS = 2_000L

/** Cadence ralentie quand l'onglet n'est pas affiché (app au premier plan). */
const val POLL_IDLE_MS = 10_000L

/** Message affiché quand le serveur répond 503 (relais non configuré). */
const val MONITOR_NOT_CONFIGURED =
    "Relais monitoring non configuré sur le serveur (réglage « URL du pack ComfyUI »)."

/**
 * Mode de sondage, dérivé de la visibilité de l'onglet et du cycle de vie de
 * l'app (fonction pure, testée en JVM).
 *
 * - app en arrière-plan → [STOPPED] (aucune requête, aucune batterie brûlée) ;
 * - onglet visible → [VISIBLE] (2 s, l'écran doit vivre) ;
 * - app au premier plan mais autre onglet → [BACKGROUND_TAB] (10 s, pour
 *   retrouver des données fraîches en revenant).
 */
enum class MonitorPollMode(val intervalMs: Long) {
    STOPPED(0L),
    BACKGROUND_TAB(POLL_IDLE_MS),
    VISIBLE(POLL_ACTIVE_MS),
}

fun monitorPollMode(tabVisible: Boolean, appForeground: Boolean): MonitorPollMode = when {
    !appForeground -> MonitorPollMode.STOPPED
    tabVisible -> MonitorPollMode.VISIBLE
    else -> MonitorPollMode.BACKGROUND_TAB
}

/**
 * État de l'onglet Monitoring. Aucune référence Android : tout est testable en
 * JVM (voir [reduceMonitor]).
 *
 * - [snapshot] : dernier instantané valide. Il n'est JAMAIS effacé par une
 *   erreur transitoire (réseau coupé) : l'écran garde les dernières mesures et
 *   affiche l'erreur en bandeau ;
 * - [notConfigured] / [unauthorized] : deux échecs « structurels » (503, 401)
 *   qui méritent un panneau dédié plutôt qu'un simple bandeau ;
 * - [lastSuccessAt] : horodatage du dernier succès (epoch ms) ;
 * - [polling] : la boucle de sondage tourne (faux quand l'app est en pause).
 */
data class MonitorUiState(
    val snapshot: MonitorSnapshot? = null,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val notConfigured: Boolean = false,
    val unauthorized: Boolean = false,
    val lastSuccessAt: Long? = null,
    val consecutiveFailures: Int = 0,
    val polling: Boolean = false,
) {
    /** Au moins un instantané a été reçu : l'écran affiche les cartes. */
    val hasData: Boolean get() = snapshot != null

    /** Premier chargement : rien à montrer encore, spinner plein écran. */
    val firstLoad: Boolean
        get() = loading && snapshot == null && error == null && !notConfigured

    /** Erreur sans données : l'écran d'erreur remplace les cartes. */
    val errorOnly: Boolean get() = snapshot == null && error != null && !notConfigured

    /** Rien à montrer et rien en cours (ne devrait durer qu'un instant). */
    val empty: Boolean
        get() = snapshot == null && !loading && error == null && !notConfigured

    /** Rendu en cours ou en attente d'après le dernier instantané. */
    val busy: Boolean get() = snapshot?.queue?.busy == true

    /** Aucune activité : file vide, aucun aperçu, aucun rendu passé. */
    val idle: Boolean
        get() {
            val snap = snapshot ?: return false
            return !snap.queue.busy && snap.preview == null && snap.lastRuns.isEmpty()
        }
}

/** Actions de l'onglet Monitoring (réduction pure, cf. [reduceMonitor]). */
sealed class MonitorAction {

    /** Un sondage démarre ([manual] : pull-to-refresh ou bouton). */
    data class PollStarted(val manual: Boolean) : MonitorAction()

    /** Instantané reçu. */
    data class Loaded(val snapshot: MonitorSnapshot, val at: Long) : MonitorAction()

    /** Échec de sondage ; [code] est le code HTTP (null si réseau/parsing). */
    data class Failed(val message: String, val code: Int?) : MonitorAction()

    /** La boucle de sondage démarre ou s'arrête (arrière-plan). */
    data class PollingChanged(val polling: Boolean) : MonitorAction()

    /** Fermeture manuelle du bandeau d'erreur. */
    object ErrorDismissed : MonitorAction()
}

/** Réduction pure : (état courant, action) → nouvel état. */
fun reduceMonitor(state: MonitorUiState, action: MonitorAction): MonitorUiState = when (action) {
    is MonitorAction.PollStarted -> state.copy(
        loading = true,
        refreshing = action.manual,
    )

    is MonitorAction.Loaded -> state.copy(
        snapshot = action.snapshot,
        loading = false,
        refreshing = false,
        error = null,
        notConfigured = false,
        unauthorized = false,
        lastSuccessAt = action.at,
        consecutiveFailures = 0,
    )

    // Une erreur transitoire conserve l'instantané précédent (jamais d'écran
    // vidé sur une coupure réseau) ; seuls 503 et 401 changent le mode d'échec.
    is MonitorAction.Failed -> state.copy(
        loading = false,
        refreshing = false,
        error = action.message,
        notConfigured = action.code == 503,
        unauthorized = action.code == 401,
        consecutiveFailures = state.consecutiveFailures + 1,
    )

    is MonitorAction.PollingChanged -> state.copy(
        polling = action.polling,
        loading = if (action.polling) state.loading else false,
        refreshing = if (action.polling) state.refreshing else false,
    )

    is MonitorAction.ErrorDismissed -> state.copy(error = null)
}
