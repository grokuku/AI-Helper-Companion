package com.aih.companion.data.chat

import com.aih.companion.core.net.Json
import org.json.JSONArray
import org.json.JSONObject

/**
 * Rôle d'un message de conversation.
 *
 * [wire] est la valeur envoyée à l'API (`messages[].role`) ; les rôles qui ne
 * partent jamais au modèle (`ERROR` local, `OTHER` issu du navigateur) sont
 * filtrés par [sendable].
 */
enum class ChatRole(val wire: String, val label: String) {
    /** Consigne système — uniquement celle injectée en `messages[0]` par le compagnon. */
    SYSTEM("system", "Système"),
    USER("user", "Vous"),
    ASSISTANT("assistant", "Assistant"),

    /** Bulle d'erreur locale (jamais envoyée au modèle). */
    ERROR("error", "Erreur"),

    /** Rôle inconnu côté navigateur (ex. « action ») : affiché, jamais envoyé. */
    OTHER("other", "—");

    /** Seuls system/user/assistant partent à l'API. */
    val sendable: Boolean get() = this == SYSTEM || this == USER || this == ASSISTANT

    /** Seuls user/assistant composent l'HISTORIQUE envoyé (la consigne système est à part). */
    val conversational: Boolean get() = this == USER || this == ASSISTANT

    companion object {
        /**
         * Normalise le rôle d'un message, y compris l'historique du navigateur
         * Blobby qui écrit `blobby` pour l'assistant.
         */
        fun fromWire(raw: String?): ChatRole = when (raw?.trim()?.lowercase()) {
            "system" -> SYSTEM
            "user" -> USER
            "assistant", "blobby", "ai", "bot" -> ASSISTANT
            "error" -> ERROR
            else -> OTHER
        }
    }
}

/** Un message de conversation (`role` + texte affiché). */
data class ChatMessage(val role: ChatRole, val text: String) {
    /** Représentation d'envoi (`{role, content}`) attendue par l'API. */
    fun toWire(): JSONObject = JSONObject()
        .put("role", role.wire)
        .put("content", text)

    companion object {
        /** Lit un message ; accepte `text` (Blobby) ou `content` (format OpenAI). */
        fun parse(obj: JSONObject): ChatMessage {
            val text = if (obj.has("text")) Json.str(obj, "text") else Json.str(obj, "content")
            return ChatMessage(ChatRole.fromWire(Json.str(obj, "role")), text)
        }
    }
}

/**
 * Une discussion LOCALE (créée dans l'application) :
 * `{id, title, msgs[{role,text}], createdAt}`.
 *
 * Elle n'est jamais poussée vers `/api/settings` : ce POST remplace tout le bloc
 * `users.settings` et écraserait l'historique du navigateur.
 */
data class LocalDiscussion(
    val id: String,
    val title: String,
    val msgs: List<ChatMessage>,
    val createdAt: Long,
) {
    /** Titre affichable (une discussion neuve n'a pas encore de titre dérivé). */
    val displayTitle: String get() = title.ifBlank { DEFAULT_TITLE }

    companion object {
        const val DEFAULT_TITLE = "Nouvelle discussion"
    }
}

/**
 * Un modèle visible (`GET /api/llm-models`).
 *
 * Le champ `id` de la table des modèles EST le `preset_id` attendu par
 * `/api/keywords/llm-process/stream` (voir `llm_store.get_model`).
 */
data class ChatModel(
    val id: Int,
    val name: String,
    val model: String,
    val provider: String,
    val supportsVision: Boolean,
    val contextLength: Int?,
) {
    /** Identifiant à envoyer comme `preset_id`. */
    val presetId: String get() = id.toString()

    /** Libellé du sélecteur : le nom si distingué, sinon l'identifiant modèle. */
    val label: String
        get() = when {
            name.isNotBlank() && model.isNotBlank() && name != model -> "$name — $model"
            name.isNotBlank() -> name
            model.isNotBlank() -> model
            else -> "Modèle $id"
        }

    companion object {

        /**
         * `GET /api/llm-models` répond un TABLEAU JSON de modèles ; on tolère
         * aussi une enveloppe `{models: [...]}` / `{items: [...]}`.
         */
        fun parseList(raw: String): List<ChatModel> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val array: JSONArray? = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val obj = Json.parseObject(trimmed)
                Json.optArray(obj, "models") ?: Json.optArray(obj, "items")
            }
            return Json.objects(array).mapNotNull { parse(it) }
        }

        fun parse(obj: JSONObject): ChatModel? {
            val id = Json.int(obj, "id", -1)
            if (id < 0) return null
            return ChatModel(
                id = id,
                name = Json.str(obj, "name"),
                model = Json.str(obj, "model"),
                provider = Json.str(obj, "provider_name", Json.str(obj, "provider")),
                supportsVision = Json.bool(obj, "supports_vision"),
                contextLength = Json.longOrNull(obj, "context_length")?.toInt(),
            )
        }
    }
}

/** Consommation de jetons d'un tour (`usage` de l'évènement `done`). */
data class ChatUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
) {
    companion object {
        fun parse(obj: JSONObject?): ChatUsage? {
            if (obj == null) return null
            val prompt = Json.int(obj, "prompt_tokens")
            val completion = Json.int(obj, "completion_tokens")
            val total = Json.int(obj, "total_tokens", prompt + completion)
            if (prompt == 0 && completion == 0 && total == 0) return null
            return ChatUsage(prompt, completion, total)
        }
    }
}

/**
 * Évènement du flux NDJSON de `POST /api/keywords/llm-process/stream`.
 *
 * Le serveur émet : `{"status":"start","idle_timeout":N}`, des
 * `{"status":"delta","text":"…"}`, des `{"status":"keepalive"}` puis soit
 * `{"status":"done", output, usage, max_context, context_source}` soit
 * `{"status":"error","error":"…","code":"…"}`.
 */
sealed class ChatEvent {
    /** Le flux démarre ; [idleTimeoutSeconds] est le watchdog d'inactivité serveur. */
    data class Start(val idleTimeoutSeconds: Int) : ChatEvent()

    /** Fragment de contenu (à concaténer). */
    data class Delta(val text: String) : ChatEvent()

    /** Le modèle n'a rien produit depuis ~5 s : le flux est vivant, rien à afficher. */
    object KeepAlive : ChatEvent()

    /** Fin nominale : [output] est le texte COMPLET, [usage] les jetons consommés. */
    data class Done(
        val output: String,
        val usage: ChatUsage? = null,
        val maxContext: Int? = null,
        val contextSource: String = "",
    ) : ChatEvent()

    /** Échec : [code] vaut p. ex. `llm_idle_timeout`, `rate_limited`, `llm_unreachable`. */
    data class Error(val message: String, val code: String = "") : ChatEvent()

    companion object {

        /** Traduit une ligne NDJSON en évènement ; `null` si le `status` est inconnu. */
        fun parse(obj: JSONObject): ChatEvent? = when (Json.str(obj, "status").trim().lowercase()) {
            "start" -> Start(Json.int(obj, "idle_timeout"))
            "delta" -> Delta(Json.str(obj, "text"))
            "keepalive" -> KeepAlive
            "done" -> Done(
                output = Json.str(obj, "output"),
                usage = ChatUsage.parse(Json.optObject(obj, "usage")),
                maxContext = Json.longOrNull(obj, "max_context")?.toInt(),
                contextSource = Json.str(obj, "context_source"),
            )
            "error" -> Error(
                message = Json.str(obj, "error").ifBlank { DEFAULT_ERROR },
                code = Json.str(obj, "code"),
            )
            else -> null
        }

        const val DEFAULT_ERROR = "Le modèle a échoué sans message d'erreur"
    }
}

/**
 * Un souvenir Blobby (`/api/blobby/memory/list`, `/search`, `POST`).
 *
 * `list` répond `{memories:[…], count}` ; `search` répond `{results:[…], mode}`.
 */
data class MemoryItem(
    val id: Int,
    val type: String,
    val content: String,
    val importance: Int,
) {
    /** Libellé français du type de souvenir. */
    val typeLabel: String get() = when (type) {
        "episode" -> "épisode"
        "fact" -> "fait"
        "personality" -> "personnalité"
        "relationship" -> "relation"
        else -> type.ifBlank { "souvenir" }
    }

    companion object {

        fun parse(obj: JSONObject): MemoryItem = MemoryItem(
            id = Json.int(obj, "id"),
            type = Json.str(obj, "type", "episode"),
            content = Json.str(obj, "content"),
            importance = Json.int(obj, "importance", 3),
        )

        /** Accepte `{memories:[…]}` (list) comme `{results:[…]}` (search). */
        fun parseList(raw: String): List<MemoryItem> {
            val obj = Json.parseObject(raw)
            val array = Json.optArray(obj, "memories") ?: Json.optArray(obj, "results")
            return Json.objects(array).map { parse(it) }
        }

        /** Compteur du endpoint `list` : `count` s'il est là, sinon la taille de la liste. */
        fun parseCount(raw: String): Int {
            val obj = Json.parseObject(raw)
            val array = Json.optArray(obj, "memories")
            return if (obj.has("count")) Json.int(obj, "count") else (array?.length() ?: 0)
        }
    }
}
