package com.aih.companion.core.net

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Exécution d'une requête OkHttp et conversion en [ApiResult]. */
object ApiRunner {

    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    /**
     * Exécute [request] (appel bloquant : à lancer depuis un dispatcher IO).
     *
     * @param parse conversion corps → modèle ; une exception de parsing devient
     *              un [ApiResult.Failure] (jamais un crash d'écran).
     */
    fun <T> execute(
        client: OkHttpClient,
        request: Request,
        parse: (String) -> T,
    ): ApiResult<T> {
        return try {
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val outcome: ApiResult<T> = if (!response.isSuccessful) {
                    ApiResult.HttpError(response.code, httpErrorMessage(response.code, raw))
                } else {
                    try {
                        ApiResult.Ok(parse(raw))
                    } catch (e: Exception) {
                        ApiResult.Failure("Réponse inattendue du serveur (${e.javaClass.simpleName})")
                    }
                }
                outcome
            }
        } catch (e: IOException) {
            ApiResult.Failure("Connexion impossible : ${e.message ?: "réseau indisponible"}")
        } catch (e: Exception) {
            ApiResult.Failure(e.message ?: "Erreur inconnue")
        }
    }

    /** Corps JSON d'une requête POST/PATCH. */
    fun jsonBody(json: String) = json.toRequestBody(JSON_MEDIA_TYPE)

    /** Corps vide (POST sans contenu). */
    fun emptyBody() = "".toRequestBody(JSON_MEDIA_TYPE)
}
