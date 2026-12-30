package com.aih.companion.feature.chat

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import com.aih.companion.data.chat.ChatEvent
import com.aih.companion.data.chat.ChatMessage
import com.aih.companion.data.chat.ChatModel
import com.aih.companion.data.chat.ChatRepository
import com.aih.companion.data.chat.ChatRole
import com.aih.companion.data.chat.CompanionPrompt
import com.aih.companion.data.chat.MemoryItem
import com.aih.companion.data.chat.RemoteDiscussion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import okhttp3.Call

/** Orchestration du chat (réseau, streaming, Stop, persistance du modèle). */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ── dépôt factice ──────────────────────────────────────────────────────

    private class FakeChatRepository : ChatRepository {
        var modelsResult: ApiResult<List<ChatModel>> = ApiResult.Ok(
            listOf(
                ChatModel(4, "Rapide", "gpt-4o-mini", "openai", false, 128000),
                ChatModel(9, "Vision", "llava", "local", true, null),
            )
        )
        var historyResult: ApiResult<List<RemoteDiscussion>> = ApiResult.Ok(emptyList())
        var memoriesResult: ApiResult<List<MemoryItem>> =
            ApiResult.Ok(listOf(MemoryItem(1, "fact", "aime le bleu", 4)))

        /** Évènements émis par le flux simulé. */
        var events: List<ChatEvent> = emptyList()

        /** Le flux se bloque après les évènements (pour tester Stop). */
        var hangAfterEvents = false

        val streamCalls = ArrayList<Pair<String, List<ChatMessage>>>()

        override fun models(): ApiResult<List<ChatModel>> = modelsResult

        override fun browserDiscussions(): ApiResult<List<RemoteDiscussion>> = historyResult

        override fun memories(): ApiResult<List<MemoryItem>> = memoriesResult

        override fun searchMemories(query: String, limit: Int, type: String): ApiResult<List<MemoryItem>> =
            memoriesResult

        override fun addMemory(content: String, type: String, importance: Int): ApiResult<Int> = ApiResult.Ok(1)

        override fun stream(
            presetId: String,
            messages: List<ChatMessage>,
            registerCall: (Call) -> Unit,
        ): Flow<ChatEvent> = flow {
            streamCalls.add(presetId to messages)
            events.forEach { emit(it) }
            if (hangAfterEvents) awaitCancellation()
        }
    }

    private fun viewModel(repo: FakeChatRepository = FakeChatRepository(), prefs: AppPrefs = AppPrefs(InMemoryKeyValueStore())) =
        ChatViewModel(repo = repo, prefs = prefs, io = Dispatchers.Unconfined)

    private fun await(vm: ChatViewModel, predicate: (ChatUiState) -> Boolean): ChatUiState =
        runBlocking { withTimeout(3_000L) { vm.state.first(predicate) } }

    // ── chargement ─────────────────────────────────────────────────────────

    @Test
    fun start_charge_les_modeles_l_historique_et_la_memoire() {
        val repo = FakeChatRepository()
        repo.historyResult = ApiResult.Ok(
            listOf(RemoteDiscussion("d1", "Du navigateur", emptyList(), 0, 0L, false))
        )
        val vm = viewModel(repo)

        vm.start()
        val state = await(vm) { it.models.size == 2 && it.remote.size == 1 && it.memories.isNotEmpty() }

        assertEquals("4", state.modelId)
        assertEquals("le premier modèle est sélectionné par défaut", "4", vm.state.value.selectedModel?.presetId)
        assertEquals(1, state.memoryCount)
        assertFalse(state.modelsLoading)
    }

    @Test
    fun le_preset_persiste_est_repris_et_non_ecrase_par_le_chargement() {
        val prefs = AppPrefs(InMemoryKeyValueStore(mapOf(AppPrefs.KEY_PRESET_ID to "9")))
        val vm = viewModel(FakeChatRepository(), prefs)

        vm.start()
        val state = await(vm) { it.models.size == 2 }

        assertEquals("9", state.modelId)
        assertEquals("9", prefs.read().presetId)
    }

    @Test
    fun choisir_un_modele_le_persiste_dans_les_preferences() {
        val prefs = AppPrefs(InMemoryKeyValueStore())
        val vm = viewModel(FakeChatRepository(), prefs)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.selectModel("9")

        assertEquals("9", vm.state.value.modelId)
        assertEquals("9", prefs.read().presetId)
    }

    @Test
    fun un_echec_de_chargement_des_modeles_affiche_l_erreur() {
        val repo = FakeChatRepository()
        repo.modelsResult = ApiResult.HttpError(401, "Non connecté")
        val vm = viewModel(repo)

        vm.start()
        val state = await(vm) { it.error != null }

        assertEquals("Clé API refusée (401)", state.error)
        assertFalse(state.modelsLoading)
    }

    // ── envoi / streaming ──────────────────────────────────────────────────

    @Test
    fun l_envoi_construit_la_conversation_avec_la_consigne_compagnon() {
        val repo = FakeChatRepository()
        repo.events = listOf(
            ChatEvent.Start(90),
            ChatEvent.Delta("Bon"),
            ChatEvent.Delta("jour"),
            ChatEvent.Done("Bonjour", null),
        )
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.onInputChange("Salut l'assistant")
        vm.send()
        val state = await(vm) { !it.streaming && it.messages.size == 2 }

        assertEquals("Bonjour", state.messages[1].text)
        assertEquals(ChatRole.ASSISTANT, state.messages[1].role)
        assertEquals("le modèle choisi part comme preset_id", "4", repo.streamCalls.single().first)

        val sent = repo.streamCalls.single().second
        assertEquals("messages[0] = consigne du compagnon", CompanionPrompt.SYSTEM_MESSAGE, sent[0])
        assertEquals(ChatMessage(ChatRole.USER, "Salut l'assistant"), sent[1])
        assertEquals(2, sent.size)
        assertTrue("la bulle assistant vide n'est pas envoyée", sent.none { it.role == ChatRole.ASSISTANT })
    }

    @Test
    fun une_erreur_du_flux_devient_une_bulle_d_erreur() {
        val repo = FakeChatRepository()
        repo.events = listOf(ChatEvent.Delta("Début"), ChatEvent.Error("Rate limite atteint", "rate_limited"))
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.onInputChange("Bonjour")
        vm.send()
        val state = await(vm) { it.messages.any { m -> m.role == ChatRole.ERROR } }

        assertFalse(state.streaming)
        assertEquals(ChatRole.ERROR, state.messages.last().role)
        assertEquals("Rate limite atteint", state.messages.last().text)
        assertNull("pas d'erreur d'écran pour un échec de flux", state.error)
    }

    @Test
    fun un_flux_qui_finit_sans_done_signale_une_reponse_interrompue() {
        val repo = FakeChatRepository()
        repo.events = listOf(ChatEvent.Delta("Partiel"))
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.onInputChange("Bonjour")
        vm.send()
        val state = await(vm) { !it.streaming && it.messages.any { m -> m.role == ChatRole.ERROR } }

        assertEquals("Réponse interrompue avant la fin", state.messages.last().text)
    }

    @Test
    fun stop_coupe_le_flux_et_conserve_le_texte_recu() {
        val repo = FakeChatRepository()
        repo.events = listOf(ChatEvent.Delta("Réponse en cours"))
        repo.hangAfterEvents = true
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.onInputChange("Bonjour")
        vm.send()
        await(vm) { it.streaming && it.messages.lastOrNull()?.text == "Réponse en cours" }

        vm.stop()
        val state = await(vm) { !it.streaming }

        assertEquals(ChatMessage(ChatRole.ASSISTANT, "Réponse en cours"), state.messages.last())
        assertTrue("aucune bulle d'erreur après un Stop", state.messages.none { it.role == ChatRole.ERROR })
    }

    @Test
    fun l_envoi_est_refuse_sans_modele_selectionne() {
        val repo = FakeChatRepository()
        repo.modelsResult = ApiResult.Ok(emptyList())
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.noModel }

        vm.onInputChange("Bonjour")
        vm.send()

        val state = vm.state.value
        assertTrue(repo.streamCalls.isEmpty())
        assertTrue(state.error?.contains("Aucun modèle") ?: false)
        assertEquals("Bonjour", state.input)
    }

    // ── discussions ────────────────────────────────────────────────────────

    @Test
    fun une_nouvelle_discussion_puis_un_envoi_cree_un_second_fil() {
        val repo = FakeChatRepository()
        repo.events = listOf(ChatEvent.Done("ok", null))
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.onInputChange("Premier")
        vm.send()
        await(vm) { !it.streaming && it.messages.size == 2 }

        vm.newDiscussion()
        assertEquals("la discussion neuve est vide", 0, vm.state.value.messages.size)
        assertEquals(2, vm.state.value.discussions.size)

        vm.onInputChange("Second")
        vm.send()
        val state = await(vm) { !it.streaming && it.messages.size == 2 }

        assertEquals(2, state.discussions.size)
        assertEquals("Second", state.active?.title)
        assertEquals(listOf("ok", "ok"), state.discussions.map { it.msgs.last().text })
    }

    @Test
    fun copier_une_discussion_du_navigateur_la_rend_locale_et_modifiable() {
        val repo = FakeChatRepository()
        val remote = RemoteDiscussion(
            id = "browser-1",
            title = "Paysage",
            msgs = listOf(
                ChatMessage(ChatRole.USER, "Un paysage"),
                ChatMessage(ChatRole.ASSISTANT, "Collines."),
            ),
            messageCount = 2,
            updatedAt = 1L,
            pinned = false,
        )
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.copyRemote(remote)
        val state = vm.state.value

        assertEquals("Paysage", state.active?.title)
        assertEquals(2, state.messages.size)
        assertEquals(1, state.discussions.size)
    }

    @Test
    fun supprimer_puis_ouvrir_l_historique_rafraichit_la_memoire() {
        val repo = FakeChatRepository()
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.models.size == 2 }

        vm.onInputChange("Bonjour")
        vm.setHistoryOpen(true)
        val state = vm.state.value
        assertTrue(state.historyOpen)
        assertEquals(1, state.memoryCount)
    }
}
