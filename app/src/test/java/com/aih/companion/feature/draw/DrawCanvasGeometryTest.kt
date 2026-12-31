package com.aih.companion.feature.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Géométrie du canvas : ajustement au viewport, conversion écran ↔ canvas
 * normalisé et zoom autour du point touché (le tracé doit tomber au bon endroit
 * même zoomé).
 */
class DrawCanvasGeometryTest {

    private val viewport = 1000f

    @Test
    fun a_zoom_1_le_canvas_est_centre_et_entier_dans_le_viewport() {
        // Canvas carré 500×500 dans un viewport 1000×1000 → échelle 2, origine 0.
        val fit = DrawCanvasGeometry.fit(viewport, viewport, 500, 500, DrawView())
        assertEquals(2f, fit.scale, 0.0001f)
        assertEquals(0f, fit.offsetX, 0.0001f)
        assertEquals(0f, fit.offsetY, 0.0001f)
        assertEquals(1000f, fit.screenWidth(500), 0.0001f)

        // Canvas large dans un viewport carré : bandes vides en haut et en bas.
        val wide = DrawCanvasGeometry.fit(viewport, viewport, 1000, 500, DrawView())
        assertEquals(1f, wide.scale, 0.0001f)
        assertEquals(0f, wide.offsetX, 0.0001f)
        assertEquals(250f, wide.offsetY, 0.0001f)
        assertTrue("le canvas ne déborde pas", wide.offsetY + wide.screenHeight(500) <= viewport)
    }

    @Test
    fun le_centre_de_l_ecran_correspond_au_centre_du_canvas() {
        val fit = DrawCanvasGeometry.fit(viewport, viewport, 500, 500, DrawView())
        val point = DrawCanvasGeometry.toNormalized(500f, 500f, fit, 500, 500)
        assertEquals(0.5f, point.x, 0.0001f)
        assertEquals(0.5f, point.y, 0.0001f)
    }

    @Test
    fun la_conversion_ecran_vers_canvas_est_l_inverse_de_l_affichage() {
        val fit = DrawCanvasGeometry.fit(1000f, 600f, 800, 400, DrawView(zoom = 2f, panX = -30f, panY = -20f))
        for (normalized in listOf(DrawPoint(0f, 0f), DrawPoint(0.25f, 0.75f), DrawPoint(1f, 1f))) {
            val screen = DrawCanvasGeometry.toScreen(normalized, fit, 800, 400)
            val back = DrawCanvasGeometry.toNormalized(screen.x, screen.y, fit, 800, 400)
            assertEquals(normalized.x, back.x, 0.001f)
            assertEquals(normalized.y, back.y, 0.001f)
        }
    }

    @Test
    fun les_points_hors_canvas_sont_bornes_et_reperes_par_is_inside() {
        val fit = DrawCanvasGeometry.fit(viewport, viewport, 1000, 500, DrawView())
        // Le canvas occupe y ∈ [250, 750] : au-dessus, ce n'est plus le canvas.
        assertTrue(DrawCanvasGeometry.isInside(500f, 500f, fit, 1000, 500))
        assertFalse(DrawCanvasGeometry.isInside(500f, 100f, fit, 1000, 500))
        val clamped = DrawCanvasGeometry.toNormalized(500f, 100f, fit, 1000, 500)
        assertEquals(0f, clamped.y, 0.0001f)
        assertEquals(0.5f, clamped.x, 0.0001f)
    }

    @Test
    fun zoomer_agrandit_autour_du_point_touche() {
        val before = DrawCanvasGeometry.fit(viewport, viewport, 1000, 1000, DrawView())
        val focal = DrawPoint(500f, 500f)
        val normalizedBefore = DrawCanvasGeometry.toNormalized(focal.x, focal.y, before, 1000, 1000)

        val zoomed = DrawCanvasGeometry.transform(
            viewportW = viewport,
            viewportH = viewport,
            canvasW = 1000,
            canvasH = 1000,
            view = DrawView(),
            centroidX = focal.x,
            centroidY = focal.y,
            zoomFactor = 2f,
            panDx = 0f,
            panDy = 0f,
        )
        assertEquals(2f, zoomed.zoom, 0.0001f)

        val after = DrawCanvasGeometry.fit(
            viewport, viewport, 1000, 1000, DrawView(zoomed.zoom, zoomed.panX, zoomed.panY),
        )
        assertEquals("échelle doublée", 2f, after.scale, 0.0001f)
        val screenAfter = DrawCanvasGeometry.toScreen(normalizedBefore, after, 1000, 1000)
        assertEquals("le point sous le doigt n'a pas bougé", focal.x, screenAfter.x, 0.01f)
        assertEquals(focal.y, screenAfter.y, 0.01f)
    }

    @Test
    fun le_zoom_est_borne_et_la_vue_ne_peut_pas_laisser_de_vide() {
        val maxZoom = DrawCanvasGeometry.transform(
            viewport, viewport, 1000, 1000, DrawView(zoom = 7f), 500f, 500f, 4f, 0f, 0f,
        )
        assertEquals(DrawCanvasGeometry.ZOOM_MAX, maxZoom.zoom, 0.0001f)

        val noZoomOut = DrawCanvasGeometry.transform(
            viewport, viewport, 1000, 1000, DrawView(zoom = 1f), 500f, 500f, 0.5f, 0f, 0f,
        )
        assertEquals("on ne dézoome pas sous 1", DrawCanvasGeometry.ZOOM_MIN, noZoomOut.zoom, 0.0001f)
        assertEquals(0f, noZoomOut.panX, 0.0001f)

        // Glissement à zoom 2 : la vue reste bornée (pas de bande vide).
        val panned = DrawCanvasGeometry.transform(
            viewport, viewport, 1000, 1000, DrawView(zoom = 2f, panX = -500f, panY = -500f), 500f, 500f, 1f, 900f, 900f,
        )
        assertEquals("glisser ne change pas le zoom", 2f, panned.zoom, 0.0001f)
        assertEquals(0f, panned.panX, 0.0001f)
        assertEquals(0f, panned.panY, 0.0001f)

        // À zoom 1, glisser ne déplace rien : le canvas reste centré.
        val atOne = DrawCanvasGeometry.clampPan(viewport, viewport, 500, 500, 1f, 120f, -80f)
        assertEquals(0f, atOne.x, 0.0001f)
        assertEquals(0f, atOne.y, 0.0001f)
    }

    @Test
    fun le_double_tap_bascule_entre_image_entiere_et_zoom_100_ancre_sur_le_point() {
        // Canvas 1000×1000 dans un viewport 500×500 : le fit est à l'échelle 0,5,
        // donc le « 100 % » (1 px canvas = 1 px écran) vaut un zoom ×2.
        val atFit = DrawView()
        assertTrue(DrawCanvasGeometry.isFit(atFit))
        assertEquals(2f, DrawCanvasGeometry.tapZoom(500f, 500f, 1000, 1000), 0.0001f)

        val anchor = DrawPoint(400f, 300f)
        val before = DrawCanvasGeometry.fit(500f, 500f, 1000, 1000, atFit)
        val tapped = DrawCanvasGeometry.toNormalized(anchor.x, anchor.y, before, 1000, 1000)

        val zoomed = DrawCanvasGeometry.toggleZoom(500f, 500f, 1000, 1000, atFit, anchor.x, anchor.y)
        assertEquals("zoom 100 %", 2f, zoomed.zoom, 0.0001f)
        assertFalse(DrawCanvasGeometry.isFit(zoomed))

        val after = DrawCanvasGeometry.fit(
            500f, 500f, 1000, 1000, DrawView(zoomed.zoom, zoomed.panX, zoomed.panY),
        )
        val screenAfter = DrawCanvasGeometry.toScreen(tapped, after, 1000, 1000)
        assertEquals("le point double-cliqué reste sous le doigt", anchor.x, screenAfter.x, 0.01f)
        assertEquals(anchor.y, screenAfter.y, 0.01f)

        // Second double-tap : retour à l'image entière, recentrée.
        val back = DrawCanvasGeometry.toggleZoom(
            500f, 500f, 1000, 1000, DrawView(zoomed.zoom, zoomed.panX, zoomed.panY), anchor.x, anchor.y,
        )
        assertEquals(1f, back.zoom, 0.0001f)
        assertEquals(0f, back.panX, 0.0001f)
        assertEquals(0f, back.panY, 0.0001f)
        assertTrue(DrawCanvasGeometry.isFit(back))
    }

    @Test
    fun le_zoom_100_d_un_grand_canvas_est_le_vrai_1_pour_1() {
        // Canvas 4000×4000 dans un viewport 1000×1000 : le fit est à 0,25, donc
        // le 100 % (1:1) vaut un zoom ×4 — pas besoin du repli ×2.
        assertEquals(4f, DrawCanvasGeometry.tapZoom(1000f, 1000f, 4000, 4000), 0.0001f)
        // Inversement, un canvas déjà plus petit que l'écran (fit > 1:1) : le 100 %
        // littéral tomberait sous ZOOM_MIN → repli ×2 pour que le geste agisse.
        assertEquals(2f, DrawCanvasGeometry.tapZoom(1000f, 1000f, 400, 400), 0.0001f)
        // Viewport inconnu : aucune bascule ne fait planter.
        val unchanged = DrawCanvasGeometry.toggleZoom(0f, 0f, 1000, 1000, DrawView(), 10f, 10f)
        assertEquals(DrawView(), unchanged)
    }

    @Test
    fun un_viewport_nul_ou_un_canvas_absent_ne_fait_pas_planter() {
        val empty = DrawCanvasGeometry.fit(0f, 0f, 0, 0, DrawView())
        assertEquals(1f, empty.scale, 0.0001f)
        assertEquals(DrawPoint(0f, 0f), DrawCanvasGeometry.toNormalized(10f, 10f, empty, 0, 0))
        assertFalse(DrawCanvasGeometry.isInside(10f, 10f, empty, 0, 0))
    }
}
