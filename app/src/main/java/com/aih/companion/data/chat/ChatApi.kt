package com.aih.companion.data.chat

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.ApiRunner
import com.aih.companion.core.net.Http
import com.aih.companion.core.net.Json
import com.aih.companion.core.net.Ndjson
import com.aih.companion.core.net.httpErrorMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Implémentation HTTP du chat sur l'API d'AI-Helper.
 *
 * - appels courts (modèles, historique, mémoire) sur [client] (client partagé
 *   « normal ») ;
 * - streaming sur [streamClient] (client « stream », readTimeout 0) : un tour de
 *   chat peut durer plusieurs minutes.
 *
 * L'URL de base est lue à CHAQUE appel (fournisseur) : changer de serveur dans
 * les Réglages ne demande aucune reconstruction.
 *
 * ⚠️ On ne POSTE JAMAIS `/api/settings` : ce `POST` remplace tout le bloc
 * `users.settings` et écraserait l'historique du navigateur. L'historique lu
 * ici est en lecture seule.
 */
class ChatApi(
    private val client: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val streamClient: OkHttpClient = client,
) : ChatRepository {

    constructor(client: OkHttpClient, baseUrl: String) : this(client, { baseUrl })

    private val baseUrl: String get() = Http.normalizeBase(baseUrlProvider())

    // ── lecture ────────────────────────────────────────────────────────────

    override fun models(): ApiResult<List<ChatModel>> =
        get("/api/llm-models") { ChatModel.parseList(it) }

    override fun browserDiscussions(): ApiResult<List<RemoteDiscussion>> =
        get("/api/settings") { BlobbyHistoryMapper.parseSettings(it) }

    override fun memories(): ApiResult<List<MemoryItem>> =
        get("/api/blobby/memory/list") { MemoryItem.parseList(it) }

    override fun searchMemories(query: String, limit: Int, type: String): ApiResult<List<MemoryItem>> {
        val safeLimit = if (limit < 1) 1 else minOf(limit, MAX_MEMORY_LIMIT)
        val params = ArrayList<Pair<String, String>>(3)
        params.add("q" to query.trim())
        params.add("limit" to safeLimit.toString())
        if (type.isNotBlank()) params.add("type" to type.trim())
        return get("/api/blobby/memory/search", params) { MemoryItem.parseList(it) }
    }

    override fun addMemory(content: String, type: String, importance: Int): ApiResult<Int> {
        val payload = JSONObject()
            .put("content", content.trim())
            .put("type", type.trim().ifEmpty { "episode" })
            .put("importance", importance.coerceIn(1, 5))
        return call(
            path = "/api/blobby/memory",
            method = "POST",
            body = ApiRunner.jsonBody(payload.toString()),
        ) { raw -> Json.int(Json.parseObject(raw), "id") }
    }

    // ── streaming ──────────────────────────────────────────────────────────

    override fun stream(
        presetId: String,
        messages: List<ChatMessage>,
        registerCall: (Call) -> Unit,
    ): Flow<ChatEvent> = flow {
        val request = try {
            Request.Builder()
                .url(buildUrl("/api/keywords/llm-process/stream"))
                .header("Accept", "application/x-ndjson")
                .post(ApiRunner.jsonBody(payload(presetId, messages)))
                .build()
        } catch (e: IllegalArgumentException) {
            emit(ChatEvent.Error(e.message ?: "URL du serveur invalide", "config"))
            return@flow
        }

        val call = streamClient.newCall(request)
        registerCall(call)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val raw = response.body?.string().orEmpty()
                    emit(ChatEvent.Error(httpErrorMessage(response.code, raw), "http_${response.code}"))
                    return@use
                }
                val body = response.body
                if (body == null) {
                    emit(ChatEvent.Error("Réponse vide du serveur", "empty"))
                    return@use
                }
                Ndjson.read(body.source()) { obj ->
                    ChatEvent.parse(obj)?.let { emit(it) }
                }
            }
        } catch (e: IOException) {
            // Un Stop (call.cancel) n'est PAS une erreur : le flux s'arrête simplement.
            if (!call.isCanceled()) {
                emit(
                    ChatEvent.Error(
                        "Connexion interrompue : ${e.message ?: "réseau indisponible"}",
                        "network",
                    )
                )
            }
        }
    }.flowOn(Dispatchers.IO)

    // ── interne ────────────────────────────────────────────────────────────

    /**
     * Corps de la requête de chat.
     *
     * `preset_id` est OBLIGATOIRE ; `messages[0]` doit être la consigne système
     * du compagnon (sinon le backend préfixe son prompt « mots-clés »).
     */
    private fun payload(presetId: String, messages: List<ChatMessage>): String {
        val array = JSONArray()
        messages.filter { it.role.sendable }.forEach { array.put(it.toWire()) }
        val clean = presetId.trim()
        val obj = JSONObject()
        // L'identifiant modèle est un entier ; un preset historique textuel reste accepté.
        if (clean.toIntOrNull() != null) obj.put("preset_id", clean.toInt()) else obj.put("preset_id", clean)
        obj.put("messages", array)
        return obj.toString()
    }

    private fun buildUrl(path: String, query: List<Pair<String, String>> = emptyList()): String =
        Http.buildUrl(baseUrl, path, query)

    private fun <T> get(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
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
                else -> builder.get().build()
            }
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure(e.message ?: "URL invalide")
        }
        return ApiRunner.execute(client, request, parse)
    }

    companion object {
        /** Borne du `?limit=` de la recherche de souvenirs. */
        const val MAX_MEMORY_LIMIT = 20
    }
}
