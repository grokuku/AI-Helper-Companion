package com.aih.companion.data.monitor

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.ApiRunner
import com.aih.companion.core.net.Http
import com.aih.companion.core.net.httpErrorMessage
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Implémentation HTTP du monitoring sur les routes d'AI-Helper
 * (`/api/comfy/monitor` et `/api/comfy/monitor/preview`).
 *
 * Les deux routes exigent le Bearer de l'app : le client reçu est celui de
 * [com.aih.companion.core.net.AppNet.normal], dont l'intercepteur ajoute
 * l'en-tête `Authorization` à chaque requête (celui-là même qui sert les
 * vignettes Coil). Aucun cache client n'est configuré sur ce client : la trame
 * de prévisualisation (`Cache-Control: no-store`) est donc relue à chaque
 * sondage.
 *
 * L'URL de base est lue à CHAQUE appel (fournisseur) : changer de serveur dans
 * les Réglages ne demande aucune reconstruction.
 */
class MonitorApi(
    private val client: OkHttpClient,
    private val baseUrlProvider: () -> String,
) : MonitorRepository {

    constructor(client: OkHttpClient, baseUrl: String) : this(client, { baseUrl })

    private val baseUrl: String get() = Http.normalizeBase(baseUrlProvider())

    override fun snapshot(): ApiResult<MonitorSnapshot> {
        val request = buildRequest(SNAPSHOT_PATH) ?: return invalidUrl()
        return ApiRunner.execute(client, request) { MonitorSnapshot.parse(it) }
    }

    /**
     * Trame de prévisualisation en OCTETS.
     *
     * 404 → [ApiResult.HttpError] de code 404 (« aucune trame en cours »), 503 →
     * relais non configuré, 401 → clé refusée. Le décodage en image est laissé
     * à l'UI (BitmapFactory n'existe pas en test JVM).
     */
    override fun preview(): ApiResult<ByteArray> {
        val request = buildRequest(PREVIEW_PATH) ?: return invalidUrl()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val raw = response.body?.string().orEmpty()
                    ApiResult.HttpError(response.code, httpErrorMessage(response.code, raw))
                } else {
                    val bytes = response.body?.bytes()
                    if (bytes == null || bytes.isEmpty()) {
                        ApiResult.Failure("Image de prévisualisation vide")
                    } else {
                        ApiResult.Ok(bytes)
                    }
                }
            }
        } catch (e: IOException) {
            ApiResult.Failure("Connexion impossible : ${e.message ?: "réseau indisponible"}")
        } catch (e: Exception) {
            ApiResult.Failure(e.message ?: "Erreur inconnue")
        }
    }

    private fun buildRequest(path: String): Request? = try {
        Request.Builder().url(Http.buildUrl(baseUrl, path)).get().build()
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun invalidUrl(): ApiResult.Failure = ApiResult.Failure("URL du serveur invalide")

    companion object {

        const val SNAPSHOT_PATH = "/api/comfy/monitor"

        const val PREVIEW_PATH = "/api/comfy/monitor/preview"
    }
}
