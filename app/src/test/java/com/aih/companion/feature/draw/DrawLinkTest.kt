package com.aih.companion.feature.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Validation pure des liens de dessin (QR de la node AIHImageCanvas). */
class DrawLinkTest {

    private val directSansPrefixe = "http://192.168.1.20:8188/aih/draw/tok123?l=fr"

    @Test
    fun lien_du_relais_ai_helper_accepte_et_normalise() {
        val result = DrawLink.validate("http://192.168.1.100:5000/api/comfy/draw/abcDEF_-123?l=fr")
        assertTrue(result is DrawLinkResult.Valid)
        val valid = result as DrawLinkResult.Valid
        assertEquals("http://192.168.1.100:5000/api/comfy/draw/abcDEF_-123?l=fr", valid.url)
        assertEquals("abcDEF_-123", valid.token)
        assertTrue("relais /api/comfy/", valid.relayed)
    }

    @Test
    fun lien_du_pack_accepte_en_https() {
        val valid = DrawLink.validate("https://aih.example.org/aih/draw/tok123?l=en") as DrawLinkResult.Valid
        assertEquals("https://aih.example.org/aih/draw/tok123?l=en", valid.url)
        assertEquals("tok123", valid.token)
        assertFalse("page servie par le pack", valid.relayed)
    }

    @Test
    fun espaces_autour_et_slash_final_sont_toleres() {
        val valid = DrawLink.validate("  http://host:5000/api/comfy/draw/tok/  ") as DrawLinkResult.Valid
        assertEquals("http://host:5000/api/comfy/draw/tok", valid.url)
        assertEquals("tok", valid.token)
    }

    @Test
    fun fragment_ignore_et_query_inconnue_retiree() {
        val valid = DrawLink.validate("http://host/api/comfy/draw/tok?l=fr&x=1#frag") as DrawLinkResult.Valid
        assertEquals("http://host/api/comfy/draw/tok?l=fr", valid.url)

        val noLang = DrawLink.validate("http://host/api/comfy/draw/tok?x=1") as DrawLinkResult.Valid
        assertEquals("http://host/api/comfy/draw/tok", noLang.url)
    }

    @Test
    fun langue_inconnue_retiree() {
        val valid = DrawLink.validate("http://host/aih/draw/tok?l=zz") as DrawLinkResult.Valid
        assertEquals("http://host/aih/draw/tok", valid.url)
    }

    @Test
    fun lien_vide_refuse() {
        assertTrue(DrawLink.validate("   ") is DrawLinkResult.Invalid)
        assertTrue(DrawLink.validate("") is DrawLinkResult.Invalid)
    }

    @Test
    fun schema_non_http_refuse() {
        listOf(
            "javascript:alert(1)",
            "file:///api/comfy/draw/tok",
            "ftp://host/api/comfy/draw/tok",
            "data:text/html,/api/comfy/draw/tok",
        ).forEach { raw ->
            val result = DrawLink.validate(raw)
            assertTrue(raw, result is DrawLinkResult.Invalid)
            assertTrue(
                raw,
                (result as DrawLinkResult.Invalid).message.contains("http"),
            )
        }
    }

    @Test
    fun chemin_hors_dessin_refuse() {
        listOf(
            "http://host/api/media/12",
            "http://host/api/comfy/monitor",
            "http://host/aih/monitor",
            "http://host/",
        ).forEach { raw ->
            val result = DrawLink.validate(raw)
            assertTrue(raw, result is DrawLinkResult.Invalid)
            assertTrue(
                raw,
                (result as DrawLinkResult.Invalid).message.contains("/api/comfy/draw/"),
            )
        }
    }

    @Test
    fun jeton_absent_ou_invalide_refuse() {
        listOf(
            "http://host/api/comfy/draw/",
            "http://host/aih/draw/",
            "http://host/api/comfy/draw/a%20b",
            "http://host/api/comfy/draw/a.b",
            "http://host/api/comfy/draw/ab/cd",
        ).forEach { raw ->
            assertTrue(raw, DrawLink.validate(raw) is DrawLinkResult.Invalid)
        }
    }

    @Test
    fun autorite_absente_ou_identifiants_refuses() {
        assertTrue(DrawLink.validate("http:///api/comfy/draw/tok") is DrawLinkResult.Invalid)
        val withUser = DrawLink.validate("http://user:pass@host/api/comfy/draw/tok")
        assertTrue(withUser is DrawLinkResult.Invalid)
        assertTrue((withUser as DrawLinkResult.Invalid).message.contains("identifiants"))
    }

    @Test
    fun lien_illisible_refuse() {
        val result = DrawLink.validate("http://host/api/comfy/draw/tok with spaces")
        assertTrue(result is DrawLinkResult.Invalid)
    }

    @Test
    fun extraction_du_jeton_et_normalisation() {
        assertEquals("abc", DrawLink.extractToken("http://host/api/comfy/draw/abc?l=fr"))
        assertEquals("abc", DrawLink.extractToken("https://host/aih/draw/abc"))
        assertNull(DrawLink.extractToken("http://host/api/media/1"))
        assertNull(DrawLink.extractToken("n'importe quoi"))

        assertEquals(
            "http://host/api/comfy/draw/abc?l=fr",
            DrawLink.normalize(" http://host/api/comfy/draw/abc?l=fr "),
        )
        assertNull(DrawLink.normalize("javascript:alert(1)"))
    }

    @Test
    fun chemin_de_base_devant_le_chemin_de_dessin_est_conserve() {
        // Pack servi derrière un sous-chemin de reverse proxy (adresse saisie
        // dans les Réglages : http://hote:8188/comfy) : le préfixe fait partie
        // du lien et doit survivre à la normalisation.
        val valid = DrawLink.validate("http://192.168.1.20:8188/comfy/aih/draw/tok123?l=fr") as DrawLinkResult.Valid
        assertEquals("http://192.168.1.20:8188/comfy/aih/draw/tok123?l=fr", valid.url)
        assertEquals("tok123", valid.token)
        assertEquals("/comfy", valid.prefix)
        assertFalse(valid.relayed)

        assertEquals(
            "http://hote/comfy",
            DrawLink.baseOf("http://hote/comfy/aih/draw/tok123?l=fr"),
        )
        // Sans préfixe : base = origine, et la base est nulle hors lien de dessin.
        assertEquals("http://192.168.1.20:8188", DrawLink.baseOf(directSansPrefixe))
        assertNull(DrawLink.baseOf("http://hote/api/media/1"))
        assertNull(DrawLink.baseOf(null))
        assertEquals("", (DrawLink.validate(directSansPrefixe) as DrawLinkResult.Valid).prefix)
    }

    @Test
    fun chemin_de_base_biscornu_est_refuse() {
        listOf(
            // segment vide (double slash), remontée de dossier, encodage
            "http://host//aih/draw/tok",
            "http://host/a/../aih/draw/tok",
            "http://host/%2e%2e/aih/draw/tok",
            "http://host/..%2f/aih/draw/tok",
            "http://host/espace /aih/draw/tok",
        ).forEach { raw ->
            assertTrue(raw, DrawLink.validate(raw) is DrawLinkResult.Invalid)
        }
        // Deux chemins de dessin empilés : le PREMIER compte, le jeton porte un
        // « / » et il est donc refusé (aucun préfixe exotique n'est accepté).
        assertTrue(
            DrawLink.validate("http://host/aih/draw/x/aih/draw/tok") is DrawLinkResult.Invalid,
        )
    }

    @Test
    fun langue_historique_du_lien_avec_defaut_francais() {
        assertEquals("fr", DrawLink.legacyLangOf("http://host/api/comfy/draw/abc?l=fr"))
        assertEquals("en", DrawLink.legacyLangOf("http://host/api/comfy/draw/abc?l=en"))
        assertEquals(DrawLink.LEGACY_LANG, DrawLink.legacyLangOf("http://host/api/comfy/draw/abc"))
        assertEquals(DrawLink.LEGACY_LANG, DrawLink.legacyLangOf(null))
    }
}
