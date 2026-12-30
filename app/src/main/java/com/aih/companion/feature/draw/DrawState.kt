package com.aih.companion.feature.draw

/** Phase courante de l'onglet Dessin. */
enum class DrawStatus {
    /** Aucun lien ouvert : écran de saisie (scan du QR code / collage du lien). */
    NO_LINK,

    /** Page de dessin en cours de chargement dans la WebView. */
    LOADING,

    /** Page de dessin affichée : l'utilisateur dessine puis envoie. */
    READY,

    /** Échec (lien refusé, page expirée 410, réseau) : écran d'erreur + réessai. */
    ERROR,
}

/** Causes d'échec de la page de dessin (messages français prêts à afficher). */
enum class DrawFailure(val message: String) {
    /** Jeton déjà consommé ou TTL écoulé : la page répond 410. */
    EXPIRED(
        "Ce lien de dessin a expiré ou a déjà été utilisé (410). " +
            "Relance la node AIH Phone Canvas pour obtenir un nouveau QR code."
    ),

    /**
     * 503 du RELAIS AI-Helper : l'URL du pack ComfyUI (``comfy_base_url``)
     * n'est pas configurée côté AI-Helper — c'est l'état NORMAL d'un relais
     * installé mais pas encore branché sur le pack.
     */
    RELAY_NOT_CONFIGURED(
        "Le relais AI-Helper n'est pas configuré : l'« URL du pack ComfyUI » " +
            "(comfy_base_url) manque côté serveur. Renseigne-la dans " +
            "Admin → Global → Relais ComfyUI, ou ouvre le lien direct de la node."
    ),

    /** Le relais répond, mais le pack est injoignable (hôte mort, portail…). */
    PACK_UNREACHABLE(
        "Le relais AI-Helper répond, mais le pack ComfyUI n'est pas joignable " +
            "depuis lui (hôte hors ligne ou protégé par un portail de connexion)."
    ),

    /** Le pack (ou le relais) n'a pas répondu dans le délai imparti. */
    PACK_TIMEOUT("Le serveur ComfyUI n'a pas répondu à temps : réessaie dans un instant."),

    /** Le pack a répondu autre chose que la page (statut inattendu, 5xx…). */
    PACK_UNEXPECTED(
        "Le serveur ComfyUI a répondu par une erreur : vérifie le pack et " +
            "l'URL du pack configurée côté AI-Helper."
    ),

    /** 401/403 : un portail de connexion (Authentik) a intercepté le chemin. */
    ACCESS_DENIED(
        "Accès refusé par un portail de connexion (Authentik ?) : le chemin de la " +
            "page de dessin doit être exempté d'authentification."
    ),

    /** 503/502 d'un intermédiaire (reverse proxy) sur un lien direct vers le pack. */
    UNAVAILABLE(
        "Le serveur qui héberge la page de dessin est momentanément indisponible " +
            "(proxy ou pack arrêté ?)."
    ),

    /** Réponse HTTP en erreur autre que 410 (404, 5xx…). */
    HTTP("Le serveur a refusé la page de dessin."),

    /** Serveur injoignable (réseau coupé, Wi-Fi différent, serveur arrêté). */
    NETWORK("Page de dessin injoignable : vérifie que le téléphone est sur le même réseau que le serveur."),

    /** Échec de rendu de la page (erreur de chargement générique). */
    PAGE("La page de dessin n'a pas pu s'afficher."),
}

/**
 * Motifs machine que le relais AI-Helper pose dans l'en-tête ``X-AIH-Reason``
 * (cf. ``backend/routes/comfy.py``, constantes ``REASON_*``).
 */
object DrawReason {
    const val TOKEN_INVALID = "token_invalid"
    const val RELAY_NOT_CONFIGURED = "relay_not_configured"
    const val PACK_UNREACHABLE = "pack_unreachable"
    const val PACK_TIMEOUT = "pack_timeout"
    const val PACK_REDIRECT = "pack_redirect"
    const val PACK_STATUS = "pack_status"
    const val PACK_TOO_LARGE = "pack_too_large"
}

/**
 * Message affiché pour une réponse HTTP en erreur de la page de dessin.
 *
 * Le MOTIF vient d'abord de [reason] (en-tête ``X-AIH-Reason`` du relais,
 * l'information la plus sûre) ; à défaut, du code seul et de [relayed] (un
 * 503 sur le relais = « pas d'URL de pack configurée », un 503 en direct =
 * proxy/portail devant le pack). Le code reste en fin de message pour le
 * diagnostic.
 */
fun drawHttpErrorMessage(code: Int, relayed: Boolean, reason: String?): String {
    if (code == 410) return DrawFailure.EXPIRED.message
    val failure = when (reason?.trim()?.lowercase()) {
        DrawReason.RELAY_NOT_CONFIGURED -> DrawFailure.RELAY_NOT_CONFIGURED
        DrawReason.PACK_UNREACHABLE, DrawReason.PACK_REDIRECT -> DrawFailure.PACK_UNREACHABLE
        DrawReason.PACK_TIMEOUT -> DrawFailure.PACK_TIMEOUT
        DrawReason.PACK_TOO_LARGE, DrawReason.PACK_STATUS -> DrawFailure.PACK_UNEXPECTED
        DrawReason.TOKEN_INVALID -> DrawFailure.HTTP
        else -> when (code) {
            401, 403 -> DrawFailure.ACCESS_DENIED
            502, 503 -> if (relayed) {
                if (code == 503) DrawFailure.RELAY_NOT_CONFIGURED else DrawFailure.PACK_UNREACHABLE
            } else {
                DrawFailure.UNAVAILABLE
            }
            504 -> DrawFailure.PACK_TIMEOUT
            else -> DrawFailure.HTTP
        }
    }
    return "${failure.message} (HTTP $code)"
}

/**
 * État de l'onglet Dessin. Aucune référence Android : tout est testable en JVM.
 */
data class DrawState(
    val status: DrawStatus = DrawStatus.NO_LINK,
    /** Lien normalisé en cours d'ouverture (null hors WebView). */
    val url: String? = null,
    /** Jeton de session extrait du lien. */
    val token: String? = null,
    /** Dernier lien valide (mémoire de réouverture rapide). */
    val lastUrl: String? = null,
    /** Message à afficher (erreur de lien, 410, réseau, caméra indisponible). */
    val message: String? = null,
    /** Texte du champ « coller le lien ». */
    val pasted: String = "",
    /** Langue `l=` du lien courant (fr par défaut). */
    val language: String = DrawLink.DEFAULT_LANG,
) {
    /** La WebView (et son voile de chargement) n'est composée que là. */
    val webVisible: Boolean
        get() = url != null && (status == DrawStatus.LOADING || status == DrawStatus.READY)

    /** Écran de saisie du lien (avec un éventuel message). */
    val linkEntryVisible: Boolean get() = !webVisible
}

/** Évènements de l'onglet Dessin. */
sealed class DrawEvent {
    /** Restauration de la dernière URL mémorisée (au démarrage). */
    data class Restore(val lastUrl: String?) : DrawEvent()

    /** Saisie dans le champ « coller le lien ». */
    data class DraftChanged(val text: String) : DrawEvent()

    /** Ouverture d'un lien (QR scanné ou collé). */
    data class Open(val raw: String) : DrawEvent()

    /** La WebView a fini de charger la page (page de dessin affichée). */
    object PageLoaded : DrawEvent()

    /** La WebView a reçu une réponse HTTP en erreur pour la page principale. */
    data class PageHttpError(val code: Int, val reason: String? = null) : DrawEvent()

    /** La WebView n'a pas pu joindre le serveur / charger la page. */
    object PageNetworkError : DrawEvent()

    /** Le jeton a été consommé (envoi réussi) ou expiré : la page est périmée. */
    object PageExpired : DrawEvent()

    /** Retour à l'écran de saisie du lien. */
    object Close : DrawEvent()

    /** Réessai du chargement du lien courant. */
    object Retry : DrawEvent()

    /** Scan impossible (caméra refusée ou absente). */
    object ScanUnavailable : DrawEvent()
}

/** Réduction pure : (état, évènement) → nouvel état. */
fun reduceDraw(state: DrawState, event: DrawEvent): DrawState = when (event) {
    is DrawEvent.Restore -> {
        val restored = event.lastUrl?.let { DrawLink.normalize(it) }
        state.copy(lastUrl = restored, language = DrawLink.languageOf(restored))
    }

    is DrawEvent.DraftChanged -> state.copy(pasted = event.text)

    is DrawEvent.Open -> when (val result = DrawLink.validate(event.raw)) {
        is DrawLinkResult.Valid -> state.copy(
            status = DrawStatus.LOADING,
            url = result.url,
            token = result.token,
            lastUrl = result.url,
            language = DrawLink.languageOf(result.url),
            message = null,
            pasted = "",
        )

        // Lien refusé : ni la WebView ni le dernier lien ne changent.
        is DrawLinkResult.Invalid -> state.copy(message = result.message)
    }

    is DrawEvent.PageLoaded -> when (state.status) {
        DrawStatus.LOADING, DrawStatus.READY -> state.copy(status = DrawStatus.READY, message = null)
        else -> state
    }

    is DrawEvent.PageHttpError -> if (state.url == null) {
        state
    } else {
        state.copy(
            status = DrawStatus.ERROR,
            message = drawHttpErrorMessage(
                code = event.code,
                relayed = DrawLink.isRelayed(state.url),
                reason = event.reason,
            ),
        )
    }

    is DrawEvent.PageNetworkError -> if (state.url == null) {
        state
    } else {
        state.copy(status = DrawStatus.ERROR, message = DrawFailure.NETWORK.message)
    }

    is DrawEvent.PageExpired -> if (state.url == null) {
        state
    } else {
        state.copy(status = DrawStatus.ERROR, message = DrawFailure.EXPIRED.message)
    }

    is DrawEvent.Close -> state.copy(
        status = DrawStatus.NO_LINK,
        url = null,
        token = null,
        message = null,
    )

    is DrawEvent.Retry -> if (state.url == null) {
        state
    } else {
        state.copy(status = DrawStatus.LOADING, message = null)
    }

    is DrawEvent.ScanUnavailable -> state.copy(
        message = "Scan du QR code indisponible (caméra refusée ou absente). " +
            "Collez le lien affiché sous le QR code de la node.",
    )
}
