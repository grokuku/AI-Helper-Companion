package com.aih.companion.data.chat

import com.aih.companion.core.net.ApiResult
import kotlinx.coroutines.flow.Flow
import okhttp3.Call

/**
 * Accès aux données du chat (interface : les tests JVM injectent un faux dépôt
 * synchrone, comme pour la galerie).
 */
interface ChatRepository {

    /** Modèles visibles (`GET /api/llm-models`) → alimente le `preset_id`. */
    fun models(): ApiResult<List<ChatModel>>

    /**
     * Discussions du NAVIGATEUR (`GET /api/settings → blobbyData.discussions`),
     * en lecture seule.
     */
    fun browserDiscussions(): ApiResult<List<RemoteDiscussion>>

    /** Souvenirs Blobby (`GET /api/blobby/memory/list`). */
    fun memories(): ApiResult<List<MemoryItem>>

    /** Recherche sémantique de souvenirs (`GET /api/blobby/memory/search`). */
    fun searchMemories(query: String, limit: Int = 5, type: String = ""): ApiResult<List<MemoryItem>>

    /** Ajoute un souvenir (`POST /api/blobby/memory`) → son identifiant. */
    fun addMemory(content: String, type: String = "episode", importance: Int = 3): ApiResult<Int>

    /**
     * Envoie la conversation en STREAMING NDJSON
     * (`POST /api/keywords/llm-process/stream`) et émet les évènements au fil de
     * l'eau.
     *
     * [registerCall] reçoit l'appel OkHttp dès son lancement : l'appelant peut
     * le `cancel()` pour le bouton Stop (une lecture bloquante n'est pas
     * interrompue par l'annulation de la coroutine seule).
     */
    fun stream(
        presetId: String,
        messages: List<ChatMessage>,
        registerCall: (Call) -> Unit = {},
    ): Flow<ChatEvent>
}
