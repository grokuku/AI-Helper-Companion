package com.aih.companion.data.chat

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.AppNet
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Endpoints du chat sur un MockWebServer (aucun serveur réel) : modèles,
 * historique du navigateur, mémoire, et streaming NDJSON.
 */
class ChatApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: ChatApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = ChatApi(AppNet.testClient("aih_test_key"), baseUrl())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private fun enqueueJson(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    private fun enqueueNdjson(body: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/x-ndjson; charset=utf-8")
                .setBody(body)
        )
    }

    private val conversation: List<ChatMessage> = CompanionPrompt.build(
        listOf(ChatMessage(ChatRole.USER, "Bonjour"))
    )

    // ── modèles ────────────────────────────────────────────────────────────

    @Test
    fun liste_les_modeles_et_porte_le_bearer() {
        enqueueJson(
            """
            [
              {"id": 3, "name": "Rapide", "model": "gpt-4o-mini", "provider_name": "openai",
               "supports_vision": false, "context_length": 128000},
              {"id": 5, "name": "Vision", "model": "llava", "provider_name": "local",
               "supports_vision": true, "context_length": null}
            ]
            """.trimIndent()
        )

        val result = api.models()
        assertTrue("la liste doit réussir", result.isOk)
        val models = result.valueOrNull()
        assertEquals(2, models?.size)
        assertEquals("3", models?.get(0)?.presetId)
        assertEquals("Rapide — gpt-4o-mini", models?.get(0)?.label)
        assertEquals("openai", models?.get(0)?.provider)
        assertEquals(128000, models?.get(0)?.contextLength)
        assertTrue(models?.get(1)?.supportsVision ?: false)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/llm-models", request.path)
        assertEquals("Bearer aih_test_key", request.getHeader("Authorization"))
    }

    @Test
    fun une_enveloppe_models_est_acceptee() {
        enqueueJson("""{"models": [{"id": 1, "name": "Seul", "model": "m"}]}""")
        val models = api.models().valueOrNull()
        assertEquals(1, models?.size)
        assertEquals("Seul — m", models?.get(0)?.label)
    }

    @Test
    fun cle_refusee_remonte_en_401() {
        enqueueJson("""{"error": "Non connecté"}""", code = 401)

        val result = api.models()
        assertTrue(result is ApiResult.HttpError)
        assertTrue(result.isUnauthorized)
    }

    // ── historique du navigateur (lecture seule) ───────────────────────────

    @Test
    fun l_historique_du_navigateur_est_lu_par_un_get_sans_ecriture() {
        enqueueJson(
            """
            {"blobbyData": {"discussions": {"items": [
              {"id": "d1", "title": "Paysage", "updatedAt": 1700000005000, "pinned": false,
               "messageCount": 2,
               "msgs": [{"role": "user", "text": "Un paysage"}, {"role": "blobby", "text": "Collines."}]}
            ]}}}
            """.trimIndent()
        )

        val discussions = api.browserDiscussions().valueOrNull()
        assertEquals(1, discussions?.size)
        assertEquals("Paysage", discussions?.get(0)?.title)
        assertEquals(2, discussions?.get(0)?.msgs?.size)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/settings", request.path)
        assertEquals("aucun POST vers /api/settings", 1, server.requestCount)
    }

    // ── mémoire ────────────────────────────────────────────────────────────

    @Test
    fun la_memoire_liste_recherche_et_ajoute() {
        enqueueJson(
            """{"memories": [{"id": 1, "type": "fact", "content": "aime le bleu", "importance": 4}], "count": 1}"""
        )
        enqueueJson(
            """{"results": [{"id": 2, "type": "episode", "content": "a dessiné hier", "importance": 3}], "mode": "semantic"}"""
        )
        enqueueJson("""{"id": 7, "ok": true}""", code = 201)

        val list = api.memories().valueOrNull()
        assertEquals(1, list?.size)
        assertEquals("fact", list?.get(0)?.type)
        assertEquals("fait", list?.get(0)?.typeLabel)

        val found = api.searchMemories("bleu", limit = 3, type = "fact").valueOrNull()
        assertEquals(1, found?.size)
        assertEquals("a dessiné hier", found?.get(0)?.content)

        val added = api.addMemory("nouveau souvenir", type = "episode", importance = 9).valueOrNull()
        assertEquals(7, added)

        assertEquals("/api/blobby/memory/list", server.takeRequest().path)

        val searchRequest = server.takeRequest()
        assertEquals("/api/blobby/memory/search", searchRequest.path?.substringBefore('?'))
        assertEquals("bleu", searchRequest.requestUrl?.queryParameter("q"))
        assertEquals("3", searchRequest.requestUrl?.queryParameter("limit"))
        assertEquals("fact", searchRequest.requestUrl?.queryParameter("type"))

        val addRequest = server.takeRequest()
        assertEquals("POST", addRequest.method)
        assertEquals("/api/blobby/memory", addRequest.path)
        val body = JSONObject(addRequest.body.readUtf8())
        assertEquals("nouveau souvenir", body.getString("content"))
        assertEquals("episode", body.getString("type"))
        assertEquals("l'importance est bornée à 5", 5, body.getInt("importance"))
    }

    // ── streaming ──────────────────────────────────────────────────────────

    @Test
    fun le_stream_envoie_le_preset_la_consigne_compagnon_et_l_historique() {
        enqueueNdjson(
            """
            {"status":"start","idle_timeout":90}
            {"status":"delta","text":"Bon"}
            {"status":"keepalive"}
            {"status":"delta","text":"jour"}
            {"status":"done","output":"Bonjour","usage":{"prompt_tokens":9,"completion_tokens":2,"total_tokens":11},"max_context":8192,"context_source":"model"}
            """.trimIndent() + "\n"
        )

        val events = runBlocking { api.stream("3", conversation).toList() }

        assertEquals(5, events.size)
        assertEquals(ChatEvent.Start(90), events[0])
        assertEquals(ChatEvent.Delta("Bon"), events[1])
        assertEquals(ChatEvent.KeepAlive, events[2])
        assertEquals(ChatEvent.Delta("jour"), events[3])
        val done = events[4] as ChatEvent.Done
        assertEquals("Bonjour", done.output)
        assertEquals(11, done.usage?.totalTokens)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/keywords/llm-process/stream", request.path)
        assertEquals("Bearer aih_test_key", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
        assertEquals("application/x-ndjson", request.getHeader("Accept"))

        val body = JSONObject(request.body.readUtf8())
        assertEquals("preset_id entier", 3, body.getInt("preset_id"))
        val messages = body.getJSONArray("messages")
        assertEquals(2, messages.length())
        val system = messages.getJSONObject(0)
        assertEquals("messages[0] est la consigne du compagnon", "system", system.getString("role"))
        assertEquals(CompanionPrompt.SYSTEM, system.getString("content"))
        val user = messages.getJSONObject(1)
        assertEquals("user", user.getString("role"))
        assertEquals("Bonjour", user.getString("content"))
    }

    @Test
    fun un_preset_textuel_reste_envoye_comme_chaine() {
        enqueueNdjson("""{"status":"done","output":"ok"}""" + "\n")

        runBlocking { api.stream("legacy_42", conversation).toList() }

        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("legacy_42", body.getString("preset_id"))
    }

    @Test
    fun les_bulles_d_erreur_locales_ne_partent_pas_au_modele() {
        enqueueNdjson("""{"status":"done","output":"ok"}""" + "\n")

        val withError = CompanionPrompt.build(
            listOf(
                ChatMessage(ChatRole.USER, "Bonjour"),
                ChatMessage(ChatRole.ERROR, "Rate limite atteint."),
                ChatMessage(ChatRole.ASSISTANT, "Salut !"),
            )
        )
        runBlocking { api.stream("1", withError).toList() }

        val messages = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertEquals(3, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("assistant", messages.getJSONObject(2).getString("role"))
    }

    @Test
    fun un_stream_401_emet_une_erreur_http() {
        enqueueJson("""{"error": "Non connecté"}""", code = 401)

        val events = runBlocking { api.stream("1", conversation).toList() }

        assertEquals(1, events.size)
        val error = events.single() as ChatEvent.Error
        assertEquals("Non connecté", error.message)
        assertEquals("http_401", error.code)
    }

    @Test
    fun un_status_error_du_flux_est_relaye_avec_son_code() {
        enqueueNdjson(
            """
            {"status":"start","idle_timeout":45}
            {"status":"error","error":"Le modèle ne renvoie plus rien depuis 45 s","code":"llm_idle_timeout"}
            """.trimIndent() + "\n"
        )

        val events = runBlocking { api.stream("1", conversation).toList() }

        assertEquals(2, events.size)
        val error = events[1] as ChatEvent.Error
        assertEquals("llm_idle_timeout", error.code)
        assertEquals("Le modèle ne renvoie plus rien depuis 45 s", error.message)
    }

    @Test
    fun une_url_de_base_vide_emet_une_erreur_de_configuration() {
        val broken = ChatApi(AppNet.testClient("k"), "")

        val events = runBlocking { broken.stream("1", conversation).toList() }

        assertEquals(1, events.size)
        val error = events.single() as ChatEvent.Error
        assertEquals("config", error.code)
        assertTrue(error.message.isNotEmpty())
    }

    @Test
    fun un_appel_annule_par_stop_n_emet_aucune_erreur() {
        enqueueNdjson("""{"status":"done","output":"trop tard"}""" + "\n")

        val events = runBlocking {
            api.stream("1", conversation) { call -> call.cancel() }.toList()
        }

        assertTrue("un Stop n'est pas une erreur", events.isEmpty())
    }

    @Test
    fun le_dernier_evenement_est_lu_meme_sans_newline_final() {
        enqueueNdjson("""{"status":"delta","text":"a"}""" + "\n" + """{"status":"done","output":"a"}""")

        val events = runBlocking { api.stream("1", conversation).toList() }

        assertEquals(2, events.size)
        assertNotNull(events[1] as? ChatEvent.Done)
    }
}
