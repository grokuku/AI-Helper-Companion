package com.aih.companion.feature.chat

import com.aih.companion.data.chat.ChatMessage
import com.aih.companion.data.chat.ChatModel
import com.aih.companion.data.chat.ChatRole
import com.aih.companion.data.chat.RemoteDiscussion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Réduction pure de l'onglet Chat : streaming, done, erreur mi-flux, Stop. */
class ChatReducerTest {

    private fun model(id: Int, name: String) = ChatModel(
        id = id,
        name = name,
        model = "gpt-test",
        provider = "test",
        supportsVision = false,
        contextLength = 8192,
    )

    private fun state() = ChatUiState(
        models = listOf(model(1, "Premier"), model(2, "Second")),
        modelId = "1",
    )

    private fun send(state: ChatUiState, text: String, id: String = "d1", now: Long = 1_000L) =
        reduceChat(state, ChatAction.Send(text, id, now))

    /** Envoi + démarrage du flux, prêt à recevoir des deltas. */
    private fun streaming(text: String = "Salut"): ChatUiState =
        reduceChat(send(state(), text), ChatAction.StreamStarted)

    // ── envoi ──────────────────────────────────────────────────────────────

    @Test
    fun le_premier_envoi_cree_la_discussion_avec_un_titre_derive() {
        val after = send(state().copy(input = "  Comment écrire un prompt ?  "), "  Comment écrire un prompt ?  ")

        val discussion = after.active
        assertEquals("d1", discussion?.id)
        assertEquals("Comment écrire un prompt ?", discussion?.title)
        assertEquals(listOf(ChatMessage(ChatRole.USER, "Comment écrire un prompt ?")), discussion?.msgs)
        assertEquals(1_000L, discussion?.createdAt)
        assertEquals("le champ est vidé", "", after.input)
        assertNull(after.error)
    }

    @Test
    fun un_envoi_vide_ou_blanc_est_ignore() {
        val initial = state().copy(input = "   ")
        assertEquals(initial, send(initial, "   "))
        assertEquals(initial, send(initial, ""))
    }

    @Test
    fun le_second_envoi_conserve_le_titre_et_le_fil() {
        val first = send(state(), "Premier message")
        val second = send(first.copy(input = "Deuxième"), "Deuxième")

        assertEquals("Premier message", second.active?.title)
        assertEquals(
            listOf(
                ChatMessage(ChatRole.USER, "Premier message"),
                ChatMessage(ChatRole.USER, "Deuxième"),
            ),
            second.active?.msgs,
        )
    }

    @Test
    fun un_envoi_pendant_le_streaming_est_ignore() {
        val busy = streaming().copy(input = "Autre")
        val after = send(busy, "Autre")

        assertEquals("l'état est inchangé", busy, after)
        assertEquals("aucun message ajouté", 2, after.active?.msgs?.size)
        assertEquals("le brouillon est conservé", "Autre", after.input)
    }

    @Test
    fun ouvrir_une_discussion_neuve_vide_le_champ_et_la_selectionne() {
        val after = reduceChat(
            send(state().copy(input = "brouillon"), "bonjour").copy(historyOpen = true),
            ChatAction.NewDiscussion("d2", 2_000L),
        )
        assertEquals("d2", after.activeId)
        assertEquals("", after.input)
        assertFalse(after.historyOpen)
        assertEquals(2, after.discussions.size)
        assertTrue("la discussion neuve n'a pas de titre", after.discussions.first().title.isEmpty())
        assertEquals("Nouvelle discussion", after.discussions.first().displayTitle)
    }

    // ── streaming ──────────────────────────────────────────────────────────

    @Test
    fun le_demarrage_ajoute_une_bulle_assistant_vide() {
        val after = reduceChat(send(state(), "Bonjour"), ChatAction.StreamStarted)

        assertTrue(after.streaming)
        assertEquals(2, after.active?.msgs?.size)
        assertEquals(ChatRole.ASSISTANT, after.active?.msgs?.last()?.role)
        assertEquals("", after.active?.msgs?.last()?.text)
    }

    @Test
    fun les_deltas_s_accumulent_dans_la_bulle_assistant() {
        val after = reduceChat(
            reduceChat(reduceChat(streaming(), ChatAction.Delta("Bon")), ChatAction.Delta("")),
            ChatAction.Delta("jour !"),
        )

        assertEquals("Bonjour !", after.active?.msgs?.last()?.text)
        assertTrue(after.streaming)
        assertEquals(2, after.active?.msgs?.size)
    }

    @Test
    fun un_delta_hors_streaming_est_ignore() {
        val idle = send(state(), "Bonjour")
        assertEquals(idle, reduceChat(idle, ChatAction.Delta("Bonjour")))
    }

    @Test
    fun le_done_remplace_le_texte_par_l_output_du_serveur() {
        val after = reduceChat(
            reduceChat(streaming(), ChatAction.Delta("Bon")),
            ChatAction.Done("Bonjour, c'est l'assistant."),
        )

        assertFalse(after.streaming)
        assertEquals("Bonjour, c'est l'assistant.", after.active?.msgs?.last()?.text)
    }

    @Test
    fun un_done_sans_output_conserve_le_texte_accumule() {
        val after = reduceChat(
            reduceChat(streaming(), ChatAction.Delta("accumulé")),
            ChatAction.Done(""),
        )
        assertEquals("accumulé", after.active?.msgs?.last()?.text)
        assertFalse(after.streaming)
    }

    @Test
    fun un_done_totalement_vide_ne_laisse_pas_de_bulle_fantome() {
        val after = reduceChat(streaming(), ChatAction.Done(""))
        assertFalse(after.streaming)
        assertEquals(listOf(ChatMessage(ChatRole.USER, "Salut")), after.active?.msgs)
    }

    @Test
    fun un_done_hors_streaming_est_ignore() {
        val idle = send(state(), "Bonjour")
        assertEquals(idle, reduceChat(idle, ChatAction.Done("texte")))
    }

    // ── erreur mi-flux ─────────────────────────────────────────────────────

    @Test
    fun une_erreur_mi_flux_conserve_le_partiel_et_ajoute_une_bulle_erreur() {
        val after = reduceChat(
            reduceChat(streaming(), ChatAction.Delta("Début de réponse")),
            ChatAction.StreamError("Rate limite atteint.", "rate_limited"),
        )

        assertFalse(after.streaming)
        val msgs = after.active?.msgs.orEmpty()
        assertEquals(3, msgs.size)
        assertEquals(ChatRole.USER, msgs[0].role)
        assertEquals(ChatMessage(ChatRole.ASSISTANT, "Début de réponse"), msgs[1])
        assertEquals(ChatMessage(ChatRole.ERROR, "Rate limite atteint."), msgs[2])
        assertNull("une erreur de flux n'est pas une erreur d'écran", after.error)
    }

    @Test
    fun une_erreur_avant_tout_delta_retire_la_bulle_vide() {
        val after = reduceChat(streaming(), ChatAction.StreamError("Serveur LLM inaccessible", "llm_unreachable"))

        val msgs = after.active?.msgs.orEmpty()
        assertEquals(2, msgs.size)
        assertEquals(ChatRole.USER, msgs[0].role)
        assertEquals(ChatMessage(ChatRole.ERROR, "Serveur LLM inaccessible"), msgs[1])
        assertFalse(after.streaming)
    }

    @Test
    fun une_erreur_sans_discussion_ouverte_reste_une_erreur_d_ecran() {
        val after = reduceChat(state(), ChatAction.StreamError("Flux cassé", "eof"))
        assertFalse(after.streaming)
        assertEquals("Flux cassé", after.error)
    }

    // ── Stop ───────────────────────────────────────────────────────────────

    @Test
    fun stop_conserve_le_texte_partiel_sans_bulle_d_erreur() {
        val after = reduceChat(
            reduceChat(streaming(), ChatAction.Delta("Réponse partielle")),
            ChatAction.Stopped,
        )

        assertFalse(after.streaming)
        assertEquals(
            listOf(
                ChatMessage(ChatRole.USER, "Salut"),
                ChatMessage(ChatRole.ASSISTANT, "Réponse partielle"),
            ),
            after.active?.msgs,
        )
        assertNull(after.error)
    }

    @Test
    fun stop_avant_tout_delta_retire_la_bulle_vide() {
        val after = reduceChat(streaming(), ChatAction.Stopped)
        assertFalse(after.streaming)
        assertEquals(listOf(ChatMessage(ChatRole.USER, "Salut")), after.active?.msgs)
    }

    @Test
    fun stop_hors_streaming_est_ignore() {
        val idle = send(state(), "Salut")
        assertEquals(idle, reduceChat(idle, ChatAction.Stopped))
    }

    @Test
    fun apres_un_stop_un_nouvel_envoi_repart_normalement() {
        val stopped = reduceChat(streaming(), ChatAction.Stopped)
        val resent = reduceChat(stopped.copy(input = "On continue"), ChatAction.Send("On continue", "d2", 2_000L))
        val again = reduceChat(resent, ChatAction.StreamStarted)

        assertTrue(again.streaming)
        assertEquals(3, again.active?.msgs?.size)
        assertEquals(ChatRole.ASSISTANT, again.active?.msgs?.last()?.role)
    }

    // ── modèles ────────────────────────────────────────────────────────────

    @Test
    fun les_modeles_charges_choisissent_le_premier_si_le_preset_est_inconnu() {
        val after = reduceChat(
            ChatUiState(models = emptyList(), modelId = "99", modelsLoading = true),
            ChatAction.ModelsLoaded(listOf(model(7, "Sept"), model(8, "Huit"))),
        )

        assertEquals("7", after.modelId)
        assertFalse(after.modelsLoading)
        assertEquals("Sept — gpt-test", after.selectedModel?.label)
    }

    @Test
    fun les_modeles_charges_gardent_le_preset_deja_choisi() {
        val after = reduceChat(
            ChatUiState(modelId = "8", modelsLoading = true),
            ChatAction.ModelsLoaded(listOf(model(7, "Sept"), model(8, "Huit"))),
        )
        assertEquals("8", after.modelId)
    }

    @Test
    fun une_liste_de_modeles_vide_laisse_l_ecran_signaler_l_absence_de_modele() {
        val after = reduceChat(ChatUiState(modelsLoading = true), ChatAction.ModelsLoaded(emptyList()))
        assertEquals("", after.modelId)
        assertTrue(after.noModel)
        assertFalse(after.canSend)
    }

    @Test
    fun un_echec_de_chargement_des_modeles_affiche_une_erreur_d_ecran() {
        val after = reduceChat(ChatUiState(modelsLoading = true), ChatAction.ModelsFailed("Clé API refusée (401)"))
        assertFalse(after.modelsLoading)
        assertEquals("Clé API refusée (401)", after.error)
    }

    @Test
    fun canSend_exige_un_texte_un_modele_et_aucun_streaming() {
        val ready = state().copy(input = "Bonjour")
        assertTrue(ready.canSend)
        assertFalse(ready.copy(input = "  ").canSend)
        assertFalse(ready.copy(modelId = "").canSend)
        assertFalse(ready.copy(streaming = true).canSend)
    }

    // ── discussions locales vs navigateur ──────────────────────────────────

    @Test
    fun supprimer_la_discussion_active_bascule_sur_la_suivante() {
        val two = send(send(state(), "un", "d1"), "deux", "d2")
        val after = reduceChat(two, ChatAction.DeleteDiscussion("d2"))

        assertEquals(1, after.discussions.size)
        assertEquals("d1", after.activeId)
        assertFalse(after.streaming)
    }

    @Test
    fun supprimer_une_discussion_inconnue_ne_change_rien() {
        val initial = send(state(), "un", "d1")
        assertEquals(initial, reduceChat(initial, ChatAction.DeleteDiscussion("inconnue")))
    }

    @Test
    fun selectionner_une_discussion_inconnue_est_ignore() {
        val initial = send(state(), "un", "d1")
        assertEquals(initial, reduceChat(initial, ChatAction.SelectDiscussion("inconnue")))
    }

    @Test
    fun copier_une_discussion_du_navigateur_cree_une_discussion_locale() {
        val remote = RemoteDiscussion(
            id = "browser-1",
            title = "Discussion du navigateur",
            msgs = listOf(
                ChatMessage(ChatRole.USER, "Bonjour"),
                ChatMessage(ChatRole.ASSISTANT, "Salut !"),
                ChatMessage(ChatRole.OTHER, "action"),
                ChatMessage(ChatRole.ERROR, "vieux message d'erreur"),
            ),
            messageCount = 4,
            updatedAt = 5_000L,
            pinned = false,
        )

        val after = reduceChat(state(), ChatAction.CopyRemote(remote, "local-1", 9_000L))

        val created = after.active
        assertEquals("local-1", created?.id)
        assertEquals("Discussion du navigateur", created?.title)
        assertEquals(
            "les rôles non conversationnels sont écartés",
            listOf(
                ChatMessage(ChatRole.USER, "Bonjour"),
                ChatMessage(ChatRole.ASSISTANT, "Salut !"),
            ),
            created?.msgs,
        )
        assertEquals(1, after.discussions.size)
    }

    // ── mémoire ────────────────────────────────────────────────────────────

    @Test
    fun le_compteur_de_souvenirs_suit_le_chargement() {
        val loading = reduceChat(state(), ChatAction.MemoriesLoading)
        assertNull(loading.memoryCount)

        val loaded = reduceChat(
            loading,
            ChatAction.MemoriesLoaded(
                listOf(
                    com.aih.companion.data.chat.MemoryItem(1, "fact", "aime le bleu", 4),
                    com.aih.companion.data.chat.MemoryItem(2, "episode", "a dessiné hier", 3),
                )
            ),
        )
        assertEquals(2, loaded.memoryCount)
        assertFalse(loaded.memoriesLoading)
    }

    // ── titre dérivé ───────────────────────────────────────────────────────

    @Test
    fun le_titre_derive_normalise_les_espaces_et_tronque_proprement() {
        assertEquals("", deriveTitle("   "))
        assertEquals("Salut toi", deriveTitle("  Salut\n  toi  "))

        val long = deriveTitle("a".repeat(120))
        assertEquals(DEFAULT_TITLE_LENGTH, long.length)
        assertTrue(long.endsWith("…"))
    }
}
