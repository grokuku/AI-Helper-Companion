package com.aih.companion.data.gallery

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.ApiRunner
import com.aih.companion.core.net.Http
import com.aih.companion.core.net.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Implémentation HTTP de [GalleryRepository] sur l'API `/api/media` d'AI-Helper.
 *
 * L'URL de base est lue à CHAQUE appel (fournisseur) : changer de serveur dans
 * les Réglages ne demande pas de reconstruire le dépôt ni le view model.
 */
class GalleryApi(
    private val client: OkHttpClient,
    private val baseUrlProvider: () -> String,
) : GalleryRepository {

    constructor(client: OkHttpClient, baseUrl: String) : this(client, { baseUrl })

    private val baseUrl: String get() = Http.normalizeBase(baseUrlProvider())

    override fun list(filters: GalleryFilters, page: Int, limit: Int): ApiResult<GalleryPage> {
        val safePage = if (page < 1) 1 else page
        val safeLimit = if (limit < 1) DEFAULT_LIMIT else minOf(limit, MAX_LIMIT)
        val query = ArrayList<Pair<String, String>>(8 + filters.activeCount)
        query.add("page" to safePage.toString())
        query.add("limit" to safeLimit.toString())
        query.addAll(filters.toQueryParams())
        return get("/api/media", query) { GalleryPage.parse(it) }
    }

    override fun folders(status: MediaStatus): ApiResult<List<FolderCount>> =
        get("/api/media/folders", statusQuery(status)) { FolderCount.parseList(it) }

    override fun formats(status: MediaStatus): ApiResult<List<FormatCount>> =
        get("/api/media/formats", statusQuery(status)) { FormatCount.parseList(it) }

    override fun tags(status: MediaStatus): ApiResult<List<TagCount>> =
        get("/api/media/tags", statusQuery(status)) { TagCount.parseList(it) }

    override fun setFavorite(id: Int, favorite: Boolean): ApiResult<GalleryItem> {
        val body = JSONObject().put("favorite", favorite).toString()
        return call(
            path = "/api/media/$id/favorite",
            method = "POST",
            body = ApiRunner.jsonBody(body),
        ) { GalleryItem.parse(Json.parseObject(it)) }
    }

    override fun trash(id: Int): ApiResult<GalleryItem> =
        call(path = "/api/media/$id", method = "DELETE") { GalleryItem.parse(Json.parseObject(it)) }

    override fun restore(id: Int): ApiResult<GalleryItem> =
        call(path = "/api/media/$id/restore", method = "POST") { GalleryItem.parse(Json.parseObject(it)) }

    override fun downloadToFile(id: Int, dest: File): ApiResult<File> {
        val request = try {
            Request.Builder().url(buildUrl("/api/media/$id/download")).get().build()
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure(e.message ?: "URL invalide")
        }
        return try {
            client.newCall(request).execute().use { response ->
                val body = response.body
                val outcome: ApiResult<File> = when {
                    !response.isSuccessful ->
                        ApiResult.HttpError(
                            response.code,
                            "Téléchargement impossible (${response.code})",
                        )

                    body == null -> ApiResult.Failure("Réponse vide du serveur")

                    else -> {
                        dest.parentFile?.mkdirs()
                        dest.outputStream().use { output ->
                            body.byteStream().use { input -> input.copyTo(output) }
                        }
                        ApiResult.Ok(dest)
                    }
                }
                outcome
            }
        } catch (e: IOException) {
            ApiResult.Failure("Téléchargement échoué : ${e.message ?: "réseau indisponible"}")
        } catch (e: Exception) {
            ApiResult.Failure(e.message ?: "Téléchargement échoué")
        }
    }

    override fun createAlbum(title: String, ids: List<Int>): ApiResult<Int> {
        val payload = JSONObject()
        payload.put("title", title)
        payload.put("ids", JSONArray(ids))
        return call(
            path = "/api/albums",
            method = "POST",
            body = ApiRunner.jsonBody(payload.toString()),
        ) { raw ->
            val album = Json.optObject(Json.parseObject(raw), "album")
            if (album == null) 0 else Json.int(album, "id")
        }
    }

    // ── interne ────────────────────────────────────────────────────────────

    private fun statusQuery(status: MediaStatus): List<Pair<String, String>> =
        if (status == MediaStatus.COMPLETE) emptyList() else listOf("status" to status.api)

    private fun buildUrl(path: String, query: List<Pair<String, String>> = emptyList()): String =
        Http.buildUrl(baseUrl, path, query)

    private fun <T> get(
        path: String,
        query: List<Pair<String, String>>,
        parse: (String) -> T,
    ): ApiResult<T> = call(path = path, query = query, method = "GET", parse = parse)

    private fun <T> call(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        method: String = "GET",
        body: RequestBody? = null,
        parse: (String) -> T,
    ): ApiResult<T> {
        val request = try {
            val builder = Request.Builder().url(buildUrl(path, query))
            when (method) {
                "POST" -> builder.post(body ?: ApiRunner.emptyBody()).build()
                "DELETE" -> builder.delete().build()
                else -> builder.get().build()
            }
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure(e.message ?: "URL invalide")
        }
        return ApiRunner.execute(client, request, parse)
    }

    companion object {
        const val DEFAULT_LIMIT = 60

        /** Borne serveur de `?limit=` (au-delà, le serveur clampe silencieusement). */
        const val MAX_LIMIT = 200
    }
}
