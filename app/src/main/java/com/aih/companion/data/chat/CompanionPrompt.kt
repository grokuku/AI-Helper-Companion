package com.aih.companion.data.chat

/**
 * Consigne système du chat du compagnon.
 *
 * ⚠️ PIÈGE SERVEUR : `/api/keywords/llm-process/stream` sert d'origine aux
 * MOTS-CLÉS — son prompt système par défaut parle de mots-clés et n'est pas
 * remplaçable. Le backend ne préfixe RIEN quand `messages[0].role == "system"` :
 * l'application DOIT donc envoyer sa propre consigne en `messages[0]`, sinon le
 * modèle répond comme un extracteur de mots-clés.
 */
object CompanionPrompt {

    /** Consigne courte : identité, langue, format, garde-fous. */
    const val SYSTEM: String =
        "Tu es l'assistant compagnon d'AI-Helper, l'application de génération et de gestion " +
            "d'images. Réponds en français, de façon brève et concrète (quelques phrases ou une " +
            "courte liste), sur un ton amical. Tu peux aider à écrire ou améliorer un prompt " +
            "d'image, expliquer un workflow, un modèle ou un réglage, et répondre à toute " +
            "question générale. Ne produis pas de liste de mots-clés sauf si on te la demande " +
            "explicitement. Si tu ne sais pas, dis-le simplement."

    /** Message système prêt à être envoyé en tête de conversation. */
    val SYSTEM_MESSAGE: ChatMessage = ChatMessage(ChatRole.SYSTEM, SYSTEM)

    /**
     * Conversation prête pour l'API : `messages[0]` = consigne du compagnon,
     * puis l'historique `user`/`assistant` (les bulles d'erreur locales et les
     * rôles inconnus du navigateur sont écartés).
     */
    fun build(history: List<ChatMessage>): List<ChatMessage> {
        val turns = history
            .filter { it.role.conversational && it.text.isNotBlank() }
            .map { ChatMessage(it.role, it.text) }
        return listOf(SYSTEM_MESSAGE) + turns
    }
}
