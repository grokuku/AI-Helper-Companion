package com.aih.companion.feature.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** État PUR du canvas de dessin natif : tracé, piles undo/redo, bornes. */
class DrawCanvasStateTest {

    private fun ready(
        width: Int = 1000,
        height: Int = 800,
        background: String? = null,
    ): DrawCanvasState = reduceCanvas(
        DrawCanvasState(),
        DrawCanvasEvent.SessionReady(width, height, DrawResizeMode.CROP, emptyMap(), background),
    )

    // ── session ────────────────────────────────────────────────────────────

    @Test
    fun l_etat_initial_n_a_pas_de_canvas() {
        val state = DrawCanvasState()
        assertFalse(state.hasSize)
        assertFalse(state.canDraw)
        assertFalse(state.canUndo)
        assertFalse(state.canRedo)
        assertNull(state.outcome)
        assertEquals(DrawPanel.NONE, state.panel)
        assertEquals(DrawTool.PEN, state.tool)
        assertEquals(DrawInputMode.DRAW, state.inputMode)
        assertFalse("fond PLEIN par défaut (pas transparent)", state.transparent)
        assertEquals("fond par défaut : brun pastel clair", DrawCanvas.DEFAULT_PAPER_COLOR, state.paper)
    }

    @Test
    fun le_fond_par_defaut_est_un_brun_pastel_clair_et_le_damier_est_affiche_seulement() {
        // Fond par défaut : plein, brun pastel clair #E6D5BC (pas du blanc).
        assertEquals(0xFFE6D5BC.toInt(), DrawCanvas.DEFAULT_PAPER_COLOR)
        assertTrue(
            "le brun pastel est plus sombre que le blanc (pas de confusion avec un fond transparent)",
            (DrawCanvas.DEFAULT_PAPER_COLOR and 0x00FFFFFF) < 0x00FFFFFF,
        )
        // Damier de transparence : gris/blanc alternés, jamais exporté.
        assertEquals(0xFFFFFFFF.toInt(), DrawCanvas.CHECKER_LIGHT)
        assertTrue(DrawCanvas.CHECKER_DARK != DrawCanvas.CHECKER_LIGHT)
        val red = (DrawCanvas.CHECKER_DARK ushr 16) and 0xFF
        val green = (DrawCanvas.CHECKER_DARK ushr 8) and 0xFF
        val blue = DrawCanvas.CHECKER_DARK and 0xFF
        assertEquals("gris neutre", red, green)
        assertEquals("gris neutre", green, blue)
        assertTrue("un gris clair, ni blanc ni noir", red in 0x80..0xF0)

        // Le carreau suit la taille du canvas (et reste visible sur un petit).
        assertEquals(32, DrawCanvas.checkerCell(1024, 1024))
        assertEquals(64, DrawCanvas.checkerCell(2048, 2048))
        assertEquals(DrawCanvas.MIN_CHECKER_CELL, DrawCanvas.checkerCell(64, 64))
        assertEquals(DrawCanvas.MIN_CHECKER_CELL, DrawCanvas.checkerCell(0, 0))
    }

    @Test
    fun la_session_prete_fixe_le_canvas_et_annonce_la_cible() {
        val state = ready()
        assertEquals(1000, state.width)
        assertEquals(800, state.height)
        assertEquals(1000, state.targetWidth)
        assertEquals(800, state.targetHeight)
        assertEquals(DrawResizeMode.CROP, state.resizeMode)
        assertTrue(state.hasSize)
        assertTrue(state.canDraw)
        assertFalse(state.loading)
        val outcome = state.outcome
        assertTrue(outcome is DrawSessionOutcome.Ready)
        assertEquals(1000, (outcome as DrawSessionOutcome.Ready).width)
        assertFalse("aucune image de départ ⇒ canvas vierge", outcome.hasImage)
        assertNull(state.background)
    }

    @Test
    fun l_image_de_depart_est_posee_comme_fond_du_canvas() {
        val state = ready(background = DRAW_BACKGROUND_ID)
        assertEquals(DRAW_BACKGROUND_ID, state.background)
        assertTrue((state.outcome as DrawSessionOutcome.Ready).hasImage)
        assertTrue("le fond compte comme contenu à envoyer", state.hasContent)
    }

    @Test
    fun l_echec_de_session_est_transmis_a_l_ecran() {
        val state = reduceCanvas(
            reduceCanvas(DrawCanvasState(), DrawCanvasEvent.SessionStarted),
            DrawCanvasEvent.SessionFailed(DrawSessionOutcome.HttpError(410, "token_invalid")),
        )
        assertFalse(state.loading)
        val outcome = state.outcome
        assertTrue(outcome is DrawSessionOutcome.HttpError)
        assertEquals(410, (outcome as DrawSessionOutcome.HttpError).code)
        assertEquals("token_invalid", outcome.reason)
    }

    @Test
    fun ouverture_d_une_nouvelle_session_efface_le_dessin_precedent() {
        val drawn = reduceCanvas(
            reduceCanvas(ready(), DrawCanvasEvent.StrokeStart(DrawPoint(0.2f, 0.2f))),
            DrawCanvasEvent.ImageImported("img-1"),
        )
        val reopened = reduceCanvas(drawn, DrawCanvasEvent.SessionStarted)
        assertTrue(reopened.strokes.isEmpty())
        assertTrue(reopened.images.isEmpty())
        assertNull(reopened.background)
        assertFalse(reopened.hasSize)
        assertTrue(reopened.loading)
        assertEquals("les réglages d'outil survivent", drawn.brush, reopened.brush)
    }

    // ── tracé ──────────────────────────────────────────────────────────────

    @Test
    fun un_trait_accumule_ses_points_normalises() {
        var state = ready()
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.1f, 0.1f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeMove(DrawPoint(0.5f, 0.4f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeMove(DrawPoint(0.9f, 0.8f)))
        assertEquals(1, state.strokes.size)
        val stroke = state.strokes.first()
        assertEquals(3, stroke.points.size)
        assertEquals(DrawPoint(0.5f, 0.4f), stroke.points[1])
        assertEquals(DrawCanvas.DEFAULT_COLOR, stroke.color)
        assertEquals(DrawCanvas.DEFAULT_BRUSH, stroke.width, 0.0001f)
        assertFalse(stroke.eraser)
        assertTrue(state.hasContent)
    }

    @Test
    fun les_points_hors_canvas_sont_bornes_et_un_doigt_immobile_n_ajoute_rien() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.StrokeStart(DrawPoint(-2f, 3f)))
        assertEquals(DrawPoint(0f, 1f), state.strokes.first().points.first())

        state = reduceCanvas(state, DrawCanvasEvent.StrokeMove(DrawPoint(0f, 1f)))
        assertEquals("point identique ignoré", 1, state.strokes.first().points.size)

        state = reduceCanvas(state, DrawCanvasEvent.StrokeMove(DrawPoint(1.5f, -3f)))
        assertEquals(DrawPoint(1f, 0f), state.strokes.last().points.last())
        assertEquals(2, state.strokes.first().points.size)
    }

    @Test
    fun la_gomme_cree_un_trait_marque_comme_gomme() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.SelectTool(DrawTool.ERASER))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.3f, 0.3f)))
        assertTrue(state.strokes.last().eraser)
        assertEquals("seul le pinceau compte comme contenu visible", false, state.hasContent)

        // Choisir une couleur rebascule sur le pinceau (geste naturel).
        state = reduceCanvas(state, DrawCanvasEvent.SelectColor(0xFFE53935.toInt()))
        assertEquals(DrawTool.PEN, state.tool)
        assertEquals(0xFFE53935.toInt(), state.color)
    }

    @Test
    fun dessiner_est_impossible_sans_canvas_ou_pendant_un_envoi() {
        val noCanvas = reduceCanvas(DrawCanvasState(), DrawCanvasEvent.StrokeStart(DrawPoint(0.5f, 0.5f)))
        assertTrue(noCanvas.strokes.isEmpty())

        val sending = reduceCanvas(ready(), DrawCanvasEvent.SendStarted)
        val duringSend = reduceCanvas(sending, DrawCanvasEvent.StrokeStart(DrawPoint(0.5f, 0.5f)))
        assertTrue(duringSend.strokes.isEmpty())
    }

    @Test
    fun un_trait_est_plafonne_en_nombre_de_points() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.StrokeStart(DrawPoint(0f, 0f)))
        for (index in 1..(DrawCanvas.MAX_POINTS_PER_STROKE + 10)) {
            state = reduceCanvas(
                state,
                DrawCanvasEvent.StrokeMove(DrawPoint((index % 1000) / 1000f, (index % 500) / 500f)),
            )
        }
        assertEquals(DrawCanvas.MAX_POINTS_PER_STROKE, state.strokes.first().points.size)
    }

    // ── annuler / rétablir / effacer ────────────────────────────────────────

    @Test
    fun annuler_puis_retablir_parcours_les_coups() {
        var state = ready()
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.1f, 0.1f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeEnd)
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.2f, 0.2f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeEnd)
        assertEquals(2, state.strokes.size)
        assertTrue(state.canUndo)
        assertFalse(state.canRedo)

        state = reduceCanvas(state, DrawCanvasEvent.Undo)
        assertEquals(1, state.strokes.size)
        assertEquals(DrawPoint(0.1f, 0.1f), state.strokes.first().points.first())
        assertTrue(state.canRedo)

        state = reduceCanvas(state, DrawCanvasEvent.Undo)
        assertTrue(state.strokes.isEmpty())
        assertFalse("plus rien à annuler", state.canUndo)

        state = reduceCanvas(state, DrawCanvasEvent.Redo)
        assertEquals(1, state.strokes.size)
        assertEquals(DrawPoint(0.1f, 0.1f), state.strokes.first().points.first())
        state = reduceCanvas(state, DrawCanvasEvent.Redo)
        assertEquals(2, state.strokes.size)
        assertFalse(state.canRedo)

        // Rétablir sans pile ne change rien.
        assertEquals(state, reduceCanvas(state, DrawCanvasEvent.Redo))
    }

    @Test
    fun dessiner_apres_un_annuler_vide_la_pile_retablir() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.StrokeStart(DrawPoint(0.1f, 0.1f)))
        state = reduceCanvas(state, DrawCanvasEvent.Undo)
        assertTrue(state.canRedo)
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.4f, 0.4f)))
        assertFalse(state.canRedo)
    }

    @Test
    fun effacer_tout_est_annulable_et_sans_effet_sur_un_canvas_vide() {
        val empty = ready()
        assertEquals(empty, reduceCanvas(empty, DrawCanvasEvent.Clear))

        var state = reduceCanvas(empty, DrawCanvasEvent.StrokeStart(DrawPoint(0.3f, 0.3f)))
        state = reduceCanvas(state, DrawCanvasEvent.Clear)
        assertTrue(state.strokes.isEmpty())
        assertTrue(state.canUndo)

        state = reduceCanvas(state, DrawCanvasEvent.Undo)
        assertEquals("effacer tout se rattrape", 1, state.strokes.size)
    }

    @Test
    fun la_pile_annuler_est_plafonnee() {
        var state = ready()
        repeat(DrawCanvas.HISTORY_MAX + 5) { index ->
            state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(index / 100f, 0.5f)))
            state = reduceCanvas(state, DrawCanvasEvent.StrokeEnd)
        }
        assertEquals(DrawCanvas.HISTORY_MAX, state.past.size)
        assertTrue(state.strokes.size > DrawCanvas.HISTORY_MAX)
    }

    // ── style, vue, panneaux ────────────────────────────────────────────────

    @Test
    fun l_epaisseur_et_le_zoom_sont_bornes() {
        assertEquals(DrawCanvas.MIN_BRUSH, reduceCanvas(ready(), DrawCanvasEvent.SetBrush(0f)).brush, 0.0001f)
        assertEquals(DrawCanvas.MAX_BRUSH, reduceCanvas(ready(), DrawCanvasEvent.SetBrush(9f)).brush, 0.0001f)

        val zoomed = reduceCanvas(ready(), DrawCanvasEvent.SetView(99f, 10f, 20f))
        assertEquals(DrawCanvasGeometry.ZOOM_MAX, zoomed.zoom, 0.0001f)
        val out = reduceCanvas(ready(), DrawCanvasEvent.SetView(0.1f, 0f, 0f))
        assertEquals(DrawCanvasGeometry.ZOOM_MIN, out.zoom, 0.0001f)

        val reset = reduceCanvas(zoomed, DrawCanvasEvent.ResetView)
        assertEquals(1f, reset.zoom, 0.0001f)
        assertEquals(0f, reset.panX, 0.0001f)
        assertEquals(0f, reset.panY, 0.0001f)
    }

    @Test
    fun changer_de_resolution_borne_la_taille_et_recentre_la_vue() {
        val zoomed = reduceCanvas(ready(), DrawCanvasEvent.SetView(3f, -40f, -60f))
        val resized = reduceCanvas(zoomed, DrawCanvasEvent.SetCanvasSize(4096, 1024))
        assertEquals(4096, resized.width)
        assertEquals(1024, resized.height)
        assertEquals("nouvelle résolution ⇒ vue remise à zéro", 1f, resized.zoom, 0.0001f)
        assertEquals(0f, resized.panX, 0.0001f)
        assertEquals("la cible du pack ne bouge pas", 1000, resized.targetWidth)

        val tooSmall = reduceCanvas(ready(), DrawCanvasEvent.SetCanvasSize(1, 99999))
        assertEquals(DrawCanvas.MIN_SIDE, tooSmall.width)
        assertEquals(DrawCanvas.MAX_SIDE, tooSmall.height)
    }

    @Test
    fun les_overlays_d_options_sont_fermes_par_defaut_et_basculent_un_par_un() {
        var state = ready()
        assertEquals(DrawPanel.NONE, state.panel)
        state = reduceCanvas(state, DrawCanvasEvent.TogglePanel(DrawPanel.TOOL))
        assertEquals(DrawPanel.TOOL, state.panel)
        state = reduceCanvas(state, DrawCanvasEvent.TogglePanel(DrawPanel.BRUSH))
        assertEquals("un seul overlay ouvert à la fois", DrawPanel.BRUSH, state.panel)
        state = reduceCanvas(state, DrawCanvasEvent.TogglePanel(DrawPanel.COLOR))
        assertEquals(DrawPanel.COLOR, state.panel)
        state = reduceCanvas(state, DrawCanvasEvent.TogglePanel(DrawPanel.SIZE))
        assertEquals(DrawPanel.SIZE, state.panel)
        state = reduceCanvas(state, DrawCanvasEvent.TogglePanel(DrawPanel.SIZE))
        assertEquals("le même overlay referme", DrawPanel.NONE, state.panel)
        // « Fermer » (NONE) sur un état déjà fermé ne rouvre rien.
        assertEquals(DrawPanel.NONE, reduceCanvas(state, DrawCanvasEvent.TogglePanel(DrawPanel.NONE)).panel)
    }

    @Test
    fun choisir_un_outil_ou_une_taille_referme_son_overlay() {
        // Overlay « outil » : le choix de la main / du crayon / de la gomme le referme.
        val opened = reduceCanvas(ready(), DrawCanvasEvent.TogglePanel(DrawPanel.TOOL))
        val eraser = reduceCanvas(opened, DrawCanvasEvent.SelectTool(DrawTool.ERASER))
        assertEquals(DrawTool.ERASER, eraser.tool)
        assertEquals(DrawPanel.NONE, eraser.panel)

        val hand = reduceCanvas(opened, DrawCanvasEvent.SelectTool(DrawTool.HAND))
        assertEquals(DrawTool.HAND, hand.tool)
        assertEquals(DrawPanel.NONE, hand.panel)
        assertEquals("la main est le mode Déplacer", DrawInputMode.PAN, hand.inputMode)

        // Overlay « résolution » : choisir une taille ou pivoter le referme.
        val size = reduceCanvas(ready(), DrawCanvasEvent.TogglePanel(DrawPanel.SIZE))
        assertEquals(DrawPanel.NONE, reduceCanvas(size, DrawCanvasEvent.SetCanvasSize(500, 400)).panel)
        assertEquals(DrawPanel.NONE, reduceCanvas(size, DrawCanvasEvent.SwapOrientation).panel)

        // La fenêtre « couleur » reste ouverte le temps de régler trait ET fond.
        val color = reduceCanvas(ready(), DrawCanvasEvent.TogglePanel(DrawPanel.COLOR))
        assertEquals(DrawPanel.COLOR, reduceCanvas(color, DrawCanvasEvent.SelectColor(0xFFE53935.toInt())).panel)
        assertEquals(DrawPanel.COLOR, reduceCanvas(color, DrawCanvasEvent.SetPaper(0xFFFFFFFF.toInt())).panel)
        assertEquals(DrawPanel.COLOR, reduceCanvas(color, DrawCanvasEvent.SetTransparent(true)).panel)
    }

    @Test
    fun le_mode_bascule_entre_dessin_et_deplacement() {
        val pan = reduceCanvas(ready(), DrawCanvasEvent.SetInputMode(DrawInputMode.PAN))
        assertEquals(DrawInputMode.PAN, pan.inputMode)
        assertEquals("Déplacer", pan.inputMode.label)
        assertEquals(DrawTool.HAND, pan.tool)

        val draw = reduceCanvas(pan, DrawCanvasEvent.SetInputMode(DrawInputMode.DRAW))
        assertEquals(DrawInputMode.DRAW, draw.inputMode)
        assertEquals(DrawTool.PEN, draw.tool)
    }

    @Test
    fun la_couleur_de_fond_est_reglee_et_devient_toujours_opaque() {
        val state = reduceCanvas(ready(), DrawCanvasEvent.SetPaper(0x80123456.toInt()))
        assertEquals("le fond est toujours opaque", 0xFF123456.toInt(), state.paper)
        assertEquals("le fond n'est pas la couleur du trait", DrawCanvas.DEFAULT_COLOR, state.color)
        // La palette des fonds propose le brun pastel par défaut en tête.
        assertEquals(DrawCanvas.DEFAULT_PAPER_COLOR, DrawCanvas.PAPER_PALETTE.first())
    }

    @Test
    fun le_fond_et_l_outil_survivent_a_l_ouverture_d_une_nouvelle_session() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.SetPaper(0xFFFFFFFF.toInt()))
        state = reduceCanvas(state, DrawCanvasEvent.SetTransparent(true))
        state = reduceCanvas(state, DrawCanvasEvent.SelectTool(DrawTool.ERASER))
        val reopened = reduceCanvas(state, DrawCanvasEvent.SessionStarted)
        assertEquals(0xFFFFFFFF.toInt(), reopened.paper)
        assertTrue(reopened.transparent)
        assertEquals(DrawTool.ERASER, reopened.tool)
    }

    @Test
    fun l_orientation_pivote_le_canvas_et_recentre_la_vue() {
        val zoomed = reduceCanvas(ready(width = 1000, height = 800), DrawCanvasEvent.SetView(3f, -40f, -60f))
        val swapped = reduceCanvas(zoomed, DrawCanvasEvent.SwapOrientation)
        assertEquals(800, swapped.width)
        assertEquals(1000, swapped.height)
        assertEquals("orientation ⇒ vue remise à zéro", 1f, swapped.zoom, 0.0001f)
        assertEquals(0f, swapped.panX, 0.0001f)
        assertEquals("la cible du pack ne bouge pas", 1000, swapped.targetWidth)
    }

    @Test
    fun importer_une_image_l_ajoute_une_seule_fois() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.ImageImported("img-1"))
        state = reduceCanvas(state, DrawCanvasEvent.ImageImported("img-1"))
        state = reduceCanvas(state, DrawCanvasEvent.ImageImported("   "))
        assertEquals(listOf("img-1"), state.images)
        assertTrue(state.hasContent)
    }

    // ── envoi ───────────────────────────────────────────────────────────────

    @Test
    fun un_envoi_reussi_laisse_un_message_discret_et_on_peut_continuer() {
        var state = reduceCanvas(
            reduceCanvas(ready(), DrawCanvasEvent.StrokeStart(DrawPoint(0.1f, 0.1f))),
            DrawCanvasEvent.SendStarted,
        )
        assertTrue(state.sending)
        assertFalse(state.canDraw)

        state = reduceCanvas(state, DrawCanvasEvent.SendSucceeded)
        assertFalse(state.sending)
        assertEquals(DRAW_SENT_NOTICE, state.notice)
        assertNull(state.message)
        assertTrue("on reste sur le canvas : on peut redessiner", state.canDraw)
        assertTrue(state.hasContent)

        // Le trait suivant efface le message discret.
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.5f, 0.5f)))
        assertNull(state.notice)
        assertEquals(2, state.strokes.size)
    }

    @Test
    fun un_envoi_refuse_pour_session_expiree_bloque_le_dessin() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.SendStarted)
        state = reduceCanvas(state, DrawCanvasEvent.SendFailed("session expirée (410)", expired = true))
        assertFalse(state.sending)
        assertEquals("session expirée (410)", state.message)
        assertTrue(state.expired)
        assertFalse(state.canDraw)
        assertTrue(reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.1f, 0.1f))).strokes.isEmpty())
    }

    @Test
    fun un_envoi_refuse_pour_une_autre_cause_laisse_le_canvas_utilisable() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.SendStarted)
        state = reduceCanvas(state, DrawCanvasEvent.SendFailed("réseau coupé"))
        assertFalse(state.expired)
        assertTrue(state.canDraw)
        assertNotNull(state.message)
    }

    // ── tailles proposées ───────────────────────────────────────────────────

    @Test
    fun les_tailles_proposees_sont_paires_bornees_et_dans_le_budget_memoire() {
        val options = canvasSizeOptions(1000, 800)
        assertEquals(DRAW_SIZE_PERCENTS.size, options.size)
        assertEquals(DrawCanvasSizeOption(50, 500, 400), options.first())
        val full = options.first { it.percent == 100 }
        assertEquals(1000, full.width)
        assertEquals(800, full.height)
        for (option in options) {
            assertEquals("côté pair", 0, option.width % 2)
            assertEquals("côté pair", 0, option.height % 2)
            assertTrue(option.width >= DrawCanvas.MIN_SIDE)
            assertTrue(option.width.toLong() * option.height <= DrawCanvas.MAX_PIXELS)
        }
    }

    @Test
    fun les_tailles_proposees_sont_vides_sans_cible_et_filtrees_par_le_budget() {
        assertTrue(canvasSizeOptions(0, 0).isEmpty())
        // Cible énorme : le 200 % dépasse le budget mémoire et disparaît.
        val big = canvasSizeOptions(4096, 4096)
        assertTrue(big.all { it.width.toLong() * it.height <= DrawCanvas.MAX_PIXELS })
        assertTrue("le 200 % (8192²) est écarté", big.none { it.percent == 200 })
    }
}
