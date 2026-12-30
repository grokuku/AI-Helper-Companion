package com.aih.companion.feature.monitor

import com.aih.companion.data.monitor.GpuStats
import com.aih.companion.data.monitor.LastRun
import com.aih.companion.data.monitor.MonitorSnapshot
import com.aih.companion.data.monitor.QueueStats
import com.aih.companion.data.monitor.SystemStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Réduction pure de l'onglet Monitoring + cadence de sondage + jauges. */
class MonitorStateTest {

    private val full = MonitorSnapshot(
        queue = QueueStats(runningCount = 1, pendingCount = 2),
        system = SystemStats(
            vramTotal = 10_000L,
            vramFree = 4_000L,
            ramTotal = 20_000L,
            ramFree = 5_000L,
            cpuPercent = 42.6,
            memoryPercent = 75.4,
        ),
        gpu = GpuStats(utilPercent = 63, vramUsed = 6_000L),
        preview = null,
        lastRuns = emptyList(),
    )

    private val bare = MonitorSnapshot()

    // ── cadence de sondage ─────────────────────────────────────────────────

    @Test
    fun cadence_de_sondage_selon_onglet_et_cycle_de_vie() {
        assertEquals(MonitorPollMode.VISIBLE, monitorPollMode(tabVisible = true, appForeground = true))
        assertEquals(MonitorPollMode.BACKGROUND_TAB, monitorPollMode(tabVisible = false, appForeground = true))
        assertEquals(MonitorPollMode.STOPPED, monitorPollMode(tabVisible = true, appForeground = false))
        assertEquals(MonitorPollMode.STOPPED, monitorPollMode(tabVisible = false, appForeground = false))

        assertEquals(2_000L, MonitorPollMode.VISIBLE.intervalMs)
        assertEquals(10_000L, MonitorPollMode.BACKGROUND_TAB.intervalMs)
        assertEquals(0L, MonitorPollMode.STOPPED.intervalMs)
    }

    // ── réduction ──────────────────────────────────────────────────────────

    @Test
    fun etat_initial_puis_premier_chargement() {
        val initial = MonitorUiState()
        assertNull(initial.snapshot)
        assertFalse(initial.firstLoad)
        assertTrue("rien reçu, rien en cours ⇒ état vide", initial.empty)

        val loading = reduceMonitor(initial, MonitorAction.PollStarted(manual = false))
        assertTrue(loading.firstLoad)
        assertTrue(loading.loading)
        assertFalse(loading.refreshing)
        assertFalse(loading.empty)
    }

    @Test
    fun pull_to_refresh_active_l_indicateur() {
        val started = reduceMonitor(MonitorUiState(snapshot = full), MonitorAction.PollStarted(manual = true))
        assertTrue(started.refreshing)
        assertFalse("les données restent affichées", started.firstLoad)

        val done = reduceMonitor(started, MonitorAction.Loaded(bare, at = 5_000L))
        assertFalse(done.refreshing)
        assertFalse(done.loading)
        assertEquals(5_000L, done.lastSuccessAt)
    }

    @Test
    fun succes_efface_les_erreurs_et_horodate() {
        var state = reduceMonitor(MonitorUiState(), MonitorAction.Failed("boom", 502))
        assertEquals(1, state.consecutiveFailures)
        assertFalse(state.notConfigured)

        state = reduceMonitor(state, MonitorAction.Loaded(full, at = 1_700_000_000_000L))

        assertEquals(full, state.snapshot)
        assertNull(state.error)
        assertFalse(state.notConfigured)
        assertFalse(state.unauthorized)
        assertEquals(1_700_000_000_000L, state.lastSuccessAt)
        assertEquals(0, state.consecutiveFailures)
        assertTrue(state.busy)
        assertFalse("file occupée ⇒ pas d'état vide", state.idle)
    }

    @Test
    fun erreur_transitoire_conserve_les_dernieres_donnees() {
        var state = reduceMonitor(MonitorUiState(), MonitorAction.Loaded(full, at = 1_000L))
        state = reduceMonitor(state, MonitorAction.Failed("Connexion impossible", null))

        assertEquals("l'instantané n'est pas effacé", full, state.snapshot)
        assertEquals("Connexion impossible", state.error)
        assertTrue(state.hasData)
        assertFalse("ce n'est pas une erreur plein écran", state.errorOnly)
        assertEquals(1_000L, state.lastSuccessAt)

        state = reduceMonitor(state, MonitorAction.Failed("Connexion impossible", null))
        assertEquals(2, state.consecutiveFailures)
        assertEquals("dernier succès inchangé", 1_000L, state.lastSuccessAt)
    }

    @Test
    fun erreur_sans_donnees_donne_l_ecran_d_erreur() {
        val state = reduceMonitor(
            reduceMonitor(MonitorUiState(), MonitorAction.PollStarted(manual = false)),
            MonitorAction.Failed("Le serveur ComfyUI est injoignable.", 502),
        )
        assertTrue(state.errorOnly)
        assertFalse(state.firstLoad)
        assertFalse(state.notConfigured)
    }

    @Test
    fun le_503_est_un_etat_pas_configure() {
        val state = reduceMonitor(
            MonitorUiState(snapshot = full),
            MonitorAction.Failed(MONITOR_NOT_CONFIGURED, 503),
        )
        assertTrue(state.notConfigured)
        assertTrue(state.error!!.contains("Relais monitoring non configuré"))
        assertFalse(state.errorOnly)
    }

    @Test
    fun le_401_est_signale_comme_cle_refusee() {
        val state = reduceMonitor(
            MonitorUiState(),
            MonitorAction.Failed("Clé API refusée (401)", 401),
        )
        assertTrue(state.unauthorized)
        assertFalse(state.notConfigured)
    }

    @Test
    fun arret_du_sondage_eteint_les_indicateurs() {
        val refreshing = reduceMonitor(
            reduceMonitor(MonitorUiState(snapshot = full), MonitorAction.PollStarted(manual = true)),
            MonitorAction.PollingChanged(true),
        )
        assertTrue(refreshing.polling)
        assertTrue(refreshing.refreshing)

        val stopped = reduceMonitor(refreshing, MonitorAction.PollingChanged(false))
        assertFalse(stopped.polling)
        assertFalse(stopped.loading)
        assertFalse("l'indicateur de rafraîchissement s'éteint", stopped.refreshing)
        assertEquals("les données restent", full, stopped.snapshot)
    }

    @Test
    fun dismiss_efface_le_bandeau_d_erreur() {
        val failed = reduceMonitor(MonitorUiState(snapshot = full), MonitorAction.Failed("boom", null))
        val dismissed = reduceMonitor(failed, MonitorAction.ErrorDismissed)
        assertNull(dismissed.error)
        assertEquals(full, dismissed.snapshot)
    }

    @Test
    fun etat_vide_quand_file_preview_et_rendus_sont_vides() {
        val state = reduceMonitor(
            MonitorUiState(),
            MonitorAction.Loaded(MonitorSnapshot(queue = QueueStats(), gpu = null), at = 1L),
        )
        assertTrue("file vide, pas d'aperçu, aucun rendu ⇒ état vide", state.idle)
        assertFalse(state.busy)
        assertFalse(state.empty)
    }

    // ── jauges ─────────────────────────────────────────────────────────────

    @Test
    fun jauges_depuis_les_octets() {
        assertEquals(60, MonitorMetrics.percent(6_000L, 10_000L))
        assertEquals(0, MonitorMetrics.percent(0L, 10_000L))
        assertEquals(100, MonitorMetrics.percent(10_000L, 10_000L))
        assertEquals(1f, MonitorMetrics.fraction(10_000L, 10_000L)!!, 0.0001f)
        assertEquals(0.5f, MonitorMetrics.fraction(5L, 10L)!!, 0.0001f)
    }

    @Test
    fun jauges_bornees_et_division_par_zero_geree() {
        assertEquals("dépassement borné à 100", 100, MonitorMetrics.percent(15_000L, 10_000L))
        assertNull("total nul ⇒ pas de pourcentage", MonitorMetrics.percent(1_000L, 0L))
        assertNull("total négatif ⇒ pas de pourcentage", MonitorMetrics.percent(1_000L, -5L))
        assertNull("utilisé inconnu ⇒ pas de pourcentage", MonitorMetrics.percent(null, 10_000L))
        assertNull("total inconnu ⇒ pas de pourcentage", MonitorMetrics.percent(1_000L, null))
        assertNull(MonitorMetrics.fraction(1_000L, 0L))
        assertEquals(0f, MonitorMetrics.fraction(-10L, 10L)!!, 0.0001f)
        assertEquals(100, MonitorMetrics.percentOf(180.0))
        assertEquals(0, MonitorMetrics.percentOf(-3.4))
        assertNull(MonitorMetrics.percentOf(null as Double?))
        assertEquals(100, MonitorMetrics.percentOf(250))
        assertEquals(0, MonitorMetrics.percentOf(-1))
        assertNull(MonitorMetrics.percentOf(null as Int?))
    }

    @Test
    fun vram_utilisee_prefere_la_sonde_gpu() {
        assertEquals("le total vient de l'instantané système", 10_000L, MonitorMetrics.vramTotal(full))
        assertEquals("gpu.vram_used prioritaire", 6_000L, MonitorMetrics.vramUsed(full))
        assertEquals(60, MonitorMetrics.vramPercent(full))

        val withoutGpu = full.copy(gpu = null)
        assertEquals("repli sur total - free", 6_000L, MonitorMetrics.vramUsed(withoutGpu))
        assertEquals(60, MonitorMetrics.vramPercent(withoutGpu))
    }

    @Test
    fun vram_et_ram_sans_mesure_donnent_null() {
        assertNull(MonitorMetrics.vramTotal(bare))
        assertNull(MonitorMetrics.vramUsed(bare))
        assertNull(MonitorMetrics.vramPercent(bare))
        assertNull(MonitorMetrics.ramUsed(bare))
        assertNull(MonitorMetrics.ramPercent(bare))
        assertNull(MonitorMetrics.percentOf(bare.system.cpuPercent))
    }

    @Test
    fun ram_utilisee_et_pourcentage() {
        assertEquals(15_000L, MonitorMetrics.ramUsed(full))
        assertEquals("memory_percent du serveur prioritaire", 75, MonitorMetrics.ramPercent(full))

        val noPercent = full.copy(system = full.system.copy(memoryPercent = null))
        assertEquals("repli calculé", 75, MonitorMetrics.ramPercent(noPercent))
    }

    @Test
    fun ram_free_superieur_au_total_ne_donne_pas_de_valeur_negative() {
        val odd = MonitorSnapshot(
            system = SystemStats(ramTotal = 100L, ramFree = 400L, vramTotal = 50L, vramFree = 80L)
        )
        assertEquals(0L, MonitorMetrics.ramUsed(odd))
        assertEquals(0L, MonitorMetrics.vramUsed(odd))
        assertEquals(0, MonitorMetrics.ramPercent(odd))
    }

    @Test
    fun tailles_lisibles_et_valeurs_absentes() {
        assertEquals("n/d", MonitorMetrics.bytesText(null))
        assertEquals("n/d", MonitorMetrics.bytesText(-1L))
        assertEquals("0 o", MonitorMetrics.bytesText(0L))
        assertEquals("512 o", MonitorMetrics.bytesText(512L))
        assertEquals("1,0 Ko", MonitorMetrics.bytesText(1024L))
        assertEquals("6,0 Go", MonitorMetrics.bytesText(6L * 1024 * 1024 * 1024))
        assertEquals("12,0 Go", MonitorMetrics.bytesText(12_884_901_888L))
        assertEquals("6,2 Go", MonitorMetrics.bytesText(6_700_000_000L))
        assertEquals("1,0 To", MonitorMetrics.bytesText(1024L * 1024 * 1024 * 1024))
    }

    @Test
    fun textes_de_pourcentage_et_d_anciennete() {
        assertEquals("n/d", MonitorMetrics.percentText(null))
        assertEquals("52 %", MonitorMetrics.percentText(52))

        val utc = TimeZone.getTimeZone("UTC")
        assertEquals("n/d", MonitorMetrics.clockText(null, utc))
        assertEquals("n/d", MonitorMetrics.clockText(0L, utc))
        assertEquals("14:03:22", MonitorMetrics.clockText(1_767_276_202_000L, utc))

        assertEquals("n/d", MonitorMetrics.ageText(null, 10_000L))
        assertEquals("à l'instant", MonitorMetrics.ageText(10_000L, 10_000L))
        assertEquals("il y a 12 s", MonitorMetrics.ageText(10_000L, 22_000L))
        assertEquals("il y a 3 min", MonitorMetrics.ageText(10_000L, 190_000L))
        assertEquals("il y a 2 h", MonitorMetrics.ageText(10_000L, 10_000L + 7_200_000L))
        assertEquals("horloge en arrière ⇒ à l'instant", "à l'instant", MonitorMetrics.ageText(20_000L, 10_000L))
    }

    @Test
    fun libelles_de_statut_de_rendu() {
        assertEquals("réussi", MonitorMetrics.runStatusText("success", true))
        assertEquals("échec", MonitorMetrics.runStatusText("error", false))
        assertEquals("terminé", MonitorMetrics.runStatusText("unknown", true))
        assertEquals("statut inconnu", MonitorMetrics.runStatusText("", false))
        assertEquals("interrompu", MonitorMetrics.runStatusText("interrupted", false))
    }

    @Test
    fun identifiant_court_et_image_sans_sous_dossier() {
        val run = LastRun(promptId = "abcdefghijkl", status = "success", completed = true)
        assertEquals("abcdefgh", run.shortId)
        assertEquals("abc", LastRun(promptId = "abc").shortId)
    }
}
