package com.aih.companion.data.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lecture de l'historique du navigateur Blobby depuis `GET /api/settings`
 * (`settings.blobbyData.discussions.items[]`).
 */
class BlobbyHistoryMapperTest {

    private val settings = """
        {
          "theme": "solarized",
          "blobbyData": {
            "discussions": {
              "activeId": "d2",
              "items": [
                {
                  "id": "d1",
                  "title": "Prompt de paysage",
                  "createdAt": 1700000000000,
                  "updatedAt": 1700000005000,
                  "pinned": false,
                  "messageCount": 2,
                  "msgs": [
                    {"role": "user", "text": "Écris un prompt de paysage"},
                    {"role": "blobby", "text": "Collines brumeuses au lever du soleil."}
                  ]
                },
                {
                  "id": "d2",
                  "title": "Épinglée",
                  "createdAt": 1700000010000,
                  "updatedAt": 1700000001000,
                  "pinned": true,
                  "messageCount": 1,
                  "msgs": [{"role": "user", "text": "Salut"}]
                }
              ]
            }
          }
        }
    """.trimIndent()

    @Test
    fun extrait_les_discussions_et_leurs_messages() {
        val discussions = BlobbyHistoryMapper.parseSettings(settings)

        assertEquals(2, discussions.size)
        val landscape = discussions.first { it.id == "d1" }
        assertEquals("Prompt de paysage", landscape.title)
        assertEquals(2, landscape.messageCount)
        assertEquals(1700000005000L, landscape.updatedAt)
        assertFalse(landscape.pinned)
        assertTrue(landscape.hasMessages)
        assertEquals(
            listOf(
                ChatMessage(ChatRole.USER, "Écris un prompt de paysage"),
                ChatMessage(ChatRole.ASSISTANT, "Collines brumeuses au lever du soleil."),
            ),
            landscape.msgs,
        )
    }

    @Test
    fun les_epinglees_passent_en_premier_puis_les_plus_recentes() {
        val ids = BlobbyHistoryMapper.parseSettings(settings).map { it.id }
        assertEquals(listOf("d2", "d1"), ids)
    }

    @Test
    fun le_role_blobby_du_navigateur_devient_assistant() {
        assertEquals(ChatRole.ASSISTANT, ChatRole.fromWire("blobby"))
        assertEquals(ChatRole.ASSISTANT, ChatRole.fromWire("assistant"))
        assertEquals(ChatRole.USER, ChatRole.fromWire("user"))
        assertEquals(ChatRole.OTHER, ChatRole.fromWire("action"))
        assertEquals(ChatRole.OTHER, ChatRole.fromWire(null))
    }

    @Test
    fun le_html_du_navigateur_est_nettoye_mais_pas_les_chevrons_d_un_prompt() {
        val html = "<b>Gras</b><br>ligne 2 &amp; fin"
        assertEquals("Gras\nligne 2 & fin", BlobbyHistoryMapper.plainText(html))

        // Les chevrons d'une syntaxe ComfyUI ne sont PAS des balises HTML.
        val prompt = "utilise <lora:mon_lora:1> dans le prompt"
        assertEquals(prompt, BlobbyHistoryMapper.plainText(prompt))
    }

    @Test
    fun les_messages_vides_sont_ignores() {
        val raw = """
            {"blobbyData": {"discussions": {"items": [
              {"id": "d1", "title": "t", "updatedAt": 2, "msgs": [
                {"role": "user", "text": "Bonjour"},
                {"role": "blobby", "text": "   "},
                {"role": "user", "text": ""}
              ]}
            ]}}}
        """.trimIndent()

        val discussion = BlobbyHistoryMapper.parseSettings(raw).single()
        assertEquals(1, discussion.msgs.size)
        assertEquals("Bonjour", discussion.msgs.single().text)
    }

    @Test
    fun un_id_numerique_et_un_titre_absent_restent_exploitables() {
        val raw = """
            {"blobbyData": {"discussions": {"items": [
              {"id": 12, "msgs": [{"role": "user", "text": "Salut"}]}
            ]}}}
        """.trimIndent()

        val discussion = BlobbyHistoryMapper.parseSettings(raw).single()
        assertEquals("12", discussion.id)
        assertEquals("Discussion du navigateur (1)", discussion.displayTitle)
        assertEquals(1, discussion.messageCount)
    }

    @Test
    fun deux_discussions_sans_id_recoivent_des_ids_distincts() {
        val raw = """
            {"blobbyData": {"discussions": {"items": [
              {"msgs": [{"role": "user", "text": "un"}]},
              {"msgs": [{"role": "user", "text": "deux"}]}
            ]}}}
        """.trimIndent()

        val ids = BlobbyHistoryMapper.parseSettings(raw).map { it.id }
        assertEquals(2, ids.size)
        assertEquals(2, ids.toSet().size)
    }

    @Test
    fun un_settings_sans_blobby_donne_une_liste_vide() {
        assertTrue(BlobbyHistoryMapper.parseSettings("{}").isEmpty())
        assertTrue(BlobbyHistoryMapper.parseSettings("""{"theme":"dark"}""").isEmpty())
        assertTrue(BlobbyHistoryMapper.parseSettings("""{"blobbyData":{}}""").isEmpty())
    }

    @Test
    fun un_json_illisible_donne_une_liste_vide_sans_crash() {
        assertTrue(BlobbyHistoryMapper.parseSettings("pas du json").isEmpty())
        assertTrue(BlobbyHistoryMapper.parseSettings("").isEmpty())
    }

    @Test
    fun sans_discussions_le_miroir_chat_history_sert_de_repli() {
        val raw = """
            {"blobbyData": {"chatHistory": [
              {"role": "user", "text": "Ancien message"},
              {"role": "blobby", "text": "Ancienne réponse"}
            ]}}
        """.trimIndent()

        val discussion = BlobbyHistoryMapper.parseSettings(raw).single()
        assertEquals(BlobbyHistoryMapper.LEGACY_ID, discussion.id)
        assertEquals(2, discussion.msgs.size)
        assertEquals(ChatRole.ASSISTANT, discussion.msgs[1].role)
        assertEquals("Historique du navigateur", discussion.displayTitle)
    }
}
