package com.aih.companion.nav

import com.aih.companion.core.net.AppNet
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.InMemoryKeyValueStore
import com.aih.companion.core.prefs.TransportMode
import com.aih.companion.feature.settings.PairMessages
import com.aih.companion.feature.settings.PairQr
import com.aih.companion.feature.settings.PairStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Appairage par QR code côté ViewModel : parse → pré-remplissage →
 * `GET /api/auth/me` → préférences enregistrées (succès) ou configuration
 * existante intacte (échec).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PairAppViewModelTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        AppNet.setApiKey("")
        runCatching { server.shutdown() }
        Dispatchers.resetMain()
    }

    // ── utilitaires ────────────────────────────────────────────────────────

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private fun qrJson(
        url: String = baseUrl(),
        token: String = "aih_qr_key",
        name: String = "Maison",
    ): String = """{"v":1,"k":"aih-pair","u":"$url","t":"$token","n":"$name"}"""

    private fun enqueueHealth() {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("{\"ok\":true,\"service\":\"ai-helper-backend\",\"build\":\"2026.12\"}")
        )
    }

    private fun enqueueMe(username: String) {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {"id": 7, "username": "$username", "display_name": "Alice",
                 "role": "admin", "avatar": "", "avatar_url": ""}
                """.trimIndent()
            )
        )
    }

    private fun storeWithExistingConfig() = InMemoryKeyValueStore(
        mapOf(
            AppPrefs.KEY_BASE_URL to baseUrl(),
            AppPrefs.KEY_API_KEY to "ancienne_cle",
            AppPrefs.KEY_COMFY_URL to "http://192.168.1.100:8188",
            AppPrefs.KEY_TRANSPORT to TransportMode.DIRECT.name,
            AppPrefs.KEY_PRESET_ID to "preset-1",
            AppPrefs.KEY_LAST_TAB to "chat",
        )
    )

    /** ViewModel déjà configuré et autorisé (health + auth/me consommés). */
    private suspend fun configuredVm(store: InMemoryKeyValueStore): AppViewModel {
        enqueueHealth()
        enqueueMe("vieille_cle")
        val vm = AppViewModel(AppPrefs(store), AppNet.testClient("ancienne_cle"), Dispatchers.Unconfined)
        withTimeout(5_000) { vm.session.first { it.user != null } }
        server.takeRequest() // /api/health
        server.takeRequest() // /api/auth/me (ancienne clé)
        assertEquals(AuthGate.AUTHORIZED, vm.nav.value.gate)
        return vm
    }

    // ── succès ─────────────────────────────────────────────────────────────

    @Test
    fun appairage_reussi_enregistre_les_preferences_et_autorise_l_acces() = runBlocking {
        val store = storeWithExistingConfig()
        val vm = configuredVm(store)

        enqueueMe("qr")
        vm.onPairScanned(qrJson(token = "aih_qr_key"))

        val state = withTimeout(5_000) { vm.pair.first { it.status == PairStatus.SAVED } }
        assertEquals(
            "Connecté à ${server.hostName}:${server.port}",
            state.success,
        )
        assertNull(state.error)

        // La vérification porte bien le jeton du QR (pas la clé enregistrée).
        val request = server.takeRequest()
        assertEquals("/api/auth/me", request.path)
        assertEquals("Bearer aih_qr_key", request.getHeader("Authorization"))

        // URL + jeton enregistrés, tout le reste des réglages est conservé.
        assertEquals(baseUrl(), store.getString(AppPrefs.KEY_BASE_URL))
        assertEquals("aih_qr_key", store.getString(AppPrefs.KEY_API_KEY))
        assertEquals("http://192.168.1.100:8188", store.getString(AppPrefs.KEY_COMFY_URL))
        assertEquals(TransportMode.DIRECT.name, store.getString(AppPrefs.KEY_TRANSPORT))
        assertEquals("preset-1", store.getString(AppPrefs.KEY_PRESET_ID))
        assertEquals("chat", store.getString(AppPrefs.KEY_LAST_TAB))

        assertEquals("aih_qr_key", vm.settings.value.apiKey)
        assertEquals(baseUrl(), vm.settings.value.baseUrl)
        assertEquals(AuthGate.AUTHORIZED, vm.nav.value.gate)
        assertNotNull(vm.session.value.user)
    }

    @Test
    fun appairage_reussi_depuis_la_garde_ouvre_l_application() = runBlocking {
        val store = InMemoryKeyValueStore()
        val vm = AppViewModel(AppPrefs(store), AppNet.testClient(), Dispatchers.Unconfined)
        assertEquals(AuthGate.MISSING_CONFIG, vm.nav.value.gate)
        assertTrue("garde : Réglages verrouillés", vm.nav.value.settingsLocked)

        enqueueMe("qr")
        vm.onPairScanned(qrJson())

        val state = withTimeout(5_000) { vm.pair.first { it.status == PairStatus.SAVED } }
        assertEquals("Connecté à ${server.hostName}:${server.port}", state.success)
        assertEquals(AuthGate.AUTHORIZED, vm.nav.value.gate)
        assertTrue("les onglets deviennent accessibles", vm.nav.value.tabsVisible)
        assertFalse("l'écran de garde se referme", vm.nav.value.settingsLocked)
    }

    // ── échecs : configuration existante intacte ───────────────────────────

    @Test
    fun cle_refusee_401_n_ecrase_pas_la_configuration() = runBlocking {
        val store = storeWithExistingConfig()
        val before = store.snapshot()
        val vm = configuredVm(store)

        server.enqueue(
            MockResponse().setResponseCode(401).setBody("{\"error\":\"clé invalide\"}")
        )
        vm.onPairScanned(qrJson(token = "aih_mauvaise_cle"))

        val state = withTimeout(5_000) { vm.pair.first { it.status == PairStatus.FAILED } }
        assertEquals(PairMessages.UNAUTHORIZED, state.error)
        assertNull(state.success)
        assertNotNull("le payload reste pré-rempli pour correction", state.draft)
        assertEquals("Bearer aih_mauvaise_cle", server.takeRequest().getHeader("Authorization"))

        assertEquals("configuration inchangée", before, store.snapshot())
        assertEquals("ancienne_cle", vm.settings.value.apiKey)
        assertEquals(baseUrl(), vm.settings.value.baseUrl)
        assertEquals(AuthGate.AUTHORIZED, vm.nav.value.gate)
    }

    @Test
    fun serveur_injoignable_n_ecrase_pas_la_configuration() = runBlocking {
        val store = storeWithExistingConfig()
        val before = store.snapshot()
        val vm = configuredVm(store)

        server.shutdown() // plus personne pour répondre
        vm.onPairScanned(qrJson(token = "aih_qr_key"))

        val state = withTimeout(10_000) { vm.pair.first { it.status == PairStatus.FAILED } }
        assertTrue(
            "message réseau attendu : ${state.error}",
            state.error!!.startsWith(PairMessages.UNREACHABLE),
        )
        assertEquals("configuration inchangée", before, store.snapshot())
        assertEquals("ancienne_cle", vm.settings.value.apiKey)
    }

    @Test
    fun qr_invalide_ne_fait_aucune_requete_ni_ecriture() = runBlocking {
        val store = storeWithExistingConfig()
        val before = store.snapshot()
        val vm = configuredVm(store)
        val requestsBefore = server.requestCount

        vm.onPairScanned("{\"v\":1,\"k\":\"autre\",\"u\":\"http://x\",\"t\":\"tok\"}")

        val state = vm.pair.value
        assertEquals(PairStatus.FAILED, state.status)
        assertEquals(PairQr.NOT_A_PAIR_QR, state.error)
        assertNull("aucun pré-remplissage", state.draft)
        assertEquals("aucune requête réseau", requestsBefore, server.requestCount)
        assertEquals(before, store.snapshot())
    }

    @Test
    fun qr_json_illisible_est_refuse_sans_ecriture() = runBlocking {
        val store = InMemoryKeyValueStore()
        val vm = AppViewModel(AppPrefs(store), AppNet.testClient(), Dispatchers.Unconfined)

        vm.onPairScanned("n'importe quoi")

        assertTrue(vm.pair.value.error!!.contains(PairQr.NOT_A_PAIR_QR))
        assertTrue("aucune préférence écrite", store.snapshot().isEmpty())
        assertEquals(0, server.requestCount)
    }

    // ── annulation / caméra ────────────────────────────────────────────────

    @Test
    fun annulation_du_scan_est_sans_effet() = runBlocking {
        val store = InMemoryKeyValueStore()
        val vm = AppViewModel(AppPrefs(store), AppNet.testClient(), Dispatchers.Unconfined)

        vm.onPairCancelled()

        val state = vm.pair.value
        assertEquals(PairStatus.IDLE, state.status)
        assertNull("aucun message sur une annulation", state.message)
        assertTrue(store.snapshot().isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun permission_camera_refusee_affiche_un_message_sans_rien_ecrire() = runBlocking {
        val store = InMemoryKeyValueStore()
        val vm = AppViewModel(AppPrefs(store), AppNet.testClient(), Dispatchers.Unconfined)

        vm.onPairCameraDenied()

        assertEquals(PairMessages.CAMERA_DENIED, vm.pair.value.error)
        assertEquals(PairStatus.FAILED, vm.pair.value.status)
        assertTrue(store.snapshot().isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun scanner_indisponible_affiche_un_message_sans_rien_ecrire() = runBlocking {
        val store = InMemoryKeyValueStore()
        val vm = AppViewModel(AppPrefs(store), AppNet.testClient(), Dispatchers.Unconfined)

        vm.onPairScannerUnavailable()

        assertEquals(PairMessages.SCANNER_UNAVAILABLE, vm.pair.value.error)
        assertTrue(store.snapshot().isEmpty())
    }
}
