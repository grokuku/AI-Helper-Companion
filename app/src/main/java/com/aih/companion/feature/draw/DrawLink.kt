package com.aih.companion.feature.draw

import java.net.URI
import java.net.URISyntaxException

/**
 * Résultat de la validation d'un lien de page de dessin (node AIH Phone Canvas).
 *
 * - [Valid.url] : lien normalisé, seul autorisé à être chargé dans la WebView ;
 * - [Valid.token] : jeton de session (usage unique) extrait du chemin ;
 * - [Valid.relayed] : vrai si la page passe par le relais AI-Helper
 *   (`/api/comfy/draw/<jeton>`), faux si elle est servie par le pack
 *   (`/aih/draw/<jeton>`).
 */
sealed class DrawLinkResult {
    data class Valid(
        val url: String,
        val token: String,
        val relayed: Boolean,
    ) : DrawLinkResult()

    data class Invalid(val message: String) : DrawLinkResult()
}

/**
 * Validation PURE d'un lien de page de dessin (testable en JVM, sans Android).
 *
 * La node `AIHPhoneCanvas` affiche un QR code dont l'URL est soit
 * `${base}/api/comfy/draw/<jeton>?l=fr` (relais AI-Helper), soit
 * `${origine}/aih/draw/<jeton>?l=fr` (page servie par le pack). Tout le reste
 * est refusé : la WebView de l'app ne charge QUE ces deux formes (schéma
 * http/https uniquement).
 */
object DrawLink {

    /** Préfixe du relais AI-Helper. */
    const val RELAY_PREFIX = "/api/comfy/draw/"

    /** Préfixe du pack (page servie par ComfyUI-AI-Helper lui-même). */
    const val DIRECT_PREFIX = "/aih/draw/"

    private val PATH_RE = Regex("^/(api/comfy|aih)/draw/(.+?)/?$")

    /**
     * Le jeton du pack est `secrets.token_urlsafe(16)` → `[A-Za-z0-9_-]`.
     * On garde une borne large (128) mais on refuse tout caractère hors classe
     * (un jeton ne doit jamais porter de `/`, de `..` ou de `%`).
     */
    private val TOKEN_RE = Regex("^[A-Za-z0-9_-]{1,128}$")

    private val LANG_RE = Regex("(?:^|&)l=([A-Za-z]{2})(?:&|$)")

    private val ALLOWED_LANGS = setOf("fr", "en")

    /** Langue par défaut de la page de dessin (le reste de l'app est en français). */
    const val DEFAULT_LANG = "fr"

    /** Valide et normalise un lien collé ou scanné. */
    fun validate(raw: String): DrawLinkResult {
        val text = raw.trim()
        if (text.isEmpty()) {
            return DrawLinkResult.Invalid("Lien vide : scannez le QR code ou collez le lien affiché par la node.")
        }

        val uri: URI = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return DrawLinkResult.Invalid("Lien illisible : recopiez-le en entier (celui du QR code).")
        }

        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return DrawLinkResult.Invalid("Seuls les liens http:// ou https:// sont acceptés.")
        }
        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return DrawLinkResult.Invalid("Lien refusé : identifiants dans l'adresse non autorisés.")
        }
        val authority = uri.rawAuthority.orEmpty()
        if (authority.isBlank()) {
            return DrawLinkResult.Invalid("Lien incomplet : l'adresse du serveur est absente.")
        }

        val rawPath = uri.rawPath.orEmpty()
        val match = PATH_RE.matchEntire(rawPath)
            ?: return DrawLinkResult.Invalid(
                "Ce lien n'est pas une page de dessin AIH (chemin attendu : " +
                    "$RELAY_PREFIX<jeton> ou $DIRECT_PREFIX<jeton>)."
            )
        val kind = match.groupValues[1]
        val token = match.groupValues[2]
        if (!TOKEN_RE.matches(token)) {
            return DrawLinkResult.Invalid("Jeton de dessin invalide dans le lien.")
        }

        val path = "/$kind/draw/$token"
        val lang = LANG_RE.find(uri.rawQuery.orEmpty())?.groupValues?.get(1)?.lowercase()
            ?.takeIf { it in ALLOWED_LANGS }
        val query = if (lang != null) "?l=$lang" else ""

        return DrawLinkResult.Valid(
            url = "$scheme://$authority$path$query",
            token = token,
            relayed = kind == "api/comfy",
        )
    }

    /** Jeton extrait d'un lien valide, ou `null` si le lien est refusé. */
    fun extractToken(raw: String): String? = (validate(raw) as? DrawLinkResult.Valid)?.token

    /**
     * Vrai si l'URL passe par le RELAIS AI-Helper (`/api/comfy/draw/<jeton>`),
     * faux si elle vise le pack en direct (`/aih/draw/<jeton>`) ou si elle est
     * illisible. Sert à qualifier un code HTTP (un 503 du relais = URL du pack
     * non configurée ; un 503 en direct = proxy/portail devant le pack).
     */
    fun isRelayed(url: String?): Boolean {
        val path = try {
            URI(url.orEmpty()).rawPath.orEmpty()
        } catch (e: URISyntaxException) {
            return false
        }
        return path.startsWith(RELAY_PREFIX)
    }

    /**
     * Lien normalisé d'un lien valide, ou `null` s'il est refusé (utilisé pour
     * ne jamais persister ni charger un lien douteux).
     */
    fun normalize(raw: String): String? = (validate(raw) as? DrawLinkResult.Valid)?.url

    /** Langue `l=` portée par un lien normalisé (défaut : [DEFAULT_LANG]). */
    fun languageOf(url: String?): String =
        url?.let { LANG_RE.find(it.substringAfter('?', ""))?.groupValues?.get(1)?.lowercase() }
            ?.takeIf { it in ALLOWED_LANGS }
            ?: DEFAULT_LANG
}
