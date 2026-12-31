package com.aih.companion.feature.draw

/** Vue du canvas : zoom (1..8) et décalage du contenu, en pixels du viewport. */
data class DrawView(val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f)

/**
 * Placement du canvas dans le viewport.
 *
 * @param scale pixels ÉCRAN par pixel du canvas (contient le zoom)
 * @param offsetX coin haut-gauche du canvas à l'écran (px)
 * @param offsetY idem en Y
 */
data class DrawFit(val scale: Float, val offsetX: Float, val offsetY: Float) {
    /** Largeur et hauteur occupées à l'écran par le canvas. */
    fun screenWidth(canvasWidth: Int): Float = canvasWidth * scale
    fun screenHeight(canvasHeight: Int): Float = canvasHeight * scale
}

/**
 * Géométrie PURE du canvas (testable en JVM) : passage écran ↔ canvas normalisé,
 * pincement/déplacement et bornes de la vue.
 *
 * Modèle : le canvas (width × height) est ajusté (« contain ») au viewport, puis
 * le ZOOM s'applique autour de son coin haut-gauche d'origine :
 *
 *     écran = origine + pan + normalisé × côté_canvas × échelle
 *     origine = ((viewport − côté_canvas × base) / 2)
 *     échelle = base × zoom,  base = min(viewportW / canvasW, viewportH / canvasH)
 *
 * À zoom 1 et pan 0, le canvas est donc centré et ENTIER à l'écran (aucun
 * débordement, aucun besoin de défiler) ; zoomer agrandit autour du point touché.
 */
object DrawCanvasGeometry {

    const val ZOOM_MIN = 1f
    const val ZOOM_MAX = 8f

    /**
     * Zoom « 100 % » : 1 pixel du canvas = 1 pixel de l'écran. Rapporté à
     * l'échelle « contain » de base, cela vaut `1 / base` (voir [tapZoom]).
     */
    private const val ZOOM_100_TOLERANCE = 1e-3f

    private const val EPS = 1e-4f

    /** Placement courant du canvas dans un viewport de [viewportW] × [viewportH] px. */
    fun fit(
        viewportW: Float,
        viewportH: Float,
        canvasW: Int,
        canvasH: Int,
        view: DrawView,
    ): DrawFit {
        if (viewportW <= 0f || viewportH <= 0f || canvasW <= 0 || canvasH <= 0) {
            return DrawFit(1f, 0f, 0f)
        }
        val base = baseScale(viewportW, viewportH, canvasW, canvasH)
        val zoom = view.zoom.coerceIn(ZOOM_MIN, ZOOM_MAX)
        val origin = originOf(viewportW, viewportH, canvasW, canvasH, base)
        val pan = clampPan(viewportW, viewportH, canvasW, canvasH, zoom, view.panX, view.panY)
        return DrawFit(base * zoom, origin.x + pan.x, origin.y + pan.y)
    }

    /** Vrai si le point écran (px) tombe DANS le canvas affiché. */
    fun isInside(x: Float, y: Float, fit: DrawFit, canvasW: Int, canvasH: Int): Boolean {
        if (canvasW <= 0 || canvasH <= 0 || fit.scale <= 0f) return false
        val nx = (x - fit.offsetX) / (canvasW * fit.scale)
        val ny = (y - fit.offsetY) / (canvasH * fit.scale)
        return nx >= -EPS && ny >= -EPS && nx <= 1f + EPS && ny <= 1f + EPS
    }

    /**
     * Point ÉCRAN → point NORMALISÉ du canvas (borné à 0..1).
     *
     * Le bornage permet de continuer un trait quand le doigt sort du canvas sans
     * que le tracé parte à l'infini ; [isInside] dit si le doigt y était au départ.
     */
    fun toNormalized(x: Float, y: Float, fit: DrawFit, canvasW: Int, canvasH: Int): DrawPoint {
        if (canvasW <= 0 || canvasH <= 0 || fit.scale <= 0f) return DrawPoint(0f, 0f)
        return DrawPoint(
            ((x - fit.offsetX) / (canvasW * fit.scale)).coerceIn(0f, 1f),
            ((y - fit.offsetY) / (canvasH * fit.scale)).coerceIn(0f, 1f),
        )
    }

    /** Point normalisé → coordonnées ÉCRAN (px). */
    fun toScreen(point: DrawPoint, fit: DrawFit, canvasW: Int, canvasH: Int): DrawPoint =
        DrawPoint(
            fit.offsetX + point.x * canvasW * fit.scale,
            fit.offsetY + point.y * canvasH * fit.scale,
        )

    /**
     * Nouvelle vue après un pincement ([zoomFactor]) et un glissement
     * ([panDx], [panDy]) centrés sur [centroidX]/[centroidY] (px écran).
     *
     * Le point du canvas sous le centre du geste RESTE sous le doigt : c'est ce
     * qui rend le zoom utilisable pour dessiner finement.
     */
    fun transform(
        viewportW: Float,
        viewportH: Float,
        canvasW: Int,
        canvasH: Int,
        view: DrawView,
        centroidX: Float,
        centroidY: Float,
        zoomFactor: Float,
        panDx: Float,
        panDy: Float,
    ): DrawView {
        if (viewportW <= 0f || viewportH <= 0f || canvasW <= 0 || canvasH <= 0) return view
        val base = baseScale(viewportW, viewportH, canvasW, canvasH)
        val origin = originOf(viewportW, viewportH, canvasW, canvasH, base)
        val current = view.zoom.coerceIn(ZOOM_MIN, ZOOM_MAX)
        val next = (current * zoomFactor).coerceIn(ZOOM_MIN, ZOOM_MAX)
        val ratio = if (current > 0f) next / current else 1f
        val panX = centroidX - origin.x - (centroidX - origin.x - view.panX) * ratio + panDx
        val panY = centroidY - origin.y - (centroidY - origin.y - view.panY) * ratio + panDy
        val clamped = clampPan(viewportW, viewportH, canvasW, canvasH, next, panX, panY)
        return DrawView(next, clamped.x, clamped.y)
    }

    /** Vrai si la vue montre l'image ENTIÈRE (ajustée au viewport, sans décalage). */
    fun isFit(view: DrawView): Boolean =
        kotlin.math.abs(view.zoom.coerceIn(ZOOM_MIN, ZOOM_MAX) - ZOOM_MIN) < ZOOM_100_TOLERANCE &&
            kotlin.math.abs(view.panX) < 0.5f &&
            kotlin.math.abs(view.panY) < 0.5f

    /**
     * Zoom « 100 % » (1 px du canvas = 1 px écran) exprimé dans l'échelle
     * relative du canvas, borné à [ZOOM_MIN]..[ZOOM_MAX].
     *
     * Sur un téléphone, l'image ajustée (« contain ») est souvent DÉJÀ à peu
     * près 1:1 (`base ≈ 1`) : le 100 % littéral tomberait alors sous [ZOOM_MIN]
     * et un double-tap n'aurait aucun effet visible. Dans ce cas on vise ×2
     * (le zoom minimal qui grossit vraiment).
     */
    fun tapZoom(viewportW: Float, viewportH: Float, canvasW: Int, canvasH: Int): Float {
        val base = baseScale(viewportW, viewportH, canvasW, canvasH)
        val hundred = if (base > 0f) (1f / base).coerceIn(ZOOM_MIN, ZOOM_MAX) else ZOOM_MAX
        return if (hundred > ZOOM_MIN + ZOOM_100_TOLERANCE) {
            hundred
        } else {
            (ZOOM_MIN * 2f).coerceAtMost(ZOOM_MAX)
        }
    }

    /**
     * Bascule du DOUBLE-TAP en mode « Déplacer » : image entière (fit) ↔ zoom
     * 100 % (voir [tapZoom]).
     *
     * Le zoom se fait À L'ENDROIT DU POINT TOUCHÉ : le point du canvas sous le
     * doigt reste sous le doigt (comme un pincement centré sur [anchorX]/[anchorY]),
     * dans la mesure où le bornage du déplacement le permet.
     */
    fun toggleZoom(
        viewportW: Float,
        viewportH: Float,
        canvasW: Int,
        canvasH: Int,
        view: DrawView,
        anchorX: Float,
        anchorY: Float,
    ): DrawView {
        if (viewportW <= 0f || viewportH <= 0f || canvasW <= 0 || canvasH <= 0) return view
        if (isFit(view)) {
            val target = tapZoom(viewportW, viewportH, canvasW, canvasH)
            val base = baseScale(viewportW, viewportH, canvasW, canvasH)
            val origin = originOf(viewportW, viewportH, canvasW, canvasH, base)
            val current = view.zoom.coerceIn(ZOOM_MIN, ZOOM_MAX)
            val ratio = if (current > 0f) target / current else 1f
            val panX = anchorX - origin.x - (anchorX - origin.x - view.panX) * ratio
            val panY = anchorY - origin.y - (anchorY - origin.y - view.panY) * ratio
            val clamped = clampPan(viewportW, viewportH, canvasW, canvasH, target, panX, panY)
            return DrawView(target, clamped.x, clamped.y)
        }
        // Déjà zoomé : retour à l'image entière, recentrée.
        return DrawView(ZOOM_MIN, 0f, 0f)
    }

    /**
     * Borne le déplacement : à zoom 1 (ou quand le canvas tient dans le viewport
     * sur cet axe) le pan est remis à zéro — le canvas reste centré ; sinon on
     * ne peut pas faire apparaître de vide sur les bords.
     */
    fun clampPan(
        viewportW: Float,
        viewportH: Float,
        canvasW: Int,
        canvasH: Int,
        zoom: Float,
        panX: Float,
        panY: Float,
    ): DrawPoint {
        if (viewportW <= 0f || viewportH <= 0f || canvasW <= 0 || canvasH <= 0) {
            return DrawPoint(0f, 0f)
        }
        val base = baseScale(viewportW, viewportH, canvasW, canvasH)
        val origin = originOf(viewportW, viewportH, canvasW, canvasH, base)
        val scaledW = canvasW * base * zoom
        val scaledH = canvasH * base * zoom
        val x = if (scaledW <= viewportW + EPS) {
            0f
        } else {
            panX.coerceIn(viewportW - origin.x - scaledW, -origin.x)
        }
        val y = if (scaledH <= viewportH + EPS) {
            0f
        } else {
            panY.coerceIn(viewportH - origin.y - scaledH, -origin.y)
        }
        return DrawPoint(x, y)
    }

    /** Échelle « contain » : le canvas entier tient dans le viewport. */
    private fun baseScale(
        viewportW: Float,
        viewportH: Float,
        canvasW: Int,
        canvasH: Int,
    ): Float = minOf(viewportW / canvasW, viewportH / canvasH)

    /** Coin haut-gauche du canvas à zoom 1, pan 0 (canvas centré). */
    private fun originOf(
        viewportW: Float,
        viewportH: Float,
        canvasW: Int,
        canvasH: Int,
        base: Float,
    ): DrawPoint = DrawPoint(
        (viewportW - canvasW * base) / 2f,
        (viewportH - canvasH * base) / 2f,
    )
}
