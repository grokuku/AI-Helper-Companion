package com.aih.companion.data.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsing des réponses `/api/comfy/monitor` (fixtures figées, aucun réseau). */
class MonitorParsingTest {

    @Test
    fun instantane_complet_est_parse() {
        val snap = MonitorSnapshot.parse(Fixtures.COMPLETE)

        // file
        assertEquals(1, snap.queue.runningCount)
        assertEquals(2, snap.queue.pendingCount)
        assertTrue(snap.queue.busy)
        assertEquals(1, snap.queue.running.size)
        assertEquals(12, snap.queue.running[0].number)
        assertEquals("abc123def456", snap.queue.running[0].promptId)
        assertEquals(listOf("bbb", "ccc"), snap.queue.pending.map { it.promptId })
        assertEquals(13, snap.queue.pending[0].number)

        // système (octets)
        assertEquals(12_884_901_888L, snap.system.vramTotal)
        assertEquals(6_442_450_944L, snap.system.vramFree)
        assertEquals(68_719_476_736L, snap.system.ramTotal)
        assertEquals(34_359_738_368L, snap.system.ramFree)
        assertEquals(37.5, snap.system.cpuPercent!!, 0.0001)
        assertEquals(50.25, snap.system.memoryPercent!!, 0.0001)

        // sonde GPU
        val gpu = snap.gpu
        assertNotNull(gpu)
        assertEquals(62, gpu!!.utilPercent)
        assertEquals(6_442_450_944L, gpu.vramUsed)
        assertFalse(gpu.empty)

        // aperçu
        val preview = snap.preview
        assertNotNull(preview)
        assertEquals(1_735_560_000.25, preview!!.ts, 0.0001)
        assertEquals("9", preview.nodeId)
        assertEquals("image/jpeg", preview.mime)
        assertFalse(preview.stale)
        assertEquals("${preview.ts}|9", preview.key)

        // derniers rendus
        assertEquals(2, snap.lastRuns.size)
        val first = snap.lastRuns[0]
        assertEquals("ffff11112222", first.promptId)
        assertEquals("success", first.status)
        assertTrue(first.completed)
        assertEquals(1, first.images.size)
        assertEquals("ComfyUI_00001_.png", first.images[0].filename)
        assertEquals("", first.images[0].subfolder)
        assertEquals("output", first.images[0].type)
        assertEquals("9", first.images[0].nodeId)
        assertEquals("ComfyUI_00001_.png", first.images[0].label)

        val second = snap.lastRuns[1]
        assertEquals("error", second.status)
        assertFalse(second.completed)
        assertTrue(second.images.isEmpty())
    }

    @Test
    fun champs_nullables_et_gpu_absent_donnent_des_valeurs_neutres() {
        val snap = MonitorSnapshot.parse(Fixtures.ALL_NULL)

        assertEquals(0, snap.queue.runningCount)
        assertEquals(0, snap.queue.pendingCount)
        assertFalse(snap.queue.busy)
        assertTrue(snap.queue.running.isEmpty())

        assertNull(snap.system.vramTotal)
        assertNull(snap.system.vramFree)
        assertNull(snap.system.ramTotal)
        assertNull(snap.system.ramFree)
        assertNull(snap.system.cpuPercent)
        assertNull(snap.system.memoryPercent)

        assertNull("gpu null quand nvidia est absent", snap.gpu)
        assertNull("preview null quand aucun rendu n'est en cours", snap.preview)
        assertTrue(snap.lastRuns.isEmpty())
    }

    @Test
    fun gpu_present_mais_vide_reste_nullable() {
        val snap = MonitorSnapshot.parse(
            """{"queue": {}, "system": {}, "gpu": {"util_percent": null, "vram_used": null}}"""
        )
        val gpu = snap.gpu
        assertNotNull("l'objet gpu existe", gpu)
        assertNull(gpu!!.utilPercent)
        assertNull(gpu.vramUsed)
        assertTrue("sonde muette", gpu.empty)
    }

    @Test
    fun champs_absents_ne_levent_jamais() {
        val snap = MonitorSnapshot.parse("{}")

        assertFalse(snap.queue.busy)
        assertNull(snap.gpu)
        assertNull(snap.preview)
        assertTrue(snap.lastRuns.isEmpty())
        assertNull(snap.system.vramTotal)
    }

    @Test
    fun preview_stale_et_node_id_absent() {
        val snap = MonitorSnapshot.parse(
            """{"preview": {"ts": 100.5, "mime": "image/webp", "stale": true}}"""
        )
        val preview = snap.preview!!
        assertTrue(preview.stale)
        assertEquals("image/webp", preview.mime)
        assertNull("node_id absent ⇒ null", preview.nodeId)
        assertEquals("100.5|", preview.key)
    }

    @Test
    fun compteurs_de_file_deduits_des_listes_si_absents() {
        val snap = MonitorSnapshot.parse(
            """
            {"queue": {"running": [{"prompt_id": "a"}], "pending": [{"prompt_id": "b"}, {"prompt_id": "c"}]}}
            """.trimIndent()
        )
        assertEquals(1, snap.queue.runningCount)
        assertEquals(2, snap.queue.pendingCount)
        assertNull("number absent ⇒ null", snap.queue.running[0].number)
    }

    @Test
    fun rendu_avec_image_en_sous_dossier_et_champs_nulls() {
        val snap = MonitorSnapshot.parse(
            """
            {"last_runs": [
              {"prompt_id": "1234567890", "status": "", "completed": false,
               "images": [{"filename": "img.png", "subfolder": "2026-12", "node_id": null},
                          "pas-un-objet"]},
              {"prompt_id": "42"}
            ]}
            """.trimIndent()
        )
        val run = snap.lastRuns[0]
        assertEquals("1234567890", run.promptId)
        assertEquals("12345678", run.shortId)
        assertEquals("unknown", run.status)
        assertFalse(run.completed)
        assertEquals("une seule image valide (l'élément texte est ignoré)", 1, run.images.size)
        assertEquals("2026-12/img.png", run.images[0].label)
        assertEquals("output", run.images[0].type)
        assertNull(run.images[0].nodeId)

        val minimal = snap.lastRuns[1]
        assertEquals("42", minimal.promptId)
        assertEquals("unknown", minimal.status)
        assertTrue(minimal.images.isEmpty())
    }

    @Test
    fun json_malforme_leve_une_exception_attrapee_par_l_api_runner() {
        val thrown = try {
            MonitorSnapshot.parse("pas du json")
            false
        } catch (_: Exception) {
            true
        }
        assertTrue("le parsing brut peut lever (ApiRunner le convertit en Failure)", thrown)
    }
}

/** Réponses figées du serveur (`docs` du pack : `GET /aih/monitor`). */
internal object Fixtures {

    val COMPLETE = """
        {
          "queue": {
            "running_count": 1,
            "pending_count": 2,
            "running": [{"number": 12, "prompt_id": "abc123def456"}],
            "pending": [{"number": 13, "prompt_id": "bbb"}, {"number": 14, "prompt_id": "ccc"}]
          },
          "system": {
            "vram_total": 12884901888,
            "vram_free": 6442450944,
            "ram_total": 68719476736,
            "ram_free": 34359738368,
            "cpu_percent": 37.5,
            "memory_percent": 50.25
          },
          "gpu": {"util_percent": 62, "vram_used": 6442450944},
          "preview": {"ts": 1735560000.25, "node_id": "9", "mime": "image/jpeg", "stale": false},
          "last_runs": [
            {
              "prompt_id": "ffff11112222",
              "status": "success",
              "completed": true,
              "images": [
                {"filename": "ComfyUI_00001_.png", "subfolder": "", "type": "output", "node_id": "9"}
              ]
            },
            {"prompt_id": "eeee3333", "status": "error", "completed": false, "images": []}
          ]
        }
    """.trimIndent()

    val ALL_NULL = """
        {
          "queue": {"running_count": 0, "pending_count": 0, "running": [], "pending": []},
          "system": {
            "vram_total": null, "vram_free": null, "ram_total": null, "ram_free": null,
            "cpu_percent": null, "memory_percent": null
          },
          "gpu": null,
          "preview": null,
          "last_runs": []
        }
    """.trimIndent()
}
