package com.aih.companion.feature.draw

import com.aih.companion.core.net.Json
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

/**
 * Adresses réseau d'une session de dessin ouverte (contrat du pack : il n'y a
 * PLUS de page web à charger, le dessin est natif).
 *
 * Deux formes, symétriques (aucune n'est privilégiée par l'écran) :
 *
 *  - DIRECT (le pack ComfyUI sur le réseau local) :
 *      GET  {base}/aih/draw/<jeton>/image      → CONNECTE la session (QR masqué)
 *                                                   et rend l'image à retoucher
 *                                                   (204 = aucune image, 404/410 = morte)
 *      GET  {base}/aih/draw-session/<jeton>    → état (cible + réglages de la node)
 *      GET  {base}/aih/node-image/size?...     → taille cible
 *      POST {base}/aih/draw/<jeton>            → envoi du PNG (multipart, MULTI-ENVOI)
 *  - RELAIS AI-Helper (routes de dessin : publiques par jeton, aucun Bearer) :
 *      GET  {base}/api/comfy/draw/<jeton>/image            → image (et connexion)
 *      GET  {base}/api/comfy/draw/<jeton>/node-image/size  → taille cible
 *      POST {base}/api/comfy/draw/<jeton>                  → envoi du PNG
 *      GET  {base}/api/comfy/draw-session/<jeton>          → état de la session
 *            (cible + réglages de la node) — cette route EXIGE le Bearer de
 *            l'app : c'est elle qui donne la VRAIE cible de la node quand le
 *            canvas passe par le relais ou le tunnel.
 *
 * `{base}` = `{origine}{préfixe}` : le préfixe est le CHEMIN saisi dans les
 * Réglages quand le pack (ou le relais) est servi sous un sous-chemin de
 * reverse proxy (ex. `http://192.168.1.20:8188/comfy`). Il est CONSERVÉ sur
 * toutes les routes : le perdre ferait répondre 404 à l'ouverture alors que
 * la sonde, elle, a bien vu le pack.
 *
 * Le jeton reste TOUJOURS dans le chemin : jamais de jeton en paramètre (il ne
 * doit pas se retrouver dans un journal d'accès de proxy).
 */
data class DrawTargets(
    val token: String,
    val relayed: Boolean,
    /** `POST` multipart du PNG final (la session peut resservir : multi-envoi). */
    val uploadUrl: String,
    /** `GET` de la taille cible `{width, height}`. */
    val sizeUrl: String,
    /** `GET` de l'image courante : CONNECTE la session (204 = aucune image). */
    val imageUrl: String,
    /**
     * `GET` de l'état de la session (cible + réglages de la node) :
     *  - DIRECT → `{base}/aih/draw-session/<jeton>` (pack, sans Bearer) ;
     *  - RELAIS → `{base}/api/comfy/draw-session/<jeton>` (AI-Helper, Bearer
     *    de l'app requis : voir [relayed]).
     */
    val sessionUrl: String,
)

/**
 * Session de dessin telle que le pack la décrit (`GET …/draw-session/<jeton>`).
 *
 * [resizeMode] est `null` quand la source ne l'a PAS dit (repli du relais sur
 * `/node-image/size`) : l'app n'envoie alors AUCUN `resize_mode` et le pack
 * garde celui de sa node (l'écraser réécrirait le widget de la node).
 */
data class DrawSessionInfo(
    val width: Int,
    val height: Int,
    val resizeMode: DrawResizeMode?,
    val settings: Map<String, String>,
    /** `pending` / `connected` / `done` / `expired`, `null` si absent. */
    val state: String? = null,
)

/**
 * Champs texte du multipart que le pack comprend (`node_image.RESOLUTION_WIDGETS` + `aspect_ratio`).
 *
 * Même liste blanche que la query de `/aih/node-image/size` côté pack
 * (`aih/node_image.py` : `parse_resolution_params`) et côté relais
 * (`routes/comfy.py::SIZE_PARAMS`).
 */
val DRAW_RESOLUTION_FIELDS: List<String> =
    listOf("model_type", "use_hd", "megapixels", "multiple_of", "aspect_ratio", "orientation")

/**
 * Construction d'URL, lecture des réponses JSON et champs multipart du dessin
 * natif — fonctions PURES, testables en JVM (aucun appel réseau ici).
 */
object DrawTransport {

    const val RELAY_PREFIX = "/api/comfy/draw/"
    const val RELAY_SESSION_PREFIX = "/api/comfy/draw-session/"
    const val DIRECT_PREFIX = "/aih/draw/"
    const val SESSION_PREFIX = "/aih/draw-session/"
    const val SIZE_PATH = "/aih/node-image/size"
    const val SIZE_SUFFIX = "/node-image/size"
    const val IMAGE_SUFFIX = "/image"

    /** Nom du champ du fichier PNG dans le multipart (le pack lit `data`). */
    const val FIELD_DATA = "data"
    const val FIELD_RESIZE_MODE = "resize_mode"

    /** Nom du fichier joint (le pack impose de toute façon le nom de la session). */
    const val FILE_NAME = "drawing.png"

    /** Encodage des valeurs de la query de résolution. */
    private const val CHARSET = "UTF-8"

    /**
     * Cibles réseau d'une URL de dessin validée (QR scanné ou lien collé).
     * `null` si le lien n'est pas un lien de dessin AIH valide.
     */
    fun targets(url: String?): DrawTargets? {
        val valid = DrawLink.validate(url.orEmpty()) as? DrawLinkResult.Valid ?: return null
        val uri: URI = try {
            URI(valid.url)
        } catch (e: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        val authority = uri.rawAuthority.orEmpty()
        if (scheme.isEmpty() || authority.isEmpty()) return null
        // `{origine}{préfixe}` : la base saisie dans les Réglages peut porter un
        // CHEMIN (`http://hote:8188/comfy`) — il fait partie de toutes les routes.
        val baseUrl = "$scheme://$authority${valid.prefix}"
        val token = valid.token
        return if (valid.relayed) {
            val base = "$baseUrl$RELAY_PREFIX$token"
            DrawTargets(
                token = token,
                relayed = true,
                uploadUrl = base,
                sizeUrl = "$base$SIZE_SUFFIX",
                imageUrl = "$base$IMAGE_SUFFIX",
                // Route du RELAIS (Bearer de l'app) : c'est elle qui connaît la
                // cible et les réglages de la node visée.
                sessionUrl = "$baseUrl$RELAY_SESSION_PREFIX$token",
            )
        } else {
            val base = "$baseUrl$DIRECT_PREFIX$token"
            DrawTargets(
                token = token,
                relayed = false,
                uploadUrl = base,
                sizeUrl = "$baseUrl$SIZE_PATH",
                imageUrl = "$base$IMAGE_SUFFIX",
                sessionUrl = "$baseUrl$SESSION_PREFIX$token",
            )
        }
    }

    /**
     * Query des SIX réglages de résolution, dans l'ordre du pack (`model_type`,
     * `use_hd`, `megapixels`, `multiple_of`, `aspect_ratio`, `orientation`),
     * valeurs encodées pour l'URL (`3:4` → `3%3A4`).
     *
     * C'est la SOURCE UNIQUE de la cible : l'app n'a aucune formule, elle envoie
     * ces réglages à `/node-image/size` (pack direct ou relais AI-Helper, qui
     * préremplit depuis la session quand la query est vide).
     */
    fun sizeQuery(resolution: DrawResolutionSettings): String {
        val settings = resolution.toSettings()
        return DRAW_RESOLUTION_FIELDS.joinToString("&") { name ->
            val value = settings[name].orEmpty()
            "$name=${URLEncoder.encode(value, CHARSET)}"
        }
    }

    /**
     * URL complète de la cible : `{sizeUrl}?{six réglages}`.
     *
     * Le jeton reste dans le CHEMIN (`…/draw/<jeton>/node-image/size` en
     * relais) : la query ne porte que les réglages.
     */
    fun sizeUrl(sizeUrl: String, resolution: DrawResolutionSettings): String =
        "$sizeUrl?${sizeQuery(resolution)}"

    /**
     * Lit la réponse de `GET {base}/aih/node-image/size` (`{"width":…, "height":…}`).
     * `null` si la réponse est illisible ou décrit une taille nulle.
     */
    fun parseSize(raw: String?): Pair<Int, Int>? {
        val obj = parseObject(raw) ?: return null
        val width = Json.int(obj, "width", 0)
        val height = Json.int(obj, "height", 0)
        return if (width > 0 && height > 0) width to height else null
    }

    /**
     * Lit l'état d'une session (`GET /aih/draw-session/<jeton>`).
     *
     * `settings` est normalisé en `Map<String, String>` (les booléens et nombres
     * JSON redeviennent les valeurs texte attendues par le pack : `true`,
     * `1.0`, `1024`…).
     */
    fun parseSession(raw: String?): DrawSessionInfo? {
        val obj = parseObject(raw) ?: return null
        val width = Json.int(obj, "width", 0)
        val height = Json.int(obj, "height", 0)
        if (width <= 0 || height <= 0) return null
        return DrawSessionInfo(
            width = width,
            height = height,
            // `null` si la réponse ne dit PAS le mode : on n'inventera pas un
            // `resize_mode` que le pack appliquerait à la place du sien.
            resizeMode = DrawResizeMode.fromWireOrNull(Json.strOrNull(obj, "mode")),
            settings = parseSettings(Json.optObject(obj, "settings")),
            state = Json.strOrNull(obj, "state"),
        )
    }

    /**
     * Champs texte du multipart : les réglages de résolution de la node quand
     * ils sont connus (relayés tels quels : le pack recalcule alors la même
     * cible que la session), plus `resize_mode` SEULEMENT s'il est connu.
     *
     * [resizeMode] `null` = mode INCONNU (relais sur `/node-image/size`, réponse
     * sans `mode`…) : le champ est OMIS et le pack garde le mode de sa node —
     * l'envoyer écraserait le widget de la node avec un `letterbox` inventé.
     * Les valeurs vides sont omises : le pack retombe sur les siennes.
     */
    fun multipartFields(
        resizeMode: DrawResizeMode?,
        settings: Map<String, String>,
    ): List<Pair<String, String>> {
        val fields = ArrayList<Pair<String, String>>(DRAW_RESOLUTION_FIELDS.size + 1)
        for (name in DRAW_RESOLUTION_FIELDS) {
            val value = settings[name]?.trim().orEmpty()
            if (value.isNotEmpty()) fields.add(name to value)
        }
        if (resizeMode != null) fields.add(FIELD_RESIZE_MODE to resizeMode.wire)
        return fields
    }

    private fun parseSettings(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (name in DRAW_RESOLUTION_FIELDS) {
            if (!obj.has(name) || obj.isNull(name)) continue
            val text = stringify(obj.opt(name))
            if (text.isNotEmpty()) out[name] = text
        }
        return out
    }

    /** Valeur JSON → texte tel que le pack l'attend (`true`, `1.0`, `1024`, `1:1`). */
    private fun stringify(value: Any?): String = when (value) {
        null -> ""
        is Boolean -> if (value) "true" else "false"
        is Number -> {
            val double = value.toDouble()
            val integral = double == Math.rint(double)
            if (integral) double.toLong().toString() else double.toString()
        }
        else -> value.toString().trim()
    }

    private fun parseObject(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        return try {
            Json.parseObject(raw)
        } catch (e: Exception) {
            null
        }
    }
}
