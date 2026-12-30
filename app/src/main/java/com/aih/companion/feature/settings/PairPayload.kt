package com.aih.companion.feature.settings

import com.aih.companion.core.net.Http
import com.aih.companion.core.net.Json
import com.aih.companion.core.prefs.AppSettings
import org.json.JSONObject

/**
 * Contenu d'un QR code d'appairage AI-Helper.
 *
 * Contrat partagé avec le front web (une ligne JSON compacte) :
 *
 * ```json
 * {"v":1,"k":"aih-pair","u":"<base_url_ai_helper>","t":"<jeton en clair>","n":"<nom>"}
 * ```
 *
 * @property baseUrl racine du serveur AI-Helper (`http://` ou `https://`).
 * @property token clé API en clair (envoyée en `Authorization: Bearer`).
 * @property name nom lisible du serveur (champ facultatif `n`).
 */
data class PairPayload(
    val baseUrl: String,
    val token: String,
    val name: String? = null,
) {
    /** Étiquette lisible du serveur : hôte (port inclus) de [baseUrl]. */
    val hostLabel: String get() = hostOf(baseUrl)
}

/** Résultat de [parsePairPayload] : jamais d'exception, un message clair sinon. */
sealed class PairParseResult {

    data class Valid(val payload: PairPayload) : PairParseResult()

    data class Invalid(val message: String) : PairParseResult()
}

/**
 * Lecture PURE d'un QR d'appairage (testable en JVM, sans Android).
 *
 * Accepté uniquement si `k == "aih-pair"`, `v == 1`, `u` commence par
 * `http://` ou `https://` et `t` est non vide. `n` est facultatif ; tout le
 * reste est refusé avec un message explicite.
 */
object PairQr {

    /** Marqueur de type (`k`) d'un QR de connexion AI-Helper. */
    const val KIND = "aih-pair"

    /** Version du contrat (`v`) comprise par cette version de l'application. */
    const val VERSION = 1

    /** Message générique employé dès que le contenu n'est pas un QR d'appairage. */
    const val NOT_A_PAIR_QR = "Ce QR n'est pas un QR de connexion AI-Helper"

    fun parse(raw: String): PairParseResult {
        val text = raw.trim()
        if (text.isEmpty()) {
            return PairParseResult.Invalid(
                "QR code vide : scannez le QR d'appairage affiché dans AI-Helper."
            )
        }

        val obj: JSONObject = try {
            JSONObject(text)
        } catch (e: Exception) {
            // Pas du JSON exploitable (texte libre, URL, QR tronqué…).
            return PairParseResult.Invalid("$NOT_A_PAIR_QR (contenu illisible).")
        }

        if (Json.str(obj, "k").trim() != KIND) {
            return PairParseResult.Invalid(NOT_A_PAIR_QR)
        }

        val version = when (val rawVersion = obj.opt("v")) {
            is Number -> rawVersion.toDouble()
            is String -> rawVersion.trim().toDoubleOrNull()
            else -> null
        }
        if (version == null || version != VERSION.toDouble()) {
            return PairParseResult.Invalid(
                "$NOT_A_PAIR_QR (version non prise en charge : v=$VERSION attendu)."
            )
        }

        val baseUrl = Json.str(obj, "u").trim()
        val scheme = baseUrl.substringBefore("://", "").lowercase()
        val hasScheme = baseUrl.contains("://") && (scheme == "http" || scheme == "https")
        if (!hasScheme) {
            return PairParseResult.Invalid(
                "URL du serveur invalide dans le QR : http:// ou https:// attendu."
            )
        }
        if (baseUrl.any { it.isWhitespace() }) {
            return PairParseResult.Invalid("URL du serveur invalide dans le QR (espaces interdits).")
        }
        if (hostOf(baseUrl) == baseUrl || hostOf(baseUrl).isBlank()) {
            return PairParseResult.Invalid("URL du serveur incomplète dans le QR.")
        }

        val token = Json.str(obj, "t").trim()
        if (token.isEmpty()) {
            return PairParseResult.Invalid(
                "Jeton absent du QR : demandez un nouveau QR d'appairage à AI-Helper."
            )
        }
        if (token.any { it.isWhitespace() }) {
            return PairParseResult.Invalid("Jeton invalide dans le QR d'appairage.")
        }

        val name = Json.str(obj, "n").trim().takeIf { it.isNotEmpty() }

        return PairParseResult.Valid(
            PairPayload(baseUrl = baseUrl, token = token, name = name)
        )
    }
}

/** Point d'entrée public du parser (voir [PairQr.parse]). */
fun parsePairPayload(raw: String): PairParseResult = PairQr.parse(raw)

/**
 * Réglages résultant d'un appairage RÉUSSI : seules l'URL du serveur et la clé
 * changent ; le mode de transport, l'URL ComfyUI, le preset et l'onglet courant
 * sont conservés tels quels.
 */
fun AppSettings.withPairing(payload: PairPayload): AppSettings = copy(
    baseUrl = Http.normalizeBase(payload.baseUrl),
    apiKey = payload.token.trim(),
)

/**
 * Hôte (port inclus) d'une URL, sans dépendance Android. Retourne [url]
 * inchangée si elle n'est pas exploitable (utilisée pour l'affichage seul).
 */
fun hostOf(url: String): String {
    val text = url.trim()
    val slash = text.indexOf("://")
    if (slash < 0) return text
    val afterScheme = text.substring(slash + 3)
    val authority = afterScheme
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
    // Retire d'éventuels identifiants `user:pass@`.
    val host = authority.substringAfterLast('@')
    return host.ifBlank { text }
}
