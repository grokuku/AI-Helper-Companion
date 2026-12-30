package com.aih.companion.core.net

import com.aih.companion.data.chat.ChatEvent
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lecteur NDJSON sur les fixtures réelles du flux
 * `/api/keywords/llm-process/stream` (start / delta / keepalive / done / error).
 */
class NdjsonTest {

    private val lines = listOf(
        """{"status":"start","idle_timeout":90}""",
        """{"status":"delta","text":"Bonjour"}""",
        """{"status":"keepalive"}""",
        """{"status":"delta","text":" le monde"}""",
        """{"status":"done","output":"Bonjour le monde","usage":{"prompt_tokens":12,"completion_tokens":5,"total_tokens":17},"max_context":8192,"context_source":"model"}""",
    )

    private val fixture: String = lines.joinToString("\n") + "\n"

    /** Source okio qui ne livre que [chunkSize] octets par lecture (chunks coupés). */
    private fun chunkedSource(text: String, chunkSize: Int): BufferedSource {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val source = object : Source {
            private var pos = 0
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (pos >= bytes.size) return -1L
                val count = minOf(chunkSize, bytes.size - pos)
                sink.write(bytes, pos, count)
                pos += count
                return count.toLong()
            }

            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }
        return source.buffer()
    }

    private fun eventsOf(text: String, chunkSize: Int = 4096): List<ChatEvent> = runBlocking {
        val out = ArrayList<ChatEvent>()
        Ndjson.read(chunkedSource(text, chunkSize)) { obj ->
            ChatEvent.parse(obj)?.let { out.add(it) }
        }
        out
    }

    // ── découpage en lignes ────────────────────────────────────────────────

    @Test
    fun le_splitter_decoupe_un_flux_complet() {
        val splitter = NdjsonLineSplitter()
        val out = splitter.feed(fixture.toByteArray(Charsets.UTF_8))
        assertEquals(lines, out)
        assertNull("plus rien en attente", splitter.flush())
    }

    @Test
    fun un_chunk_coupe_au_milieu_d_une_ligne_est_recolle() {
        val splitter = NdjsonLineSplitter()
        val bytes = fixture.toByteArray(Charsets.UTF_8)
        val out = ArrayList<String>()
        // Chunks de 7 octets : chaque ligne est coupée plusieurs fois.
        var index = 0
        while (index < bytes.size) {
            val end = minOf(index + 7, bytes.size)
            out.addAll(splitter.feed(bytes.copyOfRange(index, end)))
            index = end
        }
        assertNull(splitter.flush())
        assertEquals(lines, out)
    }

    @Test
    fun un_chunk_coupe_au_milieu_d_un_caractere_utf8_est_decode_correctement() {
        val splitter = NdjsonLineSplitter()
        val text = """{"status":"delta","text":"éàü"}""" + "\n"
        val bytes = text.toByteArray(Charsets.UTF_8)
        val out = ArrayList<String>()
        // 1 octet à la fois : les séquences UTF-8 multi-octets sont coupées.
        bytes.forEach { out.addAll(splitter.feed(byteArrayOf(it))) }
        assertEquals(1, out.size)
        assertEquals(text.trim(), out[0])
    }

    @Test
    fun la_derniere_ligne_sans_newline_est_rendue_par_flush() {
        val splitter = NdjsonLineSplitter()
        assertTrue(splitter.feed("""{"status":"delta","text":"a"}""".toByteArray()).isEmpty())
        assertEquals("""{"status":"delta","text":"a"}""", splitter.flush())
        assertNull(splitter.flush())
    }

    // ── parsing des lignes ────────────────────────────────────────────────

    @Test
    fun les_lignes_vides_et_illisibles_sont_ignorees() {
        assertNull(Ndjson.parseLine(""))
        assertNull(Ndjson.parseLine("   \r"))
        assertNull(Ndjson.parseLine("pas du json"))
        assertNull(Ndjson.parseLine("""{"status":"delta""""))
        assertNotNull(Ndjson.parseLine(lines[1]))
    }

    @Test
    fun les_lignes_vides_et_un_status_inconnu_ne_cassent_pas_le_flux() {
        val text = "\n" + lines[0] + "\n\n" +
            """{"status":"mystere","x":1}""" + "\n" +
            "pas du json\n" +
            lines[1] + "\n\n"

        val events = eventsOf(text)

        assertEquals(2, events.size)
        assertEquals(ChatEvent.Start(90), events[0])
        assertEquals(ChatEvent.Delta("Bonjour"), events[1])
        assertNull("status inconnu ⇒ aucun évènement", ChatEvent.parse(okjson("""{"status":"mystere"}""")))
    }

    @Test
    fun les_evenements_start_keepalive_done_sont_reconnus() {
        val events = eventsOf(fixture)

        assertEquals(5, events.size)
        assertEquals(ChatEvent.Start(90), events[0])
        assertEquals(ChatEvent.Delta("Bonjour"), events[1])
        assertEquals(ChatEvent.KeepAlive, events[2])
        assertEquals(ChatEvent.Delta(" le monde"), events[3])
        val done = events[4] as ChatEvent.Done
        assertEquals("Bonjour le monde", done.output)
        assertEquals(17, done.usage?.totalTokens)
        assertEquals(12, done.usage?.promptTokens)
        assertEquals(5, done.usage?.completionTokens)
        assertEquals(8192, done.maxContext)
        assertEquals("model", done.contextSource)
    }

    @Test
    fun plusieurs_deltas_sont_accumules_en_texte_complet() {
        val events = eventsOf(fixture, chunkSize = 3) // chunks de 3 octets
        val builder = StringBuilder()
        events.filterIsInstance<ChatEvent.Delta>().forEach { builder.append(it.text) }
        assertEquals("Bonjour le monde", builder.toString())
        // Le `output` de `done` fait autorité, il est identique à l'accumulé.
        assertEquals(builder.toString(), events.filterIsInstance<ChatEvent.Done>().first().output)
    }

    @Test
    fun un_evenement_error_est_reconnu_avec_son_code() {
        val text = lines[0] + "\n" +
            """{"status":"error","error":"Rate limite atteint sur le serveur LLM.","code":"rate_limited"}""" + "\n"

        val events = eventsOf(text)

        assertEquals(2, events.size)
        val error = events[1] as ChatEvent.Error
        assertEquals("Rate limite atteint sur le serveur LLM.", error.message)
        assertEquals("rate_limited", error.code)
    }

    @Test
    fun un_error_sans_message_prend_un_libelle_par_defaut() {
        val event = ChatEvent.parse(okjson("""{"status":"error","code":"llm_idle_timeout"}"""))
        assertEquals(ChatEvent.Error(ChatEvent.DEFAULT_ERROR, "llm_idle_timeout"), event)
    }

    @Test
    fun un_flux_sans_newline_final_est_lu_quand_meme() {
        val text = """{"status":"delta","text":"seul"}"""
        val events = eventsOf(text, chunkSize = 5)
        assertEquals(listOf<ChatEvent>(ChatEvent.Delta("seul")), events)
    }

    private fun okjson(raw: String) = org.json.JSONObject(raw)
}
