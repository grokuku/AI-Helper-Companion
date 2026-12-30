package com.aih.companion.feature.settings

/**
 * Phase de l'appairage par QR code (écran Réglages).
 *
 * Toute la logique de transition est dans [reducePair] (pure, testée en JVM) ;
 * la persistance des préférences n'a lieu QUE sur [PairEvent.Verified] (voir
 * `AppViewModel`), jamais avant la vérification `GET /api/auth/me`.
 */
enum class PairStatus {
    /** Aucun QR scanné (ou message effacé). */
    IDLE,

    /** QR valide : les champs sont pré-remplis, la vérification va partir. */
    PARSED,

    /** `GET /api/auth/me` en vol avec le jeton du QR. */
    VERIFYING,

    /** Jeton accepté : préférences enregistrées, application autorisée. */
    SAVED,

    /** QR refusé, clé refusée (401), serveur injoignable ou caméra indisponible. */
    FAILED,
}

/**
 * État d'appairage affiché dans les Réglages.
 *
 * @property payload payload validé (pré-remplissage des champs, jamais écrit
 *   dans les préférences avant la vérification).
 * @property message message affiché (succès ou erreur selon [status]).
 */
data class PairState(
    val status: PairStatus = PairStatus.IDLE,
    val payload: PairPayload? = null,
    val message: String? = null,
) {
    /** Vrai pendant la vérification du jeton scanné. */
    val busy: Boolean get() = status == PairStatus.VERIFYING

    /** Message d'erreur à afficher (vide sinon). */
    val error: String? get() = if (status == PairStatus.FAILED) message else null

    /** Message de succès à afficher (vide sinon). */
    val success: String? get() = if (status == PairStatus.SAVED) message else null

    /** Champs à pré-remplir dans le formulaire (payload validé seulement). */
    val draft: PairPayload? get() = payload
}

/** Messages de l'appairage (regroupés pour être testés sans littéraux dispersés). */
object PairMessages {
    const val CAMERA_DENIED =
        "Permission caméra refusée : autorisez la caméra pour scanner le QR d'appairage, " +
            "ou saisissez l'URL et la clé à la main."

    const val SCANNER_UNAVAILABLE =
        "Scanner indisponible sur cet appareil : saisissez l'URL et la clé à la main."

    const val UNAUTHORIZED = "Clé refusée par le serveur (401) : le QR a peut-être expiré."

    const val UNREACHABLE = "Serveur injoignable"

    fun success(payload: PairPayload): String = "Connecté à ${payload.hostLabel}"
}

/** Évènements d'appairage. */
sealed class PairEvent {

    /** Contenu scanné refusé par le parser. */
    data class Rejected(val message: String) : PairEvent()

    /** QR valide : pré-remplissage des champs puis vérification. */
    data class Parsed(val payload: PairPayload) : PairEvent()

    /** La vérification `GET /api/auth/me` part. */
    object VerifyStarted : PairEvent()

    /** Jeton accepté (200) : préférences enregistrées. */
    object Verified : PairEvent()

    /** Vérification en échec (401, réseau…) : configuration inchangée. */
    data class VerifyFailed(val message: String) : PairEvent()

    /** Scan annulé (retour) : aucun message, configuration inchangée. */
    object Cancelled : PairEvent()

    /** Permission caméra refusée. */
    object CameraDenied : PairEvent()

    /** Aucune activité de capture disponible sur l'appareil. */
    object ScannerUnavailable : PairEvent()

    /** Efface le message affiché. */
    object Dismissed : PairEvent()
}

/** Réduction pure : (état courant, évènement) → nouvel état. */
fun reducePair(state: PairState, event: PairEvent): PairState = when (event) {
    is PairEvent.Rejected -> PairState(status = PairStatus.FAILED, message = event.message)

    is PairEvent.Parsed -> PairState(status = PairStatus.PARSED, payload = event.payload)

    is PairEvent.VerifyStarted -> state.copy(status = PairStatus.VERIFYING, message = null)

    is PairEvent.Verified -> {
        val payload = state.payload
        if (payload == null) {
            state
        } else {
            state.copy(status = PairStatus.SAVED, message = PairMessages.success(payload))
        }
    }

    // Échec de vérification : le payload reste en place (champs pré-remplis,
    // l'utilisateur peut corriger) mais AUCUNE préférence n'est écrite.
    is PairEvent.VerifyFailed -> state.copy(status = PairStatus.FAILED, message = event.message)

    // Annulation du scan : on abandonne un payload seulement s'il n'a pas
    // encore été vérifié ; un message de succès ou d'échec reste affiché.
    is PairEvent.Cancelled ->
        if (state.status == PairStatus.PARSED) {
            state.copy(status = PairStatus.IDLE, payload = null, message = null)
        } else {
            state
        }

    is PairEvent.CameraDenied ->
        state.copy(status = PairStatus.FAILED, message = PairMessages.CAMERA_DENIED)

    is PairEvent.ScannerUnavailable ->
        state.copy(status = PairStatus.FAILED, message = PairMessages.SCANNER_UNAVAILABLE)

    is PairEvent.Dismissed ->
        if (state.busy) state else PairState()
}
