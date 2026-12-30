package com.aih.companion.feature.settings

import com.aih.companion.core.prefs.AppSettings
import com.aih.companion.core.prefs.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Réduction pure de l'appairage par QR code (écran Réglages). */
class PairStateTest {

    private val payload = PairPayload(
        baseUrl = "http://192.168.1.100:5000/",
        token = "aih_secret_key",
        name = "Maison",
    )

    private fun parsed() = reducePair(PairState(), PairEvent.Parsed(payload))

    @Test
    fun etat_initial_au_repos() {
        val state = PairState()
        assertEquals(PairStatus.IDLE, state.status)
        assertFalse(state.busy)
        assertNull(state.error)
        assertNull(state.success)
        assertNull("aucun pré-remplissage sans scan", state.draft)
    }

    @Test
    fun qr_valide_pre_remplit_les_champs_sans_etre_un_succes() {
        val state = parsed()
        assertEquals(PairStatus.PARSED, state.status)
        assertEquals(payload, state.draft)
        assertNull("pas encore vérifié ⇒ aucun message de succès", state.success)
        assertNull(state.error)
    }

    @Test
    fun verification_en_cours() {
        val state = reducePair(parsed(), PairEvent.VerifyStarted)
        assertEquals(PairStatus.VERIFYING, state.status)
        assertTrue(state.busy)
        assertEquals("le payload reste disponible pour le pré-remplissage", payload, state.draft)
    }

    @Test
    fun succes_affiche_l_hote() {
        val state = reducePair(reducePair(parsed(), PairEvent.VerifyStarted), PairEvent.Verified)
        assertEquals(PairStatus.SAVED, state.status)
        assertEquals("Connecté à 192.168.1.100:5000", state.success)
        assertNull(state.error)
        assertFalse(state.busy)
    }

    @Test
    fun succes_sans_payload_est_ignore() {
        val state = reducePair(PairState(), PairEvent.Verified)
        assertEquals(PairStatus.IDLE, state.status)
        assertNull(state.message)
    }

    @Test
    fun echec_401_affiche_un_message_et_garde_le_payload() {
        val state = reducePair(
            reducePair(parsed(), PairEvent.VerifyStarted),
            PairEvent.VerifyFailed(PairMessages.UNAUTHORIZED),
        )
        assertEquals(PairStatus.FAILED, state.status)
        assertEquals(PairMessages.UNAUTHORIZED, state.error)
        assertEquals("champs toujours pré-remplis pour correction", payload, state.draft)
        assertNull(state.success)
    }

    @Test
    fun qr_refuse_affiche_le_message_du_parser() {
        val state = reducePair(PairState(), PairEvent.Rejected(PairQr.NOT_A_PAIR_QR))
        assertEquals(PairStatus.FAILED, state.status)
        assertEquals(PairQr.NOT_A_PAIR_QR, state.error)
        assertNull("aucun pré-remplissage sur un QR refusé", state.draft)
    }

    @Test
    fun annulation_abandonne_un_payload_non_verifie_sans_message() {
        val state = reducePair(parsed(), PairEvent.Cancelled)
        assertEquals(PairStatus.IDLE, state.status)
        assertNull(state.draft)
        assertNull("aucun message sur une annulation", state.message)
    }

    @Test
    fun annulation_ne_efface_pas_un_succes_deja_affiche() {
        val saved = reducePair(reducePair(parsed(), PairEvent.VerifyStarted), PairEvent.Verified)
        val state = reducePair(saved, PairEvent.Cancelled)
        assertEquals(PairStatus.SAVED, state.status)
        assertEquals("Connecté à 192.168.1.100:5000", state.success)
    }

    @Test
    fun permission_camera_refusee_donne_un_message_clair() {
        val state = reducePair(parsed(), PairEvent.CameraDenied)
        assertEquals(PairStatus.FAILED, state.status)
        assertEquals(PairMessages.CAMERA_DENIED, state.error)
        assertTrue(state.error!!.contains("caméra"))
    }

    @Test
    fun scanner_indisponible_donne_un_message_clair() {
        val state = reducePair(parsed(), PairEvent.ScannerUnavailable)
        assertEquals(PairStatus.FAILED, state.status)
        assertEquals(PairMessages.SCANNER_UNAVAILABLE, state.error)
    }

    @Test
    fun dismiss_efface_le_message_sauf_pendant_la_verification() {
        val failed = reducePair(PairState(), PairEvent.Rejected(PairQr.NOT_A_PAIR_QR))
        val cleared = reducePair(failed, PairEvent.Dismissed)
        assertEquals(PairStatus.IDLE, cleared.status)
        assertNull(cleared.message)

        val verifying = reducePair(parsed(), PairEvent.VerifyStarted)
        assertEquals(verifying, reducePair(verifying, PairEvent.Dismissed))
    }

    // ── configuration résultant d'un appairage réussi ─────────────────────

    @Test
    fun appairage_reussi_ne_change_que_l_url_et_la_cle() {
        val existing = AppSettings(
            baseUrl = "http://ancien:5000",
            apiKey = "ancienne_cle",
            comfyUrl = "http://192.168.1.100:8188",
            transportMode = TransportMode.DIRECT,
            presetId = "preset-1",
            lastTab = "chat",
        )

        val paired = existing.withPairing(payload)

        assertEquals("http://192.168.1.100:5000", paired.baseUrl)
        assertEquals("aih_secret_key", paired.apiKey)
        assertEquals("http://192.168.1.100:8188", paired.comfyUrl)
        assertEquals(TransportMode.DIRECT, paired.transportMode)
        assertEquals("preset-1", paired.presetId)
        assertEquals("chat", paired.lastTab)
        assertTrue(paired.configured)
    }
}
