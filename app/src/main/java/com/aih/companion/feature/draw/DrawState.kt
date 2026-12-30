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

    /** Réponse HTTP en erreur autre que 410 (404, 5xx…). */
    HTTP("Le serveur a refusé la page de dessin."),

    /** Serveur injoignable (réseau coupé, Wi-Fi différent, serveur arrêté). */
    NETWORK("Page de dessin injoignable : vérifie que le téléphone est sur le même réseau que le serveur."),

    /** Échec de rendu de la page (erreur de chargement générique). */
    PAGE("La page de dessin n'a pas pu s'afficher."),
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
    data class PageHttpError(val code: Int) : DrawEvent()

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
        val failure = if (event.code == 410) DrawFailure.EXPIRED else DrawFailure.HTTP
        state.copy(
            status = DrawStatus.ERROR,
            message = if (event.code == 410) failure.message else "${failure.message} (HTTP ${event.code})",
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
