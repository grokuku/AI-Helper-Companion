package com.aih.companion.feature.monitor

import androidx.lifecycle.viewModelScope
import com.aih.companion.core.net.ApiResult
import com.aih.companion.data.monitor.GpuStats
import com.aih.companion.data.monitor.MonitorRepository
import com.aih.companion.data.monitor.MonitorSnapshot
import com.aih.companion.data.monitor.PreviewInfo
import com.aih.companion.data.monitor.QueueStats
import com.aih.companion.data.monitor.SystemStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Sondage, états et trame de prévisualisation du monitoring, avec un dépôt
 * factice et le temps virtuel (`runTest` : aucune attente réelle).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MonitorViewModelTest {

    private val scheduler = TestCoroutineScheduler()
    private val mainDispatcher = StandardTestDispatcher(scheduler)

    /** ViewModels créés par le test courant (leur boucle doit être arrêtée). */
    private val createdViewModels = mutableListOf<MonitorViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ── sondage ────────────────────────────────────────────────────────────

    @Test
    fun sonde_toutes_les_2_s_quand_l_onglet_est_visible() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        assertEquals("sondage immédiat au démarrage", 1, repo.snapshotCalls)
        assertTrue(vm.state.value.polling)
        assertNotNull(vm.state.value.snapshot)
        assertEquals(1_000L, vm.state.value.lastSuccessAt)

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(2, repo.snapshotCalls)

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(3, repo.snapshotCalls)

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(4, repo.snapshotCalls)
    }

    @Test
    fun ralentit_a_10_s_quand_l_onglet_n_est_pas_affiche() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)
        vm.setForeground(true)
        vm.setVisible(false)

        vm.start()
        runCurrent()
        assertEquals(1, repo.snapshotCalls)

        advanceTimeBy(2_500L)
        runCurrent()
        assertEquals("pas de sondage à 2 s onglet masqué", 1, repo.snapshotCalls)

        advanceTimeBy(7_500L)
        runCurrent()
        assertEquals("sondage à 10 s", 2, repo.snapshotCalls)
    }

    @Test
    fun le_sondage_s_arrete_en_arriere_plan_et_repart_au_retour() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        assertEquals(1, repo.snapshotCalls)

        vm.setForeground(false)
        runCurrent()
        assertFalse("sondage annoncé arrêté", vm.state.value.polling)
        assertFalse(vm.state.value.loading)

        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals("aucune requête en arrière-plan", 1, repo.snapshotCalls)

        vm.setForeground(true)
        runCurrent()
        assertEquals("reprise immédiate au retour", 2, repo.snapshotCalls)
        assertTrue(vm.state.value.polling)
    }

    @Test
    fun start_est_idempotent() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        vm.start()
        runCurrent()
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals("une seule boucle de sondage", 2, repo.snapshotCalls)
    }

    @Test
    fun refresh_sonde_immediatement_sans_attendre_la_cadence() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)
        vm.setVisible(false)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        assertEquals(1, repo.snapshotCalls)

        repo.result = ApiResult.Ok(snapshot(running = 3))
        vm.refresh()
        runCurrent()

        assertEquals("sondage manuel immédiat", 2, repo.snapshotCalls)
        assertEquals(3, vm.state.value.snapshot!!.queue.runningCount)
        assertFalse("l'indicateur de rafraîchissement retombe", vm.state.value.refreshing)
    }

    @Test
    fun refresh_avant_start_demarre_le_sondage() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)

        vm.refresh()
        runCurrent()

        assertEquals(1, repo.snapshotCalls)
        assertNotNull(vm.state.value.snapshot)
    }

    // ── états ──────────────────────────────────────────────────────────────

    @Test
    fun erreur_reseau_transitoire_n_efface_pas_les_dernieres_donnees() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        val first = vm.state.value.snapshot
        assertNotNull(first)

        repo.result = ApiResult.Failure("Connexion impossible : réseau indisponible")
        advanceTimeBy(2_000L)
        runCurrent()

        val state = vm.state.value
        assertEquals("instantané conservé", first, state.snapshot)
        assertTrue(state.error!!.contains("Connexion impossible"))
        assertFalse(state.loading)
        assertTrue("l'erreur est non bloquante", state.hasData)
        assertEquals(1_000L, state.lastSuccessAt)

        // Le sondage suivant réussit : l'erreur disparaît d'elle-même.
        repo.result = ApiResult.Ok(snapshot(running = 2))
        advanceTimeBy(2_000L)
        runCurrent()
        assertNull(vm.state.value.error)
        assertEquals(2, vm.state.value.snapshot!!.queue.runningCount)
        assertEquals(0, vm.state.value.consecutiveFailures)
    }

    @Test
    fun relais_non_configure_503_donne_l_etat_dedie() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.HttpError(503, "Le relais de monitoring n'est pas configuré sur ce serveur.")
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()

        val state = vm.state.value
        assertTrue(state.notConfigured)
        assertEquals(MONITOR_NOT_CONFIGURED, state.error)
        assertFalse("pas d'écran d'erreur générique", state.errorOnly)
        assertNull(state.snapshot)
    }

    @Test
    fun cle_refusee_401_remonte_le_message_de_l_api() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.HttpError(401, "Non connecté")
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()

        val state = vm.state.value
        assertTrue(state.unauthorized)
        assertEquals("Clé API refusée (401)", state.error)
        assertFalse(state.notConfigured)
    }

    @Test
    fun dismiss_error_efface_le_bandeau_sans_toucher_aux_donnees() = pollTest {
        val repo = FakeRepo()
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        repo.result = ApiResult.Failure("réseau")
        advanceTimeBy(2_000L)
        runCurrent()
        assertNotNull(vm.state.value.error)

        vm.dismissError()
        assertNull(vm.state.value.error)
        assertNotNull(vm.state.value.snapshot)
    }

    // ── prévisualisation ───────────────────────────────────────────────────

    @Test
    fun la_trame_n_est_retelechargee_que_si_sa_cle_change() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.Ok(snapshot(ts = 100.0))
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        assertEquals(1, repo.previewCalls)
        assertEquals("100.0|9", vm.preview.value?.key)

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals("même trame ⇒ pas de nouveau téléchargement", 1, repo.previewCalls)

        repo.result = ApiResult.Ok(snapshot(ts = 101.5))
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(2, repo.previewCalls)
        assertEquals("101.5|9", vm.preview.value?.key)
    }

    @Test
    fun preview_null_dans_l_instantane_vide_la_trame() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.Ok(snapshot(ts = 100.0))
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        assertNotNull(vm.preview.value)

        repo.result = ApiResult.Ok(snapshot(ts = null))
        advanceTimeBy(2_000L)
        runCurrent()
        assertNull("aucun aperçu en cours ⇒ plus de trame", vm.preview.value)
    }

    @Test
    fun preview_absente_404_ne_met_pas_l_ecran_en_erreur() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.Ok(snapshot(ts = 100.0))
        repo.previewResult = ApiResult.HttpError(404, "Aucune image de prévisualisation disponible.")
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()

        assertNull(vm.preview.value)
        assertNull("un 404 d'aperçu n'est pas une erreur d'écran", vm.state.value.error)
        assertNotNull(vm.state.value.snapshot)
    }

    @Test
    fun echec_transitoire_de_la_trame_conserve_la_precedente() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.Ok(snapshot(ts = 100.0))
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        val kept = vm.preview.value
        assertNotNull(kept)

        repo.result = ApiResult.Ok(snapshot(ts = 101.0))
        repo.previewResult = ApiResult.Failure("Connexion impossible")
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals("ancienne trame gardée", kept, vm.preview.value)
        assertEquals(2, repo.previewCalls)
    }

    @Test
    fun un_503_oublie_la_trame_et_ne_sonde_plus_l_apercu() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.Ok(snapshot(ts = 100.0))
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        assertNotNull(vm.preview.value)

        repo.result = ApiResult.HttpError(503, "relais non configuré")
        advanceTimeBy(2_000L)
        runCurrent()

        assertNull(vm.preview.value)
        assertTrue(vm.state.value.notConfigured)
        assertEquals("aucun appel d'aperçu sur un échec 503", 1, repo.previewCalls)
    }

    @Test
    fun refresh_manuel_force_le_retelechargement_de_la_trame() = pollTest {
        val repo = FakeRepo()
        repo.result = ApiResult.Ok(snapshot(ts = 100.0))
        val vm = viewModel(repo)
        vm.setVisible(true)
        vm.setForeground(true)

        vm.start()
        runCurrent()
        assertEquals(1, repo.previewCalls)

        vm.refresh()
        runCurrent()
        assertEquals("le rafraîchissement manuel redemande la trame", 2, repo.previewCalls)
    }

    // ── outillage ──────────────────────────────────────────────────────────

    /**
     * Test sous temps virtuel, borné : la boucle de sondage vit dans
     * `viewModelScope` (hors du scope du test) ; sans annulation explicite,
     * `runTest` drainerait le temps virtuel à l'infini (delay(2 s) sans fin).
     * On coupe donc les ViewModels créés dans un `finally`, avant le ménage
     * de `runTest`.
     */
    private fun pollTest(block: suspend TestScope.() -> Unit) = runTest(mainDispatcher) {
        try {
            block()
        } finally {
            createdViewModels.forEach { it.viewModelScope.cancel() }
            createdViewModels.clear()
            runCurrent()
        }
    }

    private fun viewModel(repo: MonitorRepository, now: () -> Long = { 1_000L }) =
        MonitorViewModel(repo = repo, io = StandardTestDispatcher(scheduler), now = now)
            .also { createdViewModels += it }

    private fun snapshot(ts: Double? = null, running: Int = 1) = MonitorSnapshot(
        queue = QueueStats(runningCount = running, pendingCount = 0),
        system = SystemStats(
            vramTotal = 1_000L,
            vramFree = 500L,
            ramTotal = 2_000L,
            ramFree = 1_000L,
            cpuPercent = 10.0,
            memoryPercent = 20.0,
        ),
        gpu = GpuStats(utilPercent = 5, vramUsed = 500L),
        preview = ts?.let { PreviewInfo(ts = it, nodeId = "9", mime = "image/jpeg", stale = false) },
        lastRuns = emptyList(),
    )

    /** Dépôt factice : résultat courant modifiable, compteurs d'appels. */
    private class FakeRepo : MonitorRepository {

        var result: ApiResult<MonitorSnapshot> = ApiResult.Ok(MonitorSnapshot())
        var previewResult: ApiResult<ByteArray> = ApiResult.Ok(byteArrayOf(1, 2, 3))
        var snapshotCalls = 0
        var previewCalls = 0

        override fun snapshot(): ApiResult<MonitorSnapshot> {
            snapshotCalls++
            return result
        }

        override fun preview(): ApiResult<ByteArray> {
            previewCalls++
            return previewResult
        }
    }
}
