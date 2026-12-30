package com.aih.companion.feature.draw

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.Json
import com.aih.companion.core.net.httpErrorMessage
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Réponse d'un envoi réussi (`POST …/draw/<jeton>`). */
data class DrawUpload(
    val name: String,
    val width: Int,
    val height: Int,
    val mode: String,
)

/**
 * Appels HTTP du dessin NATIF (bloquants → à exécuter sur un dispatcher IO).
 *
 * Le client reçu est [com.aih.companion.core.net.AppNet.pack] : AUCUN Bearer (la
 * clé de l'app ne sort jamais vers le pack ni ne circule sur une route publique)
 * et AUCUNE redirection suivie (un portail de connexion qui redirige vers sa
 * page de login n'est pas « le serveur répond »).
 *
 * Les routes de dessin sont publiques par jeton, en direct comme derrière le
 * relais AI-Helper : le jeton est dans le CHEMIN, jamais dans la query.
 */
class DrawCanvasApi(private val client: OkHttpClient) {

    /**
     * Ouvre la session : `GET …/draw/<jeton>/image`.
     *
     * C'est L'APPEL D'OUVERTURE du pack : il CONNECTE la session (le QR code
     * disparaît de la node et la session n'a plus de limite de temps) ET rend
     * l'image courante à retoucher.
     *
     *  - `200` → les octets de l'image de départ ;
     *  - `204` → [ApiResult.Ok]`(null)` : la node n'a encore aucune image, le
     *    canvas s'ouvre VIERGE (ce n'est pas une erreur) ;
     *  - `404`/`410` → [ApiResult.HttpError] : jeton inconnu ou session morte ;
     *  - réseau coupé → [ApiResult.Failure].
     */
    fun fetchImage(url: String): ApiResult<ByteArray?> {
        val request = try {
            buildGet(url)
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure("URL du dessin invalide")
        }
        return try {
            client.newCall(request).execute().use { response ->
                when {
                    response.code == HTTP_NO_CONTENT -> ApiResult.Ok(null)
                    response.isSuccessful -> {
                        val bytes = response.body?.bytes()
                        ApiResult.Ok(if (bytes == null || bytes.isEmpty()) null else bytes)
                    }
                    else -> ApiResult.HttpError(response.code, errorMessage(response), reasonOf(response))
                }
            }
        } catch (e: IOException) {
            ApiResult.Failure("Serveur de dessin injoignable : ${e.message ?: "réseau indisponible"}")
        } catch (e: Exception) {
            ApiResult.Failure(e.message ?: "Erreur inconnue")
        }
    }

    /**
     * Lit la session : `GET /aih/draw-session/<jeton>` en direct (cible ET
     * réglages de la node), `GET …/node-image/size` derrière le relais (la
     * session n'y est pas exposée : on retombe sur la cible par défaut).
     */
    fun session(targets: DrawTargets): ApiResult<DrawSessionInfo> {
        val sessionUrl = targets.sessionUrl
        if (sessionUrl != null) {
            return call(sessionUrl, ::buildGet) { raw ->
                DrawTransport.parseSession(raw)
                    ?.let { ApiResult.Ok(it) }
                    ?: ApiResult.Failure("Réponse de session illisible")
            }
        }
        return call(targets.sizeUrl, ::buildGet) { raw ->
            DrawTransport.parseSize(raw)
                ?.let { (width, height) ->
                    ApiResult.Ok(
                        DrawSessionInfo(
                            width = width,
                            height = height,
                            resizeMode = DrawResizeMode.LETTERBOX,
                            settings = emptyMap(),
                        )
                    )
                }
                ?: ApiResult.Failure("Résolution cible illisible")
        }
    }

    /**
     * Envoi du PNG (multipart `data` = fichier, plus les champs texte : la
     * taille et le `resize_mode` choisis partent avec l'image).
     *
     * Délais d'écriture/lecture allongés : un PNG de plusieurs mégaoctets sur un
     * Wi-Fi de téléphone ne tient pas dans le délai par défaut (10 s).
     */
    fun upload(url: String, png: ByteArray, fields: List<Pair<String, String>>): ApiResult<DrawUpload> {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(DrawTransport.FIELD_DATA, DrawTransport.FILE_NAME, png.toRequestBody(PNG))
        for ((name, value) in fields) body.addFormDataPart(name, value)
        val request = try {
            Request.Builder().url(url).post(body.build()).build()
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure("URL d'envoi invalide")
        }
        val slow = client.newBuilder()
            .writeTimeout(UPLOAD_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(UPLOAD_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
        return execute(slow, request) { raw ->
            val obj = try {
                Json.parseObject(raw)
            } catch (_: Exception) {
                null
            }
            if (obj == null) {
                ApiResult.Ok(DrawUpload("", 0, 0, ""))
            } else {
                ApiResult.Ok(
                    DrawUpload(
                        name = Json.str(obj, "name"),
                        width = Json.int(obj, "width"),
                        height = Json.int(obj, "height"),
                        mode = Json.str(obj, "mode"),
                    )
                )
            }
        }
    }

    // ── interne ────────────────────────────────────────────────────────────

    private fun buildGet(url: String): Request = Request.Builder().url(url).get().build()

    private inline fun <T> call(
        url: String,
        build: (String) -> Request,
        crossinline parse: (String) -> ApiResult<T>,
    ): ApiResult<T> {
        val request = try {
            build(url)
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure("URL du dessin invalide")
        }
        return execute(client, request, parse)
    }

    private inline fun <T> execute(
        http: OkHttpClient,
        request: Request,
        crossinline parse: (String) -> ApiResult<T>,
    ): ApiResult<T> = try {
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                ApiResult.HttpError(response.code, errorMessage(response), reasonOf(response))
            } else {
                val raw = try {
                    response.body?.string().orEmpty()
                } catch (_: Exception) {
                    ""
                }
                parse(raw)
            }
        }
    } catch (e: IOException) {
        ApiResult.Failure("Serveur de dessin injoignable : ${e.message ?: "réseau indisponible"}")
    } catch (e: Exception) {
        ApiResult.Failure(e.message ?: "Erreur inconnue")
    }

    /** Message d'erreur lisible d'une réponse en échec (`{"error": "…"}` sinon `HTTP <code>`). */
    private fun errorMessage(response: Response): String {
        val raw = try {
            response.body?.string().orEmpty()
        } catch (_: Exception) {
            ""
        }
        return httpErrorMessage(response.code, raw)
    }

    /** Motif machine du relais AI-Helper (`X-AIH-Reason`), `null` s'il est absent. */
    private fun reasonOf(response: Response): String? = try {
        response.header(REASON_HEADER)?.trim()?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    companion object {
        const val REASON_HEADER = "X-AIH-Reason"

        /** 204 : la session n'a encore AUCUNE image (canvas vierge). */
        const val HTTP_NO_CONTENT = 204

        /** Délai d'envoi/lecture d'un PNG (s) : un téléphone en Wi-Fi est lent. */
        const val UPLOAD_TIMEOUT_S = 60L

        private val PNG = "image/png".toMediaType()
    }
}
