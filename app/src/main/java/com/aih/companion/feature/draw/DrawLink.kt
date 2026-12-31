package com.aih.companion.feature.draw

import java.net.URI
import java.net.URISyntaxException

/**
 * Résultat de la validation d'un lien de session de dessin (node AIHImageCanvas).
 *
 * - [Valid.url] : lien normalisé, seule forme autorisée à ouvrir une session ;
 * - [Valid.token] : jeton de session (usage unique) extrait du chemin ;
 * - [Valid.relayed] : vrai si la session passe par le relais AI-Helper
 *   (`/api/comfy/draw/<jeton>`), faux si elle vise le pack
 *   (`/aih/draw/<jeton>`) ;
 * - [Valid.prefix] : CHEMIN DE BASE devant `/aih/draw/<jeton>` (vide en
 *   temps normal), par ex. `/comfy` quand le pack est servi derrière un
 *   sous-chemin de reverse proxy — c'est le chemin saisi dans les Réglages
 *   (« Adresse de mon ComfyUI sur le réseau local ») qui le porte. Toutes les
 *   routes de la session (image, envoi, état, taille) doivent le conserver.
 */
sealed class DrawLinkResult {
    data class Valid(
        val url: String,
        val token: String,
        val relayed: Boolean,
        /** Chemin de base devant `/<relais|aih>/draw/<jeton>` (vide en général). */
        val prefix: String = "",
    ) : DrawLinkResult()

    data class Invalid(val message: String) : DrawLinkResult()
}

/**
 * Validation PURE d'un lien de dessin (testable en JVM, sans Android).
 *
 * La node `AIHImageCanvas` (bouton « Dessiner sur le téléphone ») affiche un QR
 * code dont l'URL est soit `${base}/api/comfy/draw/<jeton>` (relais AI-Helper),
 * soit `${origine}/aih/draw/<jeton>` (pack sur le réseau local). Tout le reste
 * est refusé : l'app n'ouvre de session QUE sur ces deux formes (schéma
 * http/https uniquement).
 *
 * Le jeton est la SEULE information utile : la page web du pack a été
 * supprimée (le dessin est natif). Une query `?l=<langue>` reste tolérée et
 * conservée dans le lien normalisé (anciens QR codes, dernier lien mémorisé),
 * mais elle n'a plus d'effet — voir [DrawLink.legacyLangOf].
 */
object DrawLink {

    /** Préfixe du relais AI-Helper. */
    const val RELAY_PREFIX = "/api/comfy/draw/"

    /** Préfixe du pack (route de session servie par ComfyUI-AI-Helper lui-même). */
    const val DIRECT_PREFIX = "/aih/draw/"

    /**
     * Chemin de dessin, avec un éventuel CHEMIN DE BASE devant (`/comfy/aih/draw/<jeton>`).
     *
     * Le préfixe est paresseux : c'est la PREMIÈRE occurrence de
     * `/api/comfy/draw/` ou `/aih/draw/` qui compte, donc un chemin biscornu
     * (`/aih/draw/x/aih/draw/<jeton>`) donne un jeton invalide (avec `/`) et
     * non un préfixe exotique.
     */
    private val PATH_RE = Regex("^(.*?)/(api/comfy|aih)/draw/(.+?)/?$")

    /**
     * Segments autorisés pour le chemin de base : alphanumériques et `_ ~ - .`
     * (pas de `%`, pas de segment vide ni `.`/`..` : le premier caractère d'un
     * segment ne peut pas être un point).
     */
    private val PREFIX_RE = Regex("^(/[A-Za-z0-9_~-][A-Za-z0-9._~-]*)+$")

    /**
     * Le jeton du pack est `secrets.token_urlsafe(16)` → `[A-Za-z0-9_-]`.
     * On garde une borne large (128) mais on refuse tout caractère hors classe
     * (un jeton ne doit jamais porter de `/`, de `..` ou de `%`).
     */
    private val TOKEN_RE = Regex("^[A-Za-z0-9_-]{1,128}$")

    /**
     * Ancienne query `l=<langue>` des QR codes de l'époque où le pack servait
     * une PAGE de dessin : tolérée (pour qu'un vieux QR ou le dernier lien
     * mémorisé valide encore) mais sans effet — le canvas natif est en français.
     */
    private val LEGACY_LANG_RE = Regex("(?:^|&)l=([A-Za-z]{2})(?:&|$)")

    private val ALLOWED_LANGS = setOf("fr", "en")

    /** Langue historique des anciens liens de page (le reste de l'app est en français). */
    const val LEGACY_LANG = "fr"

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
                "Ce lien n'est pas un lien de dessin AIH (chemin attendu : " +
                    "$RELAY_PREFIX<jeton> ou $DIRECT_PREFIX<jeton>)."
            )
        val rawPrefix = match.groupValues[1].orEmpty()
        if (rawPrefix.isNotEmpty() && !PREFIX_RE.matches(rawPrefix)) {
            return DrawLinkResult.Invalid(
                "Chemin de base refusé dans le lien : seuls des segments simples " +
                    "(lettres, chiffres, « _ - . ~ ») sont acceptés devant " +
                    "$RELAY_PREFIX<jeton> ou $DIRECT_PREFIX<jeton>."
            )
        }
        val kind = match.groupValues[2]
        val token = match.groupValues[3]
        if (!TOKEN_RE.matches(token)) {
            return DrawLinkResult.Invalid("Jeton de dessin invalide dans le lien.")
        }

        val path = "$rawPrefix/$kind/draw/$token"
        val lang = LEGACY_LANG_RE.find(uri.rawQuery.orEmpty())?.groupValues?.get(1)?.lowercase()
            ?.takeIf { it in ALLOWED_LANGS }
        val query = if (lang != null) "?l=$lang" else ""

        return DrawLinkResult.Valid(
            url = "$scheme://$authority$path$query",
            token = token,
            relayed = kind == "api/comfy",
            prefix = rawPrefix,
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
     * Base de service d'un lien valide : `{schéma}://{hôte[:port]}{préfixe}`
     * (`http://192.168.1.20:8188` ou `http://hote/comfy`), ou `null` si le lien
     * n'est pas un lien de dessin.
     *
     * Sert aux messages d'erreur : l'utilisateur doit voir QUELLE adresse a
     * échoué (pack en direct ou relais).
     */
    fun baseOf(url: String?): String? {
        val valid = validate(url.orEmpty()) as? DrawLinkResult.Valid ?: return null
        val uri: URI = try {
            URI(valid.url)
        } catch (e: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        val authority = uri.rawAuthority.orEmpty()
        if (scheme.isEmpty() || authority.isEmpty()) return null
        return "$scheme://$authority${valid.prefix}"
    }

    /**
     * Lien normalisé d'un lien valide, ou `null` s'il est refusé (utilisé pour
     * ne jamais persister ni charger un lien douteux).
     */
    fun normalize(raw: String): String? = (validate(raw) as? DrawLinkResult.Valid)?.url

    /**
     * Langue `l=` portée par un ancien lien normalisé (défaut : [LEGACY_LANG]).
     *
     * N'A PLUS D'EFFET : la page web du pack (seule à parler plusieurs langues)
     * a disparu. Gardé pour que le lien recollé dans l'état (et l'URL directe
     * reconstruite) garde exactement la même forme qu'à la validation du QR.
     */
    fun legacyLangOf(url: String?): String =
        url?.let { LEGACY_LANG_RE.find(it.substringAfter('?', ""))?.groupValues?.get(1)?.lowercase() }
            ?.takeIf { it in ALLOWED_LANGS }
            ?: LEGACY_LANG
}
