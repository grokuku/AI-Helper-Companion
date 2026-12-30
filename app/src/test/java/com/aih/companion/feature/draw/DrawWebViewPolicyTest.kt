package com.aih.companion.feature.draw

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Règles de la WebView de dessin : ce qui est « la page » et ce qui la concerne. */
class DrawWebViewPolicyTest {

    private val relay = "https://ai-helper.example/api/comfy/draw/tok123?l=fr"
    private val direct = "http://192.168.1.100:5000/aih/draw/tok123?l=fr"

    // ── isPageUrl ──────────────────────────────────────────────────────────

    @Test
    fun une_page_http_ou_https_est_une_page() {
        assertTrue(DrawWebViewPolicy.isPageUrl(relay))
        assertTrue(DrawWebViewPolicy.isPageUrl(direct))
        assertTrue(DrawWebViewPolicy.isPageUrl("  " + relay + "  "))
    }

    @Test
    fun about_blank_et_autres_schemas_ne_sont_pas_la_page() {
        // `about:blank` est le document initial de la WebView : `onPageFinished`
        // est appelé pour lui AVANT la page → ne doit jamais valoir « page prête ».
        assertFalse(DrawWebViewPolicy.isPageUrl("about:blank"))
        assertFalse(DrawWebViewPolicy.isPageUrl("data:text/html,<h1>x</h1>"))
        assertFalse(DrawWebViewPolicy.isPageUrl("chrome-error://chromewebdata/"))
        assertFalse(DrawWebViewPolicy.isPageUrl("javascript:alert(1)"))
        assertFalse(DrawWebViewPolicy.isPageUrl(""))
        assertFalse(DrawWebViewPolicy.isPageUrl("   "))
        assertFalse(DrawWebViewPolicy.isPageUrl(null))
        assertFalse(DrawWebViewPolicy.isPageUrl("pas une url"))
    }

    // ── isMainFrameEvent ───────────────────────────────────────────────────

    @Test
    fun le_drapeau_main_frame_fait_foi_quand_il_est_vrai() {
        assertTrue(DrawWebViewPolicy.isMainFrameEvent(true, "https://cdn.example/x.png", relay))
        assertTrue(DrawWebViewPolicy.isMainFrameEvent(true, null, relay))
    }

    @Test
    fun un_main_frame_faux_mais_meme_page_reste_un_evenement_de_la_page() {
        // Certains WebView renvoient isForMainFrame=false pour la page principale
        // (erreur après redirection) : sans ce repli, l'erreur serait avalée et
        // l'écran resterait vide, sans message.
        assertTrue(DrawWebViewPolicy.isMainFrameEvent(false, relay, relay))
        // Requête différente (query) mais même document : même page.
        assertTrue(
            DrawWebViewPolicy.isMainFrameEvent(
                false,
                "/api/comfy/draw/tok123?l=en".let { "https://ai-helper.example$it" },
                relay,
            )
        )
    }

    @Test
    fun une_sous_ressource_n_est_pas_un_evenement_de_la_page() {
        assertFalse(DrawWebViewPolicy.isMainFrameEvent(false, "https://ai-helper.example/favicon.ico", relay))
        assertFalse(DrawWebViewPolicy.isMainFrameEvent(false, "https://autre.example/api/comfy/draw/tok123", relay))
        assertFalse(DrawWebViewPolicy.isMainFrameEvent(false, null, relay))
        assertFalse(DrawWebViewPolicy.isMainFrameEvent(false, "pas une url", relay))
    }

    // ── samePage ───────────────────────────────────────────────────────────

    @Test
    fun same_page_ignore_la_requete_le_fragment_et_la_casse_de_l_hote() {
        assertTrue(DrawWebViewPolicy.samePage(relay, "https://AI-HELPER.example/api/comfy/draw/tok123"))
        assertTrue(DrawWebViewPolicy.samePage(direct, "http://192.168.1.100:5000/aih/draw/tok123#bas"))
        assertFalse(DrawWebViewPolicy.samePage(relay, direct))
        assertFalse(DrawWebViewPolicy.samePage(relay, null))
        assertFalse(DrawWebViewPolicy.samePage(null, null))
    }
}
