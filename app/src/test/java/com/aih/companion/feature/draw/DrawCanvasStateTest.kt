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
        resolution: DrawResolutionSettings = DrawResolutionSettings(),
    ): DrawCanvasState = reduceCanvas(
        DrawCanvasState(),
        DrawCanvasEvent.SessionReady(width, height, DrawResizeMode.CROP, resolution, background),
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
    fun effacer_tout_vide_tout_et_n_est_pas_annulable() {
        val empty = ready()
        assertEquals("rien à effacer : aucun changement", empty, reduceCanvas(empty, DrawCanvasEvent.Clear))

        var state = reduceCanvas(empty, DrawCanvasEvent.StrokeStart(DrawPoint(0.3f, 0.3f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeEnd)
        state = reduceCanvas(state, DrawCanvasEvent.Clear)
        assertTrue(state.strokes.isEmpty())
        assertFalse("effacer tout ne se rattrape pas", state.canUndo)
        assertFalse(state.canRedo)
        assertEquals("annuler ne ramène rien", state, reduceCanvas(state, DrawCanvasEvent.Undo))
        assertTrue("un canvas vidé reste envoyable", state.hasContent)
        assertEquals("effacer deux fois ne change rien", state, reduceCanvas(state, DrawCanvasEvent.Clear))
    }

    @Test
    fun effacer_tout_retire_l_image_de_depart_les_images_et_l_historique() {
        // Session avec image de départ (image courante de la node) + image importée.
        var state = ready(background = DRAW_BACKGROUND_ID)
        state = reduceCanvas(state, DrawCanvasEvent.SetPaper(0xFFE3E7EB.toInt()))
        state = reduceCanvas(state, DrawCanvasEvent.SetTransparent(true))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.1f, 0.1f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeEnd)
        state = reduceCanvas(state, DrawCanvasEvent.ImageImported("img-1"))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.7f, 0.7f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeEnd)
        assertTrue(state.canUndo)

        state = reduceCanvas(state, DrawCanvasEvent.Clear)

        assertTrue("aucun trait", state.strokes.isEmpty())
        assertNull("aucune image de départ", state.background)
        assertTrue("aucune image importée", state.images.isEmpty())
        assertTrue("pile annuler vidée", state.past.isEmpty())
        assertTrue("pile rétablir vidée", state.future.isEmpty())
        assertFalse(state.canUndo)
        assertFalse(state.canRedo)
        // Le fond courant (papier + transparence) et la cible ne bougent pas.
        assertEquals(0xFFE3E7EB.toInt(), state.paper)
        assertTrue(state.transparent)
        assertTrue(state.hasSize)
        assertTrue(state.canDraw)
        assertEquals(1000, state.width)
        assertEquals(1000, state.targetWidth)

        // Annuler / rétablir ne ramènent NI la seed NI les images.
        val undone = reduceCanvas(state, DrawCanvasEvent.Undo)
        assertEquals(state, undone)
        assertEquals(state, reduceCanvas(state, DrawCanvasEvent.Redo))
    }

    @Test
    fun apres_effacer_tout_on_dessine_immediatement_et_la_resolution_ne_ramene_pas_la_seed() {
        var state = reduceCanvas(ready(background = DRAW_BACKGROUND_ID), DrawCanvasEvent.Clear)
        assertTrue(state.canDraw)

        // On redessine tout de suite : le trait est posé sur un canvas sans seed.
        state = reduceCanvas(state, DrawCanvasEvent.StrokeStart(DrawPoint(0.4f, 0.4f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeMove(DrawPoint(0.5f, 0.5f)))
        state = reduceCanvas(state, DrawCanvasEvent.StrokeEnd)
        assertEquals(1, state.strokes.size)
        assertNull(state.background)
        assertTrue(state.canUndo)

        // Un changement de résolution redimensionne le canvas sans réintroduire l'image.
        state = reduceCanvas(state, DrawCanvasEvent.TargetResolved(1200, 900))
        assertEquals(1200, state.width)
        assertEquals(1200, state.targetWidth)
        assertNull("la seed ne revient pas avec la nouvelle cible", state.background)
        assertEquals(1, state.strokes.size)
    }

    @Test
    fun une_nouvelle_session_remet_a_zero_le_drapeau_efface() {
        val cleared = reduceCanvas(ready(background = DRAW_BACKGROUND_ID), DrawCanvasEvent.Clear)
        assertTrue(cleared.hasContent)
        val reopened = reduceCanvas(cleared, DrawCanvasEvent.SessionReady(1000, 800))
        assertFalse("nouvelle session sans image : rien à envoyer", reopened.hasContent)
        assertNull(reopened.background)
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
        val resolved = reduceCanvas(zoomed, DrawCanvasEvent.TargetResolved(1024, 1024))
        assertEquals(1024, resolved.width)
        assertEquals(1024, resolved.height)
        assertEquals("la cible du pack suit", 1024, resolved.targetWidth)
        assertEquals(1024, resolved.targetHeight)
        assertEquals("nouvelle résolution ⇒ vue remise à zéro", 1f, resolved.zoom, 0.0001f)
        assertEquals(0f, resolved.panX, 0.0001f)
        assertEquals(0f, resolved.panY, 0.0001f)
        assertFalse("le calcul est terminé", resolved.sizeLoading)
        assertNull(resolved.sizeError)
    }

    @Test
    fun une_cible_demesuree_est_reduite_au_budget_memoire_du_canvas() {
        // 8192 × 8192 (64 Mpx, mode Megapixels) dépasse le budget d'un canvas :
        // le CANVAS est réduit proportionnellement, la CIBLE reste celle du pack
        // (le pack reconvertit le PNG à l'envoi).
        val state = reduceCanvas(ready(), DrawCanvasEvent.TargetResolved(8192, 8192))
        assertEquals("la cible du pack est conservée telle quelle", 8192, state.targetWidth)
        assertTrue(
            "le canvas tient dans le budget mémoire",
            state.width.toLong() * state.height <= DrawCanvas.MAX_PIXELS,
        )
        assertEquals("le canvas reste carré", state.width, state.height)
        assertEquals("côté pair", 0, state.width % 2)
        assertEquals(4000, state.width)
    }

    @Test
    fun la_taille_du_canvas_suit_la_cible_avec_des_cotes_pairs_bornes() {
        assertEquals(896 to 1152, DrawCanvas.canvasSizeFor(896, 1152))
        assertEquals(1024 to 1024, DrawCanvas.canvasSizeFor(1024, 1024))
        // Cible inconnue : aucun canvas.
        assertEquals(0 to 0, DrawCanvas.canvasSizeFor(0, 0))
        assertEquals(0 to 0, DrawCanvas.canvasSizeFor(-5, 100))
        // Côté impair : arrondi au pair le plus proche (les codecs préfèrent).
        assertEquals(896 to 1152, DrawCanvas.canvasSizeFor(895, 1151))
        // Cible démesurée : jamais au-delà du budget ni des bornes du pack.
        val huge = DrawCanvas.canvasSizeFor(16384, 16384)
        assertTrue(huge.first.toLong() * huge.second <= DrawCanvas.MAX_PIXELS)
        assertTrue(huge.first in DrawCanvas.MIN_SIDE..DrawCanvas.MAX_SIDE)
        assertEquals(0, huge.first % 2)
        assertEquals(0, huge.second % 2)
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

        // Overlay « résolution » : il reste OUVERT pendant les réglages (on veut
        // voir la cible se recalculer), et se referme par un appui à côté.
        val size = reduceCanvas(ready(), DrawCanvasEvent.TogglePanel(DrawPanel.SIZE))
        assertEquals(DrawPanel.SIZE, reduceCanvas(size, DrawCanvasEvent.SetModel("FLUX")).panel)
        assertEquals(DrawPanel.SIZE, reduceCanvas(size, DrawCanvasEvent.SetAspectRatio("1:1")).panel)
        assertEquals(DrawPanel.SIZE, reduceCanvas(size, DrawCanvasEvent.SetOrientation(DrawOrientation.LANDSCAPE)).panel)
        assertEquals(DrawPanel.NONE, reduceCanvas(size, DrawCanvasEvent.TogglePanel(DrawPanel.SIZE)).panel)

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
        val swapped = reduceCanvas(zoomed, DrawCanvasEvent.SetOrientation(DrawOrientation.LANDSCAPE))
        assertEquals("le canvas pivote", 800, swapped.width)
        assertEquals(1000, swapped.height)
        assertEquals("orientation ⇒ vue remise à zéro", 1f, swapped.zoom, 0.0001f)
        assertEquals(0f, swapped.panX, 0.0001f)
        assertEquals(DrawOrientation.LANDSCAPE, swapped.resolution.orientation)
        assertTrue("le widget orientation de la node passe à true", swapped.resolution.toSettings()["orientation"] == "true")
        // La cible exacte arrive ensuite du pack (…/node-image/size).
        val resolved = reduceCanvas(swapped, DrawCanvasEvent.TargetResolved(1152, 896))
        assertEquals(1152, resolved.width)
        assertEquals(896, resolved.height)
        // Rechoisir la même orientation ne change rien.
        assertEquals(swapped, reduceCanvas(swapped, DrawCanvasEvent.SetOrientation(DrawOrientation.LANDSCAPE)))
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

    // ── réglages de résolution (Resolution Preset v2 de la node) ───────────

    @Test
    fun les_six_reglages_de_la_node_sont_dans_l_etat_avec_les_defauts_du_pack() {
        val resolution = DrawCanvasState().resolution
        assertEquals("SDXL", resolution.modelType)
        assertFalse(resolution.useHd)
        assertEquals(2.5f, resolution.megapixels, 0.0001f)
        assertEquals(16, resolution.multipleOf)
        assertEquals("3:4", resolution.aspectRatio)
        assertEquals(DrawOrientation.PORTRAIT, resolution.orientation)
        assertFalse("hors mode Megapixels", resolution.isMegapixels)

        // Listes EXACTES de la node (aih/node_image.py + holaf_resolution_preset_v2.py).
        assertEquals(
            listOf("SD1.5", "SDXL", "FLUX", "Z-Image", "Ideogram4", "Krea2 Turbo", "Nucleus-Image", "Qwen", "Megapixels"),
            DrawResolutionOptions.MODELS,
        )
        assertEquals(listOf(8, 16, 32, 64), DrawResolutionOptions.MULTIPLES)
        assertEquals("cinq ratios, sans Random", listOf("9:16", "2:3", "3:4", "4:5", "1:1"), DrawResolutionOptions.ASPECT_RATIOS)
        assertEquals(0.25f, DrawResolutionOptions.MIN_MEGAPIXELS, 0.0001f)
        assertEquals(64f, DrawResolutionOptions.MAX_MEGAPIXELS, 0.0001f)
    }

    @Test
    fun chaque_reglage_se_choisit_et_les_valeurs_hors_liste_retombent_sur_le_defaut() {
        var state = ready()
        state = reduceCanvas(state, DrawCanvasEvent.SetModel("FLUX"))
        assertEquals("FLUX", state.resolution.modelType)
        assertTrue("FLUX a une variante HD", state.resolution.hdAvailable)

        state = reduceCanvas(state, DrawCanvasEvent.SetHd(true))
        assertTrue(state.resolution.useHd)
        assertEquals("true", state.resolution.toSettings()["use_hd"])

        state = reduceCanvas(state, DrawCanvasEvent.SetModel("Megapixels"))
        assertTrue(state.resolution.isMegapixels)
        assertFalse("en mode Megapixels, use_hd est ignoré comme sur la node", state.resolution.hdAvailable)

        state = reduceCanvas(state, DrawCanvasEvent.SetMegapixels(8f))
        assertEquals(8f, state.resolution.megapixels, 0.0001f)
        state = reduceCanvas(state, DrawCanvasEvent.SetMegapixels(999f))
        assertEquals("budget borné à 64 Mpx", 64f, state.resolution.megapixels, 0.0001f)
        state = reduceCanvas(state, DrawCanvasEvent.SetMegapixels(0.01f))
        assertEquals("budget plancher 0,25 Mpx", 0.25f, state.resolution.megapixels, 0.0001f)

        state = reduceCanvas(state, DrawCanvasEvent.SetMultipleOf(64))
        assertEquals(64, state.resolution.multipleOf)
        state = reduceCanvas(state, DrawCanvasEvent.SetMultipleOf(7))
        assertEquals("multiple hors liste ⇒ défaut 16", 16, state.resolution.multipleOf)

        state = reduceCanvas(state, DrawCanvasEvent.SetAspectRatio("9:16"))
        assertEquals("9:16", state.resolution.aspectRatio)
        state = reduceCanvas(state, DrawCanvasEvent.SetAspectRatio("Random"))
        assertEquals("Random n'existe pas sur la node canvas ⇒ défaut", "3:4", state.resolution.aspectRatio)

        state = reduceCanvas(state, DrawCanvasEvent.SetModel("PasUnModele"))
        assertEquals("modèle inconnu ⇒ défaut SDXL", "SDXL", state.resolution.modelType)
    }

    @Test
    fun les_reglages_se_serialisent_comme_le_pack_les_attend() {
        val resolution = DrawResolutionSettings(
            modelType = "Megapixels",
            useHd = true,
            megapixels = 16f,
            multipleOf = 32,
            aspectRatio = "9:16",
            orientation = DrawOrientation.LANDSCAPE,
        )
        assertEquals(
            linkedMapOf(
                "model_type" to "Megapixels",
                "use_hd" to "true",
                "megapixels" to "16",
                "multiple_of" to "32",
                "aspect_ratio" to "9:16",
                "orientation" to "true",
            ),
            resolution.toSettings(),
        )
        assertEquals("2.5", DrawResolutionOptions.formatMegapixels(2.5f))
        assertEquals("0.25", DrawResolutionOptions.formatMegapixels(0.25f))
        assertEquals("2.5", DrawResolutionOptions.megapixelsLabel(2.5f).replace(',', '.'))
    }

    @Test
    fun les_reglages_d_une_session_sont_relus_et_les_absents_retombent_sur_les_defauts() {
        val resolution = DrawResolutionSettings.fromSettings(
            mapOf(
                "model_type" to "Megapixels",
                "use_hd" to "true",
                "megapixels" to "1.0",
                "multiple_of" to "64",
                "aspect_ratio" to "1:1",
                "orientation" to "false",
            )
        )
        assertEquals("Megapixels", resolution.modelType)
        assertTrue(resolution.useHd)
        assertEquals(1f, resolution.megapixels, 0.0001f)
        assertEquals(64, resolution.multipleOf)
        assertEquals("1:1", resolution.aspectRatio)
        assertEquals(DrawOrientation.PORTRAIT, resolution.orientation)

        assertEquals(DrawResolutionSettings(), DrawResolutionSettings.fromSettings(emptyMap()))
        assertEquals(DrawResolutionSettings(), DrawResolutionSettings.fromSettings(mapOf("model_type" to "")))
        assertEquals(
            DrawOrientation.LANDSCAPE,
            DrawResolutionSettings.fromSettings(mapOf("orientation" to "1")).orientation,
        )
        assertEquals(
            "une valeur illisible ne casse rien",
            DrawResolutionOptions.DEFAULT_MEGAPIXELS,
            DrawResolutionSettings.fromSettings(mapOf("megapixels" to "beaucoup")).megapixels,
            0.0001f,
        )
    }

    @Test
    fun le_calcul_de_cible_est_annonce_puis_rendu_ou_signale() {
        var state = reduceCanvas(ready(), DrawCanvasEvent.SizeRequested)
        assertTrue(state.sizeLoading)
        assertEquals("Cible : calcul…", state.targetLabel)
        assertNull(state.sizeError)

        state = reduceCanvas(state, DrawCanvasEvent.TargetResolved(1152, 896))
        assertFalse(state.sizeLoading)
        assertEquals("Cible : 1152 × 896", state.targetLabel)
        assertEquals("Canvas : 1152 × 896", state.canvasLabel)

        state = reduceCanvas(state, DrawCanvasEvent.TargetFailed("serveur muet"))
        assertFalse(state.sizeLoading)
        assertEquals("serveur muet", state.sizeError)
        assertEquals(
            "la cible précédente est conservée",
            "Cible : 1152 × 896",
            state.targetLabel,
        )
    }
}
