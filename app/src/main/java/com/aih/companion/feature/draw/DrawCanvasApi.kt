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
 * Deux clients, et deux seulement :
 *  - [client] = [com.aih.companion.core.net.AppNet.pack] : AUCUN Bearer (la clé
 *    de l'app ne sort jamais vers le pack) et AUCUNE redirection suivie (un
 *    portail de connexion qui redirige vers sa page de login n'est pas « le
 *    serveur répond ») ;
 *  - [relayClient] = [com.aih.companion.core.net.AppNet.normal] (Bearer de
 *    l'app) : utilisé UNIQUEMENT pour `GET /api/comfy/draw-session/<jeton>`,
 *    la route du RELAIS qui exige l'authentification et qui, elle seule, dit
 *    quelle node est visée (cible + réglages).
 *
 * Les routes de dessin (`/draw/<jeton>…`) sont publiques par jeton, en direct
 * comme derrière le relais AI-Helper : le jeton est dans le CHEMIN, jamais
 * dans la query.
 */
class DrawCanvasApi(
    private val client: OkHttpClient,
    private val relayClient: OkHttpClient = client,
) {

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
     * Résolution CIBLE pour des réglages donnés (`GET …/node-image/size?…`).
     *
     * C'est la SOURCE UNIQUE du calcul (la formule et les tables vivent dans la
     * Resolution Preset v2 du pack, jamais dans l'app) : on envoie les SIX
     * réglages de la node et on lit `{width, height}`.
     *
     *  - DIRECT → `GET {base}/aih/node-image/size?model_type=…&…` (pack, sans Bearer) ;
     *  - RELAIS → `GET {base}/api/comfy/draw/<jeton>/node-image/size?…` — route
     *    PUBLIQUE par jeton (comme l'image et l'envoi) : le relais relaie la
     *    query au pack de l'utilisateur propriétaire du jeton.
     *
     * Les six réglages sont TOUJOURS envoyés : sans eux, le relais retomberait
     * sur ceux de la session — c'est-à-dire sur d'ANCIENS choix au moment où
     * l'utilisateur vient d'en changer.
     */
    fun size(targets: DrawTargets, resolution: DrawResolutionSettings): ApiResult<Pair<Int, Int>> {
        val url = DrawTransport.sizeUrl(targets.sizeUrl, resolution)
        return call(client, url, ::buildGet) { raw ->
            DrawTransport.parseSize(raw)
                ?.let { (width, height) -> ApiResult.Ok(width to height) }
                ?: ApiResult.Failure("Résolution cible illisible")
        }
    }

    /**
     * Lit la session : cible + réglages de la node visée.
     *
     *  - DIRECT → `GET {base}/aih/draw-session/<jeton>` sur le pack (sans Bearer) ;
     *  - RELAIS → `GET {base}/api/comfy/draw-session/<jeton>` sur AI-Helper (avec
     *    le Bearer de l'app). C'est la VRAIE cible de la node : `/node-image/size`
     *    ne répondait que la cible par défaut du serveur.
     *
     * REPLI (relais seulement) : si cette route échoue (serveur plus ancien,
     * refus, réponse illisible), on retombe sur `…/node-image/size` — la taille
     * est connue mais le MODE ne l'est pas (`null`) : l'app n'enverra alors
     * aucun `resize_mode` et le pack gardera celui de sa node.
     */
    fun session(targets: DrawTargets): ApiResult<DrawSessionInfo> {
        val http = if (targets.relayed) relayClient else client
        val session = call(http, targets.sessionUrl, ::buildGet) { raw ->
            DrawTransport.parseSession(raw)
                ?.let { ApiResult.Ok(it) }
                ?: ApiResult.Failure("Réponse de session illisible")
        }
        if (session.isOk || !targets.relayed) return session
        return call(client, targets.sizeUrl, ::buildGet) { raw ->
            DrawTransport.parseSize(raw)
                ?.let { (width, height) ->
                    ApiResult.Ok(
                        DrawSessionInfo(
                            width = width,
                            height = height,
                            // Mode INCONNU : le pack garde le sien.
                            resizeMode = null,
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
        http: OkHttpClient,
        url: String,
        build: (String) -> Request,
        crossinline parse: (String) -> ApiResult<T>,
    ): ApiResult<T> {
        val request = try {
            build(url)
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure("URL du dessin invalide")
        }
        return execute(http, request, parse)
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
