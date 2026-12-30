package com.aih.companion.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parser du QR d'appairage AI-Helper :
 * `{"v":1,"k":"aih-pair","u":"<base_url>","t":"<jeton>","n":"<nom>"}`.
 */
class PairPayloadTest {

    private fun valid(raw: String): PairPayload {
        val result = parsePairPayload(raw)
        assertTrue("payload attendu valide : $raw", result is PairParseResult.Valid)
        return (result as PairParseResult.Valid).payload
    }

    private fun invalid(raw: String): String {
        val result = parsePairPayload(raw)
        assertTrue("payload attendu refusé : $raw", result is PairParseResult.Invalid)
        return (result as PairParseResult.Invalid).message
    }

    private fun qr(
        v: String = "1",
        k: String = "\"aih-pair\"",
        u: String = "\"http://192.168.1.100:5000\"",
        t: String = "\"aih_secret_key\"",
        n: String? = "\"Maison\"",
    ): String {
        val fields = ArrayList<String>()
        fields.add("\"v\":$v")
        fields.add("\"k\":$k")
        fields.add("\"u\":$u")
        fields.add("\"t\":$t")
        if (n != null) fields.add("\"n\":$n")
        return "{" + fields.joinToString(",") + "}"
    }

    // ── cas valides ────────────────────────────────────────────────────────

    @Test
    fun qr_complet_est_accepte() {
        val payload = valid(qr())
        assertEquals("http://192.168.1.100:5000", payload.baseUrl)
        assertEquals("aih_secret_key", payload.token)
        assertEquals("Maison", payload.name)
        assertEquals("192.168.1.100:5000", payload.hostLabel)
    }

    @Test
    fun champ_n_facultatif() {
        val payload = valid(qr(n = null))
        assertEquals("http://192.168.1.100:5000", payload.baseUrl)
        assertNull("nom absent ⇒ null", payload.name)
    }

    @Test
    fun champ_n_vide_ou_null_vaut_absent() {
        assertNull(valid(qr(n = "\"\"")).name)
        assertNull(valid(qr(n = "null")).name)
    }

    @Test
    fun https_accepte_et_hote_sans_port() {
        val payload = valid(qr(u = "\"https://aih.example.com/\""))
        assertEquals("https://aih.example.com/", payload.baseUrl)
        assertEquals("aih.example.com", payload.hostLabel)
    }

    @Test
    fun espaces_autour_du_json_et_dans_les_valeurs_sont_toleres() {
        val payload = valid("   " + qr(u = "\" http://host:5000 \"", t = "\" aih_tok \"") + "  ")
        assertEquals("http://host:5000", payload.baseUrl)
        assertEquals("aih_tok", payload.token)
    }

    @Test
    fun version_en_chaine_est_toleree() {
        val payload = valid(qr(v = "\"1\""))
        assertEquals("http://192.168.1.100:5000", payload.baseUrl)
    }

    @Test
    fun champs_inconnus_supplementaires_sont_ignores() {
        val payload = valid(
            "{\"v\":1,\"k\":\"aih-pair\",\"u\":\"http://host\",\"t\":\"tok\",\"x\":{\"a\":1}}"
        )
        assertEquals("http://host", payload.baseUrl)
        assertNull(payload.name)
    }

    // ── cas refusés ────────────────────────────────────────────────────────

    @Test
    fun marqueur_k_inconnu_est_refuse() {
        assertEquals(PairQr.NOT_A_PAIR_QR, invalid(qr(k = "\"autre-chose\"")))
        assertEquals(PairQr.NOT_A_PAIR_QR, invalid(qr(k = "\"aih-draw\"")))
    }

    @Test
    fun marqueur_k_absent_est_refuse() {
        val message = invalid("{\"v\":1,\"u\":\"http://host\",\"t\":\"tok\"}")
        assertEquals(PairQr.NOT_A_PAIR_QR, message)
    }

    @Test
    fun version_differente_ou_absente_est_refusee() {
        assertTrue(invalid(qr(v = "2")).contains(PairQr.NOT_A_PAIR_QR))
        assertTrue(invalid(qr(v = "0")).contains(PairQr.NOT_A_PAIR_QR))
        assertTrue(invalid("{\"k\":\"aih-pair\",\"u\":\"http://host\",\"t\":\"tok\"}").contains(PairQr.NOT_A_PAIR_QR))
    }

    @Test
    fun url_non_http_est_refusee() {
        assertTrue(invalid(qr(u = "\"ftp://host:5000\"")).contains("http"))
        assertTrue(invalid(qr(u = "\"javascript:alert(1)\"")).contains("http"))
        assertTrue(invalid(qr(u = "\"192.168.1.100:5000\"")).contains("http"))
        assertTrue(invalid(qr(u = "\"\"")).contains("http"))
    }

    @Test
    fun url_sans_hote_est_refusee() {
        assertTrue(invalid(qr(u = "\"http://\"")).contains("incomplète"))
        assertTrue(invalid(qr(u = "\"https://?x=1\"")).contains("incomplète"))
    }

    @Test
    fun url_avec_espaces_est_refusee() {
        assertTrue(invalid(qr(u = "\"http://ho st\"")).contains("espaces"))
    }

    @Test
    fun jeton_vide_ou_absent_est_refuse() {
        assertTrue(invalid(qr(t = "\"\"")).contains("Jeton"))
        assertTrue(
            invalid("{\"v\":1,\"k\":\"aih-pair\",\"u\":\"http://host\"}").contains("Jeton")
        )
        assertTrue(invalid(qr(t = "\"   \"")).contains("Jeton"))
    }

    @Test
    fun json_invalide_est_refuse() {
        assertTrue(invalid("pas du json").contains(PairQr.NOT_A_PAIR_QR))
        assertTrue(invalid("{\"v\":1,\"k\":\"aih-pair\"").contains(PairQr.NOT_A_PAIR_QR))
        assertTrue(invalid("http://192.168.1.100:5000/api/comfy/draw/abc").contains(PairQr.NOT_A_PAIR_QR))
        assertTrue(invalid("[1,2,3]").contains(PairQr.NOT_A_PAIR_QR))
    }

    @Test
    fun contenu_vide_est_refuse() {
        assertTrue(invalid("").contains("vide"))
        assertTrue(invalid("   \n\t ").contains("vide"))
    }

    @Test
    fun hote_extrait_avec_ou_sans_schema() {
        assertEquals("host:5000", hostOf("http://host:5000/api"))
        assertEquals("host", hostOf("https://host?x=1"))
        assertEquals("hote", hostOf("hote"))
        assertEquals("host:5000", hostOf("http://user:pass@host:5000/"))
    }
}
