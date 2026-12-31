package com.aih.companion.feature.draw

/** Phase courante de l'onglet Dessin. */
enum class DrawStatus {
    /** Aucun lien ouvert : écran de saisie (scan du QR code / collage du lien). */
    NO_LINK,

    /**
     * Résolution en cours : on sonde le pack ComfyUI local (`≤ ~2,5 s`) AVANT
     * d'ouvrir la session, pour choisir entre direct et relais.
     */
    RESOLVING,

    /** Session de dessin en cours de chargement (cible + image de départ). */
    LOADING,

    /** Canvas natif affiché : l'utilisateur dessine puis envoie (multi-envoi). */
    READY,

    /** Échec (lien refusé, session expirée 410, réseau) : écran d'erreur + réessai. */
    ERROR,
}

/** Mode de connexion de la session de dessin. */
enum class DrawMode(val label: String) {
    /** Relais AI-Helper (URL du QR code) ou tunnel : joignable de partout. */
    RELAY("relais"),

    /** Pack ComfyUI joint directement, sur le même réseau que le téléphone. */
    DIRECT("direct"),
}

/** Messages DISCRETS affichés quand l'app change de mode (bascule). */
object DrawNotice {
    /** La sonde du pack local n'a pas répondu 200 → repli sur le relais. */
    const val DIRECT_FAILED =
        "Le pack ComfyUI n'a pas répondu en direct : passage par le relais AI-Helper."

    /**
     * Sonde du pack en échec, avec l'ADRESSE testée : l'utilisateur doit savoir
     * quelle adresse a été tentée (faute de frappe, port, VPN coupé…).
     */
    fun directFailed(base: String?): String {
        val clean = base?.trim().orEmpty()
        if (clean.isEmpty()) return DIRECT_FAILED
        return "Le pack ComfyUI n'a pas répondu à l'adresse $clean " +
            "(adresse injoignable ou délai dépassé) : passage par le relais AI-Helper."
    }

    /**
     * Mode « Direct ComfyUI » (direct SEULEMENT) : le pack n'a pas répondu à
     * [base]. Aucun repli n'est possible — l'utilisateur voit l'adresse testée.
     */
    fun directUnreachable(base: String?): String {
        val clean = base?.trim().orEmpty()
        val where = if (clean.isEmpty()) "l'adresse saisie dans les Réglages" else clean
        return "Le pack ComfyUI est injoignable à l'adresse $where (aucune réponse ou délai dépassé). " +
            "Le mode « Direct ComfyUI » ne bascule pas sur le relais AI-Helper : " +
            "vérifie l'adresse du pack et que le téléphone est sur le même réseau."
    }

    /** Mode « Direct ComfyUI » sans adresse de pack : rien à tenter, aucun repli. */
    const val DIRECT_NEEDS_BASE =
        "Le mode « Direct ComfyUI » exige l'adresse du pack : renseigne-la dans les Réglages " +
        "(section « Dessin »), ou choisis « Auto » / « Proxy AI-Helper »."

    /** Direct déjà connu KO sur ce réseau (mémorisé 5 min) → relais d'emblée. */
    const val DIRECT_KO =
        "Connexion directe au pack indisponible à l'instant : passage par le relais AI-Helper."

    /** Adresse du pack saisie dans les Réglages refusée → relais. */
    const val BAD_BASE =
        "Adresse du pack ComfyUI invalide dans les Réglages : passage par le relais AI-Helper."

    /** Bascule automatique direct → relais (échec réseau, certificat refusé ou chien de garde). */
    const val FALLBACK_RELAY =
        "Connexion directe impossible : passage par le relais AI-Helper."

    /** Bascule automatique relais → direct (502/504 : le relais n'atteint pas le pack). */
    const val FALLBACK_DIRECT =
        "Le relais n'atteint pas le pack ComfyUI : tentative directe sur le réseau local."
}

/** Causes d'échec de l'ouverture du dessin (messages français prêts à afficher). */
enum class DrawFailure(val message: String) {
    /** Session expirée ou inconnue : le pack répond 410. */
    EXPIRED(
        "Cette session de dessin a expiré (410). " +
            "Relance la node AIHImageCanvas (bouton « Dessiner sur le téléphone ») " +
            "pour obtenir un nouveau QR code."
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

    /**
     * 412 du relais : aucune configuration ComfyUI pour CE compte (le pack de
     * l'utilisateur n'est pas enregistré côté AI-Helper).
     */
    USER_NOT_CONFIGURED(
        "Aucune adresse de pack ComfyUI n'est enregistrée pour ce compte côté " +
            "AI-Helper : renseigne-la dans Paramètres ▸ ComfyUI, ou ouvre le lien " +
            "direct de la node."
    ),

    /**
     * 403 ``host_forbidden`` : l'adresse du pack enregistrée côté AI-Helper
     * est refusée par la politique anti-SSRF (http ou hôte privé interdit).
     */
    HOST_FORBIDDEN(
        "L'adresse du pack ComfyUI enregistrée dans AI-Helper est refusée (http ou " +
            "adresse privée interdits). Indique l'adresse du pack dans les Réglages " +
            "de l'app (mode direct), ou demande à l'admin d'autoriser les hôtes " +
            "privés (comfy_allow_private_hosts)."
    ),

    /**
     * 404 ``token_unknown`` : le jeton n'existe pas (ou plus) côté relais —
     * node relancée, QR périmé, ou jeton d'un autre compte.
     */
    TOKEN_UNKNOWN(
        "Ce lien de dessin n'existe pas (ou plus) côté relais AI-Helper (404) : " +
            "relance la node AIHImageCanvas (bouton « Dessiner sur le téléphone ») " +
            "pour obtenir un nouveau QR code."
    ),

    /** Le pack est injoignable depuis le relais (hôte mort, portail…). */
    PACK_UNREACHABLE(
        "Le relais AI-Helper répond, mais le pack ComfyUI n'est pas joignable " +
            "depuis lui (hôte hors ligne ou protégé par un portail de connexion)."
    ),

    /** Le pack (ou le relais) n'a pas répondu dans le délai imparti. */
    PACK_TIMEOUT("Le serveur ComfyUI n'a pas répondu à temps : réessaie dans un instant."),

    /** Le pack a répondu autre chose que la réponse attendue (statut inattendu, 5xx…). */
    PACK_UNEXPECTED(
        "Le serveur ComfyUI a répondu par une erreur : vérifie le pack et " +
            "l'URL du pack configurée côté AI-Helper."
    ),

    /** Le pack refuse l'image envoyée : au-delà de sa taille maximale (413). */
    PACK_TOO_LARGE(
        "L'image dépasse la taille maximale acceptée par le pack ComfyUI (413) : " +
            "réduis la résolution du canvas et renvoie."
    ),

    /** 401/403 : un portail de connexion (Authentik) a intercepté le chemin. */
    ACCESS_DENIED(
        "Accès refusé par un portail de connexion (Authentik ?) : le chemin du " +
            "dessin (/api/comfy/draw/) doit être exempté d'authentification."
    ),

    /** 503/502 d'un intermédiaire (reverse proxy) sur un lien direct vers le pack. */
    UNAVAILABLE(
        "Le serveur qui héberge le relais de dessin est momentanément indisponible " +
            "(proxy ou pack arrêté ?)."
    ),

    /** Réponse HTTP en erreur autre que 410 (404, 5xx…). */
    HTTP("Le serveur a refusé la session de dessin."),

    /**
     * 404 sur le PACK joints en DIRECT : le jeton n'existe plus dans le pack
     * (node relancée, QR périmé) ou l'adresse des Réglages ne désigne pas le
     * bon ComfyUI (port, machine, chemin).
     */
    NOT_FOUND_DIRECT(
        "Le pack ComfyUI n'a pas trouvé cette session (404) : le QR code a " +
            "expiré (node relancée ?) ou l'adresse du pack saisie dans les " +
            "Réglages ne désigne pas ce ComfyUI."
    ),

    /** Serveur injoignable (réseau coupé, Wi-Fi différent, serveur arrêté). */
    NETWORK("Serveur de dessin injoignable : vérifie que le téléphone est sur le même réseau que le serveur."),

    /** Échec d'ouverture du dessin (erreur générique). */
    PAGE("Le dessin n'a pas pu s'ouvrir."),

    /**
     * Le pack a DÉCLARÉ ne pas avoir pu ouvrir son tunnel vers AI-Helper (clé
     * API / URL du serveur absents côté pack, ou ComfyUI introuvable) : aucun
     * repli HTTP n'existe, il faut corriger les réglages du pack.
     */
    TUNNEL_NOT_STARTED(
        "Le pack ComfyUI n'a pas pu ouvrir le tunnel vers AI-Helper : renseigne " +
            "l'URL du serveur et la clé API dans Paramètres ▸ AIH · Compte du pack, " +
            "vérifie que ComfyUI tourne, puis relance le QR code."
    ),

    /**
     * Aucun pack n'écoute le tunnel pour ce compte (tunnel non enregistré ou
     * plus aucun long-poll en attente) : la node n'est pas ouverte.
     */
    TUNNEL_INACTIVE(
        "Le pack ComfyUI n'est pas branché au tunnel AI-Helper : aucun pack n'écoute " +
            "le tunnel pour ce compte. Ouvre la node AIHImageCanvas (bouton " +
            "« Dessiner sur le téléphone »), vérifie que ComfyUI tourne, puis " +
            "relance le QR code."
    ),

    /** Le pack écoute le tunnel mais n'a pas rendu son résultat dans le délai. */
    TUNNEL_TIMEOUT(
        "Le pack ComfyUI n'a pas répondu à temps par le tunnel AI-Helper : réessaie " +
            "dans un instant (si cela dure, vérifie que ComfyUI tourne et relance le " +
            "QR code)."
    ),

    /** File du tunnel pleine (trop de requêtes en attente pour ce pack). */
    TUNNEL_BUSY(
        "Le pack ComfyUI est occupé (file du tunnel AI-Helper pleine) : réessaie " +
            "dans un instant."
    ),

    /** Le pack a refusé la requête relayée par le tunnel (403). */
    TUNNEL_DENIED(
        "Le pack ComfyUI a refusé la requête relayée par le tunnel AI-Helper (403) : " +
            "vérifie la session de la node puis relance le QR code."
    ),

    /** Corps de la requête (ou réponse) au-delà du plafond du tunnel (16 Mio). */
    TUNNEL_BODY_TOO_LARGE(
        "L'image dépasse le plafond du tunnel AI-Helper (16 Mio) : réduis la " +
            "résolution du canvas et renvoie."
    ),

    /**
     * La session n'a pas fini de s'ouvrir au bout du délai (serveur muet, moteur
     * bloqué, réseau à moitié ouvert) : mieux vaut un message qu'un écran vide.
     */
    TIMEOUT(
        "La session de dessin ne s'est pas ouverte à temps : vérifie que le " +
            "téléphone joint le serveur, puis réessaie."
    ),
}

/**
 * Motifs machine que le relais AI-Helper pose dans l'en-tête ``X-AIH-Reason``
 * (cf. ``backend/routes/comfy.py``, constantes ``REASON_*``).
 */
object DrawReason {
    const val TOKEN_INVALID = "token_invalid"
    const val TOKEN_UNKNOWN = "token_unknown"
    const val RELAY_NOT_CONFIGURED = "relay_not_configured"
    const val USER_NOT_CONFIGURED = "user_not_configured"
    const val HOST_FORBIDDEN = "host_forbidden"
    const val PACK_UNREACHABLE = "pack_unreachable"
    const val PACK_TIMEOUT = "pack_timeout"
    const val PACK_REDIRECT = "pack_redirect"
    const val PACK_STATUS = "pack_status"
    const val PACK_TOO_LARGE = "pack_too_large"
    const val TUNNEL_NOT_STARTED = "tunnel_not_started"
    const val TUNNEL_INACTIVE = "tunnel_inactive"
    const val TUNNEL_TIMEOUT = "tunnel_timeout"
    const val TUNNEL_BUSY = "tunnel_busy"
    const val TUNNEL_DENIED = "tunnel_denied"
    const val TUNNEL_BODY_TOO_LARGE = "tunnel_body_too_large"
}

/**
 * Message affiché pour une réponse HTTP en erreur de l'ouverture du dessin.
 *
 * Le MOTIF vient d'abord de [reason] (en-tête ``X-AIH-Reason`` du relais,
 * l'information la plus sûre) ; à défaut, du code seul et de [relayed] (un
 * 503 sur le relais = « pas d'URL de pack configurée », un 503 en direct =
 * proxy/portail devant le pack ; un 404 en direct = jeton inconnu du pack).
 *
 * Le message du SERVEUR ([detail] : corps ``{"error": "…"}``) passe EN
 * PREMIER quand il apprend quelque chose : côté relais, ces textes sont
 * ACTIONNABLES (« renseignez l'URL du serveur et la clé API… », « ouvrez la
 * node… ») et les enterrer dans un « Détail : … » final priverait
 * l'utilisateur de la marche à suivre. Le résumé de l'app suit en explication,
 * et le code reste en fin de message pour le diagnostic.
 */
fun drawHttpErrorMessage(
    code: Int,
    relayed: Boolean,
    reason: String?,
    detail: String? = null,
): String {
    if (code == 410) return DrawFailure.EXPIRED.message
    val failure = when (reason?.trim()?.lowercase()) {
        DrawReason.TOKEN_INVALID -> DrawFailure.HTTP
        DrawReason.TOKEN_UNKNOWN -> DrawFailure.TOKEN_UNKNOWN
        DrawReason.RELAY_NOT_CONFIGURED -> DrawFailure.RELAY_NOT_CONFIGURED
        DrawReason.USER_NOT_CONFIGURED -> DrawFailure.USER_NOT_CONFIGURED
        DrawReason.HOST_FORBIDDEN -> DrawFailure.HOST_FORBIDDEN
        DrawReason.PACK_UNREACHABLE, DrawReason.PACK_REDIRECT -> DrawFailure.PACK_UNREACHABLE
        DrawReason.PACK_TIMEOUT -> DrawFailure.PACK_TIMEOUT
        DrawReason.PACK_TOO_LARGE -> DrawFailure.PACK_TOO_LARGE
        DrawReason.PACK_STATUS -> DrawFailure.PACK_UNEXPECTED
        DrawReason.TUNNEL_NOT_STARTED -> DrawFailure.TUNNEL_NOT_STARTED
        DrawReason.TUNNEL_INACTIVE -> DrawFailure.TUNNEL_INACTIVE
        DrawReason.TUNNEL_TIMEOUT -> DrawFailure.TUNNEL_TIMEOUT
        DrawReason.TUNNEL_BUSY -> DrawFailure.TUNNEL_BUSY
        DrawReason.TUNNEL_DENIED -> DrawFailure.TUNNEL_DENIED
        DrawReason.TUNNEL_BODY_TOO_LARGE -> DrawFailure.TUNNEL_BODY_TOO_LARGE
        else -> when (code) {
            401, 403 -> DrawFailure.ACCESS_DENIED
            404 -> if (relayed) DrawFailure.HTTP else DrawFailure.NOT_FOUND_DIRECT
            502, 503 -> if (relayed) {
                if (code == 503) DrawFailure.RELAY_NOT_CONFIGURED else DrawFailure.PACK_UNREACHABLE
            } else {
                DrawFailure.UNAVAILABLE
            }
            504 -> DrawFailure.PACK_TIMEOUT
            else -> DrawFailure.HTTP
        }
    }
    val cause = detail?.trim().orEmpty()
    return when {
        cause.isEmpty() -> "${failure.message} (HTTP $code)"
        failure.message.contains(cause, ignoreCase = true) -> "${failure.message} (HTTP $code)"
        // Le message du serveur (actionnable) d'abord, le résumé ensuite.
        else -> "$cause\n${failure.message} (HTTP $code)"
    }
}

/**
 * Message d'un échec RÉSEAU (aucune réponse) : dit OÙ (relais AI-Helper ou pack
 * en direct, avec l'adresse visée) ET POURQUOI ([detail] : hôte/port refusé,
 * timeout, TLS…). Sans le détail, un refus de connexion et un délai dépassé
 * sont indiscernables à l'écran.
 */
fun drawNetworkErrorMessage(url: String?, detail: String? = null, relayed: Boolean = DrawLink.isRelayed(url)): String {
    val base = DrawLink.baseOf(url)
    val where = if (relayed) "relais AI-Helper" else "pack ComfyUI"
    val head = if (base != null) {
        "Serveur de dessin injoignable ($where $base) : vérifie que le téléphone est " +
            "sur le même réseau que le serveur et que son adresse dans les Réglages est la bonne."
    } else {
        DrawFailure.NETWORK.message
    }
    val cause = detail?.trim().orEmpty()
    return if (cause.isEmpty()) head else "$head Cause : $cause"
}

/**
 * État de l'onglet Dessin. Aucune référence Android : tout est testable en JVM.
 */
data class DrawState(
    val status: DrawStatus = DrawStatus.NO_LINK,
    /** Lien normalisé de la session ouverte (null hors session). */
    val url: String? = null,
    /** Jeton de session extrait du lien. */
    val token: String? = null,
    /** Dernier lien valide (mémoire de réouverture rapide). */
    val lastUrl: String? = null,
    /** Message à afficher (erreur de lien, 410, réseau, caméra indisponible). */
    val message: String? = null,
    /** Texte du champ « coller le lien ». */
    val pasted: String = "",
    /**
     * Langue `l=` des anciens QR codes (défaut : [DrawLink.LEGACY_LANG]). La page
     * web du pack a disparu : le paramètre est conservé dans le lien normalisé
     * mais n'a plus d'effet sur le dessin natif (en français).
     */
    val language: String = DrawLink.LEGACY_LANG,
    /** Mode de l'URL courante (null tant qu'aucune URL n'est choisie). */
    val mode: DrawMode? = null,
    /** Lien du QR (relais AI-Helper) : cible du repli quand le direct échoue. */
    val relayUrl: String? = null,
    /** Cible DIRECTE connue pour ce jeton : cible du repli quand le relais échoue (502/504). */
    val directUrl: String? = null,
    /** Vrai quand la bascule automatique a déjà eu lieu pour ce lien (UNE seule). */
    val switched: Boolean = false,
    /** Message discret de bascule (affiché pendant le chargement). */
    val notice: String? = null,
    /**
     * Vrai en mode « Direct ComfyUI » (direct SEULEMENT) : AUCUNE bascule vers le
     * relais AI-Helper, même si le pack ne répond pas — l'erreur est franche.
     */
    val directOnly: Boolean = false,
) {
    /** L'écran de dessin NATIF (canvas Compose) n'est monté que là. */
    val canvasVisible: Boolean
        get() = url != null && (status == DrawStatus.LOADING || status == DrawStatus.READY)

    /** Résolution en cours (sonde du pack) : ni saisie ni canvas. */
    val resolving: Boolean get() = status == DrawStatus.RESOLVING

    /** Écran de saisie du lien (avec un éventuel message). */
    val linkEntryVisible: Boolean get() = !canvasVisible && !resolving
}

/** Évènements de l'onglet Dessin. */
sealed class DrawEvent {
    /** Restauration de la dernière URL mémorisée (au démarrage). */
    data class Restore(val lastUrl: String?) : DrawEvent()

    /** Saisie dans le champ « coller le lien ». */
    data class DraftChanged(val text: String) : DrawEvent()

    /**
     * Ouverture d'un lien (QR scanné ou collé).
     *
     * @param resolve vrai pour RÉSOUDRE avant d'ouvrir la session (sonde du pack
     *   local → direct ou relais) : l'écran passe alors par [DrawStatus.RESOLVING].
     * @param directOnly vrai en mode « Direct ComfyUI » : le relais AI-Helper
     *   n'est jamais une cible de repli.
     */
    data class Open(
        val raw: String,
        val resolve: Boolean = false,
        val directOnly: Boolean = false,
    ) : DrawEvent()

    /**
     * Résolution terminée : on ouvre la session de dessin sur l'URL choisie.
     *
     * @param token jeton de la résolution : une résolution périmée (l'utilisateur
     *   a ouvert un autre lien entre-temps) est ignorée.
     */
    data class Resolved(val resolution: DrawResolution, val token: String? = null) : DrawEvent()

    /** La session est prête (canvas natif affiché). */
    object PageLoaded : DrawEvent()

    /** Le serveur a répondu en erreur pour l'ouverture de la session. */
    data class PageHttpError(
        val code: Int,
        val reason: String? = null,
        /** Message du serveur (`{"error": "…"}`), affiché pour le diagnostic. */
        val detail: String? = null,
    ) : DrawEvent()

    /**
     * Le serveur n'a pas pu être joint (réseau coupé, port fermé, timeout,
     * certificat refusé…) : [detail] porte la cause technique.
     */
    data class PageNetworkError(val detail: String? = null) : DrawEvent()

    /** La session n'a pas fini de s'ouvrir dans le délai imparti. */
    object PageTimeout : DrawEvent()

    /** Le jeton a été consommé (envoi réussi) ou expiré : la session est périmée. */
    object PageExpired : DrawEvent()

    /** Retour à l'écran de saisie du lien. */
    object Close : DrawEvent()

    /** Réessai du chargement du lien courant. */
    object Retry : DrawEvent()

    /** Scan impossible (caméra refusée ou absente). */
    object ScanUnavailable : DrawEvent()
}

/**
 * Bascule automatique UNIQUE vers le relais quand le DIRECT échoue au chargement
 * (erreur réseau ou chien de garde). `null` si elle n'est pas
 * possible (mode relais, pas de lien de relais, bascule déjà consommée, ou
 * surtout : mode « Direct ComfyUI » où le repli est INTERDIT).
 */
private fun fallbackToRelay(state: DrawState): DrawState? {
    // Mode « Direct ComfyUI » : direct seulement — on ne retombe JAMAIS sur le
    // relais AI-Helper (c'est lui qui répondait 403 host_forbidden sur une URL
    // privée, masquant l'échec du pack).
    if (state.directOnly) return null
    if (state.mode != DrawMode.DIRECT || state.switched) return null
    val relay = state.relayUrl ?: return null
    return state.copy(
        status = DrawStatus.LOADING,
        url = relay,
        mode = DrawMode.RELAY,
        switched = true,
        notice = DrawNotice.FALLBACK_RELAY,
        message = null,
    )
}

/**
 * Bascule automatique UNIQUE vers le DIRECT quand le RELAIS répond 502/504
 * (pack injoignable depuis lui). `null` si elle n'est pas possible (mode
 * direct, URL directe inconnue, bascule déjà consommée, autre code).
 */
private fun fallbackToDirect(state: DrawState, code: Int): DrawState? {
    if (state.mode != DrawMode.RELAY || state.switched) return null
    if (code != 502 && code != 504) return null
    val direct = state.directUrl ?: return null
    return state.copy(
        status = DrawStatus.LOADING,
        url = direct,
        mode = DrawMode.DIRECT,
        switched = true,
        notice = DrawNotice.FALLBACK_DIRECT,
        message = null,
    )
}

/** Réduction pure : (état, évènement) → nouvel état. */
fun reduceDraw(state: DrawState, event: DrawEvent): DrawState = when (event) {
    is DrawEvent.Restore -> {
        val restored = event.lastUrl?.let { DrawLink.normalize(it) }
        state.copy(lastUrl = restored, language = DrawLink.legacyLangOf(restored))
    }

    is DrawEvent.DraftChanged -> state.copy(pasted = event.text)

    is DrawEvent.Open -> when (val result = DrawLink.validate(event.raw)) {
        is DrawLinkResult.Valid -> {
            // Le QR pointe sur le relais : on RÉSOUT d'abord (sonde du pack local)
            // → la session ne s'ouvre qu'une fois le mode connu (pas de faux
            // timeout du chien de garde pendant la sonde).
            val resolving = event.resolve && result.relayed
            state.copy(
                status = if (resolving) DrawStatus.RESOLVING else DrawStatus.LOADING,
                url = if (resolving) null else result.url,
                token = result.token,
                lastUrl = result.url,
                language = DrawLink.legacyLangOf(result.url),
                mode = when {
                    resolving -> null
                    result.relayed -> DrawMode.RELAY
                    else -> DrawMode.DIRECT
                },
                relayUrl = if (result.relayed) result.url else null,
                directUrl = if (result.relayed) null else result.url,
                switched = false,
                notice = null,
                message = null,
                directOnly = event.directOnly,
                pasted = "",
            )
        }

        // Lien refusé : ni la session ni le dernier lien ne changent.
        is DrawLinkResult.Invalid -> state.copy(message = result.message)
    }

    is DrawEvent.Resolved -> when {
        state.status != DrawStatus.RESOLVING -> state
        // Résolution périmée (un autre lien a été ouvert entre-temps).
        event.token != null && event.token != state.token -> state
        // Résolution sans cible ouvrable (mode « Direct ComfyUI » sans adresse,
        // adresse refusée ou pack injoignable) : erreur FRANCHE, aucun repli.
        event.resolution.error != null -> state.copy(
            status = DrawStatus.ERROR,
            url = null,
            mode = event.resolution.mode,
            directUrl = event.resolution.directUrl ?: state.directUrl,
            directOnly = event.resolution.directOnly,
            notice = event.resolution.notice ?: state.notice,
            message = event.resolution.error,
        )
        else -> state.copy(
            status = DrawStatus.LOADING,
            url = event.resolution.url,
            mode = event.resolution.mode,
            directUrl = event.resolution.directUrl ?: state.directUrl,
            directOnly = event.resolution.directOnly,
            notice = event.resolution.notice,
            message = null,
        )
    }

    is DrawEvent.PageLoaded -> when (state.status) {
        DrawStatus.LOADING, DrawStatus.READY -> state.copy(status = DrawStatus.READY, message = null)
        else -> state
    }

    is DrawEvent.PageHttpError -> if (state.url == null) {
        state
    } else {
        fallbackToDirect(state, event.code) ?: state.copy(
            status = DrawStatus.ERROR,
            message = drawHttpErrorMessage(
                code = event.code,
                relayed = DrawLink.isRelayed(state.url),
                reason = event.reason,
                detail = event.detail,
            ),
        )
    }

    is DrawEvent.PageNetworkError -> if (state.url == null) {
        state
    } else {
        fallbackToRelay(state)
            ?: state.copy(
                status = DrawStatus.ERROR,
                message = drawNetworkErrorMessage(state.url, event.detail),
            )
    }

    is DrawEvent.PageTimeout -> if (state.url == null) {
        state
    } else {
        fallbackToRelay(state)
            ?: state.copy(status = DrawStatus.ERROR, message = DrawFailure.TIMEOUT.message)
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
        mode = null,
        relayUrl = null,
        directUrl = null,
        switched = false,
        notice = null,
        directOnly = false,
    )

    // Réessayer recharge le MÊME lien : la bascule automatique déjà consommée
    // n'est PAS réarmée (une seule bascule par lien).
    is DrawEvent.Retry -> if (state.url == null) {
        state
    } else {
        state.copy(status = DrawStatus.LOADING, message = null, notice = null)
    }

    is DrawEvent.ScanUnavailable -> state.copy(
        message = "Scan du QR code indisponible (caméra refusée ou absente). " +
            "Collez le lien affiché sous le QR code de la node.",
    )
}
