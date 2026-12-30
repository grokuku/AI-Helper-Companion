package com.aih.companion.data.chat

import com.aih.companion.core.net.Json
import org.json.JSONObject

/**
 * Une discussion de l'historique du NAVIGATEUR Blobby, lue dans
 * `GET /api/settings → blobbyData.discussions.items[]`.
 *
 * LECTURE SEULE : l'application ne réécrit jamais `users.settings` (le `POST`
 * remplace tout le bloc et écraserait l'historique du navigateur). Pour
 * poursuivre une conversation, on en COPIE le contenu dans une discussion
 * locale.
 */
data class RemoteDiscussion(
    val id: String,
    val title: String,
    val msgs: List<ChatMessage>,
    val messageCount: Int,
    val updatedAt: Long,
    val pinned: Boolean,
) {
    val displayTitle: String
        get() = title.ifBlank { if (msgs.isEmpty()) "Discussion du navigateur" else "Discussion du navigateur (${msgs.size})" }

    /** Vrai si le fil porte au moins un message exploitable. */
    val hasMessages: Boolean get() = msgs.isNotEmpty()
}

/**
 * Extraction PURE des discussions Blobby depuis le bloc `settings` de
 * l'utilisateur (`GET /api/settings`).
 *
 * Source de vérité côté navigateur : `blobbyData.discussions` =
 * `{activeId, items:[{id, title, createdAt, updatedAt, pinned, messageCount,
 * msgs:[{role, text}]}]}`. Si `discussions` est absent (ancienne version), on
 * retombe sur le miroir `blobbyData.chatHistory[]` (une seule discussion).
 *
 * Les textes du navigateur sont du HTML (`innerHTML`) : [plainText] les
 * débarrasse des balises, mais SEULEMENT s'il s'agit vraiment de balises HTML
 * (une syntaxe ComfyUI comme `<lora:mon_lora:1>` est préservée telle quelle).
 */
object BlobbyHistoryMapper {

    /** Identifiant synthétique de la discussion issue de `chatHistory` (legacy). */
    const val LEGACY_ID = "browser-legacy"

    private const val LEGACY_TITLE = "Historique du navigateur"

    /** Balises reconnaissables comme du HTML (liste blanche, jamais `<lora:…>`). */
    private val HTML_TAG = Regex(
        "(?i)<\\s*/?\\s*(br|b|i|em|strong|span|div|p|pre|code|img|a|ul|ol|li|table|thead|tbody|tr|td|th|details|summary|small|mark|hr)\\b[^>]*>"
    )
    private val BR_TAG = Regex("(?i)<\\s*br\\s*/?\\s*>")
    private val BLOCK_END = Regex("(?i)<\\s*/\\s*(p|div|li|tr|h[1-6])\\s*>")
    private val ANY_TAG = Regex("<[^>]*>")

    /** Racine `settings` → discussions, triées épinglées puis plus récentes. */
    fun parseSettings(raw: String): List<RemoteDiscussion> {
        val root = try {
            Json.parseObject(raw)
        } catch (_: Exception) {
            return emptyList()
        }
        return parse(root)
    }

    fun parse(root: JSONObject): List<RemoteDiscussion> {
        val blobby = Json.optObject(root, "blobbyData") ?: return emptyList()
        val discussions = Json.optObject(blobby, "discussions")
        val items = Json.objects(Json.optArray(discussions, "items"))
            .mapIndexed { index, obj -> parseItem(obj, "browser-$index") }
        if (items.isNotEmpty()) return sort(items)
        return legacy(blobby)
    }

    // ── interne ────────────────────────────────────────────────────────────

    private fun parseItem(obj: JSONObject, fallbackId: String): RemoteDiscussion {
        val msgs = Json.objects(Json.optArray(obj, "msgs"))
            .map { ChatMessage.parse(it) }
            .map { it.copy(text = plainText(it.text)) }
            .filter { it.text.isNotBlank() }
        return RemoteDiscussion(
            id = idOf(obj) ?: fallbackId,
            title = plainText(Json.str(obj, "title")),
            msgs = msgs,
            messageCount = Json.int(obj, "message_count", Json.int(obj, "messageCount", msgs.size)),
            updatedAt = Json.long(obj, "updatedAt", Json.long(obj, "createdAt", 0L)),
            pinned = Json.bool(obj, "pinned"),
        )
    }

    /** L'id est une chaîne côté navigateur ; on tolère un nombre (index legacy). */
    private fun idOf(obj: JSONObject): String? {
        if (!obj.has("id") || obj.isNull("id")) return null
        val raw = obj.opt("id")?.toString()?.trim().orEmpty()
        return raw.ifEmpty { null }
    }

    private fun legacy(blobby: JSONObject): List<RemoteDiscussion> {
        val msgs = Json.objects(Json.optArray(blobby, "chatHistory"))
            .map { ChatMessage.parse(it) }
            .map { it.copy(text = plainText(it.text)) }
            .filter { it.text.isNotBlank() }
        if (msgs.isEmpty()) return emptyList()
        return listOf(
            RemoteDiscussion(
                id = LEGACY_ID,
                title = LEGACY_TITLE,
                msgs = msgs,
                messageCount = msgs.size,
                updatedAt = 0L,
                pinned = false,
            )
        )
    }

    /** Épinglées d'abord, puis `updatedAt` décroissant, puis `id` décroissant. */
    private fun sort(items: List<RemoteDiscussion>): List<RemoteDiscussion> =
        items.sortedWith(
            compareByDescending<RemoteDiscussion> { it.pinned }
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.id }
        )

    /**
     * HTML du navigateur → texte lisible. Sans balise HTML reconnaissable, le
     * texte est rendu TEL QUEL (les chevrons d'une syntaxe de prompt survivent).
     */
    fun plainText(raw: String): String {
        if (raw.isEmpty() || !HTML_TAG.containsMatchIn(raw)) return raw.trim()
        var text = BR_TAG.replace(raw, "\n")
        text = BLOCK_END.replace(text, "\n")
        text = ANY_TAG.replace(text, "")
        text = text
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
        return text.trim()
    }
}
