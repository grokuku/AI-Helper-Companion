package com.aih.companion.feature.draw

import com.aih.companion.core.net.Http
import java.net.URI
import java.net.URISyntaxException

/**
 * Adresse du pack ComfyUI saisie dans les Réglages : valide, vide ou refusée.
 *
 * Aucune découverte réseau n'est faite : c'est l'utilisateur qui donne
 * l'adresse de SON pack sur son réseau local (ex. `http://192.168.1.20:8188`).
 */
sealed class DirectBaseResult {
    /** Adresse exploitable, normalisée (`http(s)://hôte[:port][/chemin]`, sans `/` final). */
    data class Ok(val baseUrl: String) : DirectBaseResult()

    /** Champ vide : aucune tentative directe, l'app reste sur le relais. */
    object Blank : DirectBaseResult()

    /** Adresse refusée : [message] dit pourquoi (affiché sous le champ). */
    data class Invalid(val message: String) : DirectBaseResult()
}

/**
 * Décision de résolution du lien de dessin : quel mode, quelle page charger, et
 * le message discret éventuel (bascule).
 *
 * [url] est TOUJOURS une page de dessin (`/aih/draw/<jeton>` ou
 * `/api/comfy/draw/<jeton>`) : la sonde ne peut jamais désigner la page.
 */
data class DrawResolution(
    val mode: DrawMode,
    val url: String,
    /** Page DIRECTE connue pour ce jeton (repli symétrique), sinon `null`. */
    val directUrl: String? = null,
    /** Message discret à afficher pendant le chargement, sinon `null`. */
    val notice: String? = null,
)

/**
 * Résolution du mode de connexion de l'onglet Dessin (PUR, testable en JVM).
 *
 * Parcours :
 *
 *  1. lien du QR déjà DIRECT (`/aih/draw/<jeton>`) → on l'ouvre tel quel ;
 *  2. réglage « Préférer le direct » désactivé → relais (QR) ;
 *  3. direct connu KO sur ce réseau (moins de [DIRECT_KO_TTL_MS]) → relais ;
 *  4. adresse du pack saisie dans les Réglages vide ou invalide → relais ;
 *  5. sonde `GET {base}/aih/draw-session/<jeton>` (route NEUTRE, sans effet de
 *     bord : elle ne fait PAS passer la session en « connected », donc le QR de
 *     la node reste affiché) avec un délai court ([PROBE_TIMEOUT_MS]) :
 *      - **200** → l'app est sur le même réseau que le pack → mode DIRECT sur
 *        `{base}/aih/draw/<jeton>?l=fr` ;
 *      - sinon (404, 5xx, portail, timeout, réseau coupé) → mode RELAY sur
 *        l'URL du QR (relais AI-Helper / tunnel).
 *
 * Budget TOTAL borné à [BUDGET_MS] : l'adresse vient des préférences (aucun
 * appel réseau), donc seule la sonde consomme du temps ; elle est plafonnée au
 * temps restant, et abandonnée si le budget est déjà presque épuisé.
 *
 * INTERDIT : sonder `GET {base}/aih/draw/<jeton>` — cette page appelle
 * `mark_connected()` côté pack et ferait disparaître le QR de la node.
 */
object DrawResolver {

    /** Délai maximal de la sonde du pack (ms) — l'app doit rester réactive. */
    const val PROBE_TIMEOUT_MS = 1_200L

    /** Budget total de la résolution (ms) : au-delà, on part sur le relais. */
    const val BUDGET_MS = 2_500L

    /** En-dessous de ce temps restant, la sonde n'est même pas tentée (ms). */
    const val MIN_PROBE_MS = 300L

    /** Durée pendant laquelle on ne retente PLUS le direct après un échec (5 min). */
    const val DIRECT_KO_TTL_MS = 5 * 60_000L

    /** Route NEUTRE du pack : état d'une session de dessin (lecture seule). */
    const val SESSION_PROBE_PREFIX = "/aih/draw-session/"

    /** Page de dessin servie par le pack (mode direct). */
    const val DIRECT_PAGE_PREFIX = "/aih/draw/"

    private const val HTTP_OK = 200

    /**
     * Valide et normalise l'adresse du pack saisie dans les Réglages.
     *
     * Refusés : tout sauf `http(s)://`, hôte absent, identifiants dans l'URL,
     * paramètres ou fragment (une base n'en porte pas). Le `/` final est retiré.
     */
    fun parseBase(raw: String?): DirectBaseResult {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return DirectBaseResult.Blank

        val uri: URI = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return DirectBaseResult.Invalid("Adresse illisible : recopiez-la en entier (ex. http://192.168.1.20:8188).")
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return DirectBaseResult.Invalid("L'adresse doit commencer par http:// ou https://.")
        }
        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return DirectBaseResult.Invalid("Adresse refusée : identifiants dans l'adresse non autorisés.")
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank()) {
            return DirectBaseResult.Invalid("Adresse incomplète : l'hôte est absent (ex. http://192.168.1.20:8188).")
        }
        if (!uri.rawQuery.isNullOrEmpty() || uri.rawFragment != null) {
            return DirectBaseResult.Invalid("Adresse refusée : ni paramètres (?) ni fragment (#) dans l'adresse du pack.")
        }
        val port = if (uri.port == -1) "" else ":${uri.port}"
        val path = uri.rawPath.orEmpty().trimEnd('/')
        return DirectBaseResult.Ok("$scheme://$host$port$path")
    }

    /**
     * URL de la SONDE (route neutre) : `GET {base}/aih/draw-session/<jeton>`.
     * `null` si l'adresse ou le jeton ne donnent pas une URL valide.
     */
    fun sessionProbeUrl(baseUrl: String, token: String): String? {
        if (token.isBlank()) return null
        return try {
            Http.buildUrl(baseUrl, SESSION_PROBE_PREFIX + token)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * URL de la PAGE directe : `{base}/aih/draw/<jeton>?l=<langue>`.
     * `null` si l'adresse ou le jeton ne donnent pas une URL valide.
     */
    fun directPageUrl(baseUrl: String, token: String, lang: String = DrawLink.DEFAULT_LANG): String? {
        if (token.isBlank()) return null
        val language = if (lang == "en") "en" else DrawLink.DEFAULT_LANG
        return try {
            Http.buildUrl(baseUrl, DIRECT_PAGE_PREFIX + token, listOf("l" to language))
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * Résout le mode de connexion pour un lien de QR validé.
     *
     * @param link lien validé (URL normalisée + jeton + relais ou direct).
     * @param directBase adresse du pack saisie dans les Réglages (peut être vide).
     * @param preferDirect réglage « Préférer le direct sur le réseau local ».
     * @param directKoUntil échéance (ms) du « direct KO sur ce réseau » (0 = aucun).
     * @param now horloge (injectée pour les tests).
     * @param probe sonde réseau : `(url, timeoutMs) -> code HTTP`, ou `null` si
     *   le pack n'a pas répondu (timeout, réseau coupé, TLS refusé…).
     */
    fun resolve(
        link: DrawLinkResult.Valid,
        directBase: String?,
        preferDirect: Boolean = true,
        directKoUntil: Long = 0L,
        now: () -> Long = { System.currentTimeMillis() },
        probe: (url: String, timeoutMs: Long) -> Int? = { _, _ -> null },
    ): DrawResolution {
        // Le QR pointe DÉJÀ sur le pack : rien à résoudre ni à sonder.
        if (!link.relayed) {
            return DrawResolution(DrawMode.DIRECT, link.url, directUrl = link.url)
        }
        val relay = DrawResolution(DrawMode.RELAY, link.url)
        if (!preferDirect) return relay

        val startedAt = now()
        if (startedAt < directKoUntil) return relay.copy(notice = DrawNotice.DIRECT_KO)

        val base = when (val parsed = parseBase(directBase)) {
            is DirectBaseResult.Blank -> return relay
            is DirectBaseResult.Invalid -> return relay.copy(notice = DrawNotice.BAD_BASE)
            is DirectBaseResult.Ok -> parsed.baseUrl
        }

        val page = directPageUrl(base, link.token, DrawLink.languageOf(link.url))
            ?: return relay.copy(notice = DrawNotice.BAD_BASE)
        val target = sessionProbeUrl(base, link.token)
            ?: return DrawResolution(DrawMode.RELAY, link.url, directUrl = page, notice = DrawNotice.BAD_BASE)

        val remaining = BUDGET_MS - (now() - startedAt)
        if (remaining < MIN_PROBE_MS) {
            // Budget trop entamé pour une sonde utile : on n'ajoute pas 1,2 s
            // d'attente devant l'écran, le relais répond tout de suite.
            return DrawResolution(DrawMode.RELAY, link.url, directUrl = page, notice = DrawNotice.DIRECT_FAILED)
        }

        val code = probe(target, minOf(PROBE_TIMEOUT_MS, remaining))
        return if (code == HTTP_OK) {
            DrawResolution(DrawMode.DIRECT, page, directUrl = page)
        } else {
            // Le pack n'a pas répondu : le relais reste la voie sûre, mais on
            // garde l'URL directe pour le repli symétrique (relais 502/504).
            DrawResolution(DrawMode.RELAY, link.url, directUrl = page, notice = DrawNotice.DIRECT_FAILED)
        }
    }
}
