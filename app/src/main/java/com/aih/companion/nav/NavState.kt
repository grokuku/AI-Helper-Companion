package com.aih.companion.nav

/**
 * Navigation par état (pas de navigation-compose : le socle est figé sur
 * Compose 1.5.0). Toute la logique est dans [reduce], pure et testable en JVM.
 */
enum class AppTab(val key: String, val label: String) {
    GALLERY("gallery", "Galerie"),
    CHAT("chat", "Chat"),
    DRAW("draw", "Dessin"),
    MONITOR("monitor", "Monitoring");

    companion object {
        fun fromKey(raw: String?): AppTab =
            values().firstOrNull { it.key == raw } ?: GALLERY
    }
}

/** État de la garde d'entrée (accès à l'application). */
enum class AuthGate {
    /** Vérification en cours (health + auth/me). */
    CHECKING,

    /** Clé acceptée : l'application est utilisable. */
    AUTHORIZED,

    /** URL ou clé absente des préférences. */
    MISSING_CONFIG,

    /** Le serveur répond 401 : clé refusée. */
    UNAUTHORIZED,

    /** Serveur injoignable ou réponse inattendue. */
    FAILED,
}

data class NavState(
    val tab: AppTab = AppTab.GALLERY,
    val showSettings: Boolean = false,
    val gate: AuthGate = AuthGate.CHECKING,
) {
    /** Les onglets ne sont visibles que dans l'application, hors Réglages. */
    val tabsVisible: Boolean get() = gate == AuthGate.AUTHORIZED && !showSettings

    /** Réglages forcés quand l'accès n'est pas autorisé (aucune sortie possible). */
    val settingsLocked: Boolean get() = gate != AuthGate.AUTHORIZED

    /** Vrai pendant la vérification initiale / les tests de connexion. */
    val busy: Boolean get() = gate == AuthGate.CHECKING
}

sealed class NavAction {
    data class SelectTab(val tab: AppTab) : NavAction()
    object OpenSettings : NavAction()
    object CloseSettings : NavAction()
    object CheckStarted : NavAction()
    data class CheckResult(val gate: AuthGate) : NavAction()
}

/** Réduction pure : (état courant, action) → nouvel état. */
fun reduce(state: NavState, action: NavAction): NavState = when (action) {
    is NavAction.SelectTab -> state.copy(
        tab = action.tab,
        showSettings = if (state.gate == AuthGate.AUTHORIZED) false else state.showSettings,
    )

    is NavAction.OpenSettings -> state.copy(showSettings = true)

    is NavAction.CloseSettings ->
        if (state.gate == AuthGate.AUTHORIZED) state.copy(showSettings = false) else state

    is NavAction.CheckStarted ->
        if (state.gate == AuthGate.AUTHORIZED) state else state.copy(gate = AuthGate.CHECKING)

    is NavAction.CheckResult ->
        if (action.gate == AuthGate.AUTHORIZED) {
            // Un test réussi depuis les Réglages déjà ouverts les referme ;
            // depuis l'écran de garde, il ouvre l'application.
            val keepSettings = state.gate == AuthGate.AUTHORIZED && state.showSettings
            state.copy(gate = AuthGate.AUTHORIZED, showSettings = keepSettings)
        } else {
            // Garde : Réglages forcés, onglets masqués.
            state.copy(gate = action.gate, showSettings = true)
        }
}
