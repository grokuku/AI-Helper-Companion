package com.aih.companion.core.net

/** Résultat d'un appel réseau : jamais d'exception qui remonte à l'UI. */
sealed class ApiResult<out T> {

    data class Ok<T>(val value: T) : ApiResult<T>()

    /** Le serveur a répondu, mais en erreur (4xx/5xx). */
    data class HttpError(
        val code: Int,
        val message: String,
        /**
         * Motif machine de l'en-tête `X-AIH-Reason` (relais AI-Helper), sinon
         * `null`. Permet à l'appelant de qualifier un code ambigu (un 502 du
         * relais peut être « pack_injoignable » ou « pack_redirect »).
         */
        val reason: String? = null,
    ) : ApiResult<Nothing>()

    /** Pas de réponse exploitable : réseau coupé, timeout, corps illisible. */
    data class Failure(val message: String) : ApiResult<Nothing>()

    val isOk: Boolean get() = this is ApiResult.Ok<*>

    val isUnauthorized: Boolean get() = this is HttpError && code == 401

    fun valueOrNull(): T? = (this as? ApiResult.Ok<T>)?.value
}

/** Message d'erreur lisible extrait d'un corps JSON `{"error": "…"}` si présent. */
internal fun httpErrorMessage(code: Int, raw: String): String {
    val detail = try {
        val obj = Json.parseObject(raw)
        Json.str(obj, "error")
    } catch (_: Exception) {
        ""
    }
    return if (detail.isNotBlank()) detail else "Erreur HTTP $code"
}

/** Libellé d'erreur pour l'UI (utilisé par les view models). */
fun ApiResult<*>.errorText(): String = when (this) {
    is ApiResult.Ok<*> -> ""
    is ApiResult.HttpError -> if (code == 401) "Clé API refusée (401)" else message
    is ApiResult.Failure -> message
}
