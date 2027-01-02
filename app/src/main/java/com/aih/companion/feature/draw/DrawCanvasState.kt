package com.aih.companion.feature.draw

/**
 * Outil courant du canvas natif : MAIN (déplacer/zoomer), CRAYON ou GOMME.
 *
 * La « main » n'est pas un tracé : c'est le mode DÉPLACEMENT ([DrawInputMode.PAN])
 * — un seul sélecteur pour les trois, comme dans la barre d'outils.
 */
enum class DrawTool(val label: String) {
    HAND("Déplacer"),
    PEN("Crayon"),
    ERASER("Gomme");

    /** Vrai pour la main : les gestes déplacent/zooment au lieu de tracer. */
    val pans: Boolean get() = this == HAND
}

/** Mode d'entrée du canvas : dessiner OU déplacer/zoomer la vue. */
enum class DrawInputMode(val label: String) {
    DRAW("Dessin"),
    PAN("Déplacer"),
}

/**
 * Conversion appliquée par le pack quand l'image envoyée n'a pas la taille cible
 * (miroir exact de `node_image.RESIZE_MODES` : les valeurs `wire` sont celles
 * que le pack attend dans le champ multipart `resize_mode`).
 */
enum class DrawResizeMode(val wire: String, val label: String) {
    LETTERBOX("letterbox", "Letterbox"),
    CROP("crop", "Crop"),
    SCALE("scale", "Scale");

    companion object {
        fun fromWire(raw: String?): DrawResizeMode {
            val text = raw?.trim().orEmpty()
            return entries.firstOrNull { it.wire.equals(text, ignoreCase = true) } ?: LETTERBOX
        }

        /**
         * Mode lu dans une réponse du pack, `null` s'il n'est PAS annoncé :
         * l'app ne doit pas alors inventer un `resize_mode` (le pack garde
         * celui de sa node).
         */
        fun fromWireOrNull(raw: String?): DrawResizeMode? {
            val text = raw?.trim().orEmpty()
            return entries.firstOrNull { it.wire.equals(text, ignoreCase = true) }
        }
    }
}

/**
 * Overlay d'options de la barre d'outils basse (tous FERMÉS par défaut, un seul
 * ouvert à la fois) :
 *
 *  - [TOOL] main / crayon / gomme ;
 *  - [BRUSH] épaisseur du trait ;
 *  - [COLOR] fenêtre couleur : couleur du TRAIT + couleur de FOND + transparence ;
 *  - [SIZE] « Résolution » : les six réglages de la node (modèle, HD, budget
 *    Mpx, multiple, ratio, orientation) + le mode de conversion.
 *
 * Ils s'affichent PAR-DESSUS le canvas et se referment dès que le choix est fait.
 */
enum class DrawPanel { NONE, TOOL, BRUSH, COLOR, SIZE }

/**
 * Un point du tracé, NORMALISÉ (0..1) dans le repère du canvas.
 *
 * Normaliser rend le dessin INDÉPENDANT de la résolution : changer la taille du
 * canvas (ou zoomer) ne déforme ni ne déplace aucun trait.
 */
data class DrawPoint(val x: Float, val y: Float)

/**
 * Un coup de pinceau (ou de gomme) : les points + le style au moment du tracé.
 *
 * @param width épaisseur en FRACTION de la largeur du canvas (0..1) : le trait
 *   garde ses proportions si la résolution change.
 */
data class DrawStroke(
    val points: List<DrawPoint>,
    val color: Int,
    val width: Float,
    val eraser: Boolean = false,
)

/**
 * Issue du chargement de la session de dessin (cible + image de départ).
 *
 * Elle est traduite en évènements de l'onglet Dessin par l'écran :
 * [HttpError]/[NetworkError] déclenchent le repli direct ↔ relais et les
 * messages d'erreur de [DrawState].
 */
sealed class DrawSessionOutcome {
    data class Ready(val width: Int, val height: Int, val hasImage: Boolean) : DrawSessionOutcome()

    /**
     * Réponse HTTP en échec de l'ouverture (ou de la lecture de session).
     *
     * @param code statut HTTP (404 jeton inconnu, 410 session expirée…).
     * @param reason motif machine `X-AIH-Reason` du relais AI-Helper, sinon `null`.
     * @param detail message du serveur (`{"error": "…"}`) — affiché pour le
     *   diagnostic : sans lui, un 404 du pack et un 404 d'un portail se
     *   ressemblent.
     */
    data class HttpError(
        val code: Int,
        val reason: String? = null,
        val detail: String? = null,
    ) : DrawSessionOutcome()

    /**
     * Le serveur n'a pas répondu : réseau coupé, hôte/port injoignable,
     * timeout, TLS refusé… [detail] porte la cause technique (message de
     * l'exception) pour que l'écran ne se contente pas d'un « injoignable »
     * muet.
     */
    data class NetworkError(val detail: String? = null) : DrawSessionOutcome()
}

/** Message discret affiché après un envoi réussi (on reste sur le canvas). */
const val DRAW_SENT_NOTICE = "envoyé"

/**
 * Identifiant de l'IMAGE DE DÉPART (image courante de la node) dans le magasin
 * d'images du canvas.
 */
const val DRAW_BACKGROUND_ID = "session"

/**
 * État du canvas de dessin NATIF (aucune référence Android : testable en JVM).
 *
 * Le contenu est une LISTE DE COUPS vectoriels (points normalisés) : annuler /
 * rétablir / effacer sont des opérations sur des listes, et l'export rasterise
 * la même liste — l'écran et le PNG envoyé montrent donc exactement la même
 * chose.
 */
data class DrawCanvasState(
    // ── cible (lue dans le pack) ───────────────────────────────────────────
    /** Cible de la node ComfyUI (px), rendue par `…/node-image/size`. */
    val targetWidth: Int = 0,
    val targetHeight: Int = 0,
    /** Taille du canvas de dessin (px) : c'est la taille du PNG envoyé. */
    val width: Int = 0,
    val height: Int = 0,
    /**
     * Mode de redimensionnement appliqué par le pack, `null` tant qu'il n'est
     * pas CONNU (source muette sur le mode) : il n'est alors pas envoyé et le
     * pack garde celui de sa node.
     */
    val resizeMode: DrawResizeMode? = null,
    /**
     * Les SIX réglages de résolution de la node (mêmes widgets que la
     * Resolution Preset v2). Ils partent dans la query de `…/node-image/size`
     * à chaque changement ET dans le multipart de l'envoi : la node se
     * resynchronise ainsi au « done » du dessin.
     */
    val resolution: DrawResolutionSettings = DrawResolutionSettings(),
    /** Vrai pendant le calcul de la cible (appel `…/node-image/size`). */
    val sizeLoading: Boolean = false,
    /** Message d'échec du dernier calcul de cible (`null` = aucun). */
    val sizeError: String? = null,
    // ── contenu ───────────────────────────────────────────────────────────
    val strokes: List<DrawStroke> = emptyList(),
    /** Pile « annuler » : les listes de coups successives. */
    val past: List<List<DrawStroke>> = emptyList(),
    /** Pile « rétablir ». */
    val future: List<List<DrawStroke>> = emptyList(),
    /**
     * Identifiant de l'image de départ (image courante de la node), sinon `null`.
     *
     * Un « Effacer tout » le remet à `null` : le canvas n'a alors PLUS d'image
     * de départ (l'image de la node est abandonnée, elle n'est pas rechargée).
     */
    val background: String? = null,
    /** Identifiants des images importées par l'utilisateur, dans l'ordre d'ajout. */
    val images: List<String> = emptyList(),
    /**
     * Vrai après un « Effacer tout » : le canvas est VIDE (aucun trait, aucune
     * image) mais il y a quand même quelque chose à envoyer — un canvas vierge
     * (fond papier courant, ou transparent) qui REMPLACE l'image de la node.
     *
     * Drapeau « collant » : il ne retombe qu'à l'ouverture d'une nouvelle
     * session ([DrawCanvasEvent.SessionStarted] / [DrawCanvasEvent.SessionReady]).
     */
    val cleared: Boolean = false,
    // ── style ─────────────────────────────────────────────────────────────
    val tool: DrawTool = DrawTool.PEN,
    val color: Int = DrawCanvas.DEFAULT_COLOR,
    val brush: Float = DrawCanvas.DEFAULT_BRUSH,
    /**
     * Couleur de FOND du canvas (et du PNG envoyé quand il n'est pas transparent) :
     * brun pastel clair [DrawCanvas.DEFAULT_PAPER_COLOR] par défaut. Le choix de
     * l'utilisateur est enregistré dans les préférences et devient le défaut des
     * sessions suivantes.
     */
    val paper: Int = DrawCanvas.DEFAULT_PAPER_COLOR,
    /**
     * Vrai = le PNG envoyé garde un fond TRANSPARENT (l'alpha = le MASK de la
     * node). Faux (défaut) = fond PLEIN [paper] : l'export a alors un alpha
     * opaque (le damier n'est qu'un affichage).
     */
    val transparent: Boolean = false,
    // ── vue ────────────────────────────────────────────────────────────────
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    // ── écran ──────────────────────────────────────────────────────────────
    val panel: DrawPanel = DrawPanel.NONE,
    val loading: Boolean = false,
    val outcome: DrawSessionOutcome? = null,
    val sending: Boolean = false,
    /** Message discret (« envoyé ») : succès, non bloquant. */
    val notice: String? = null,
    /** Message d'échec (envoi refusé, session expirée). */
    val message: String? = null,
    /** Session expirée ou révoquée (410) : le canvas n'accepte plus de tracé. */
    val expired: Boolean = false,
) {
    /** Vrai quand la taille du canvas est connue (canvas affichable). */
    val hasSize: Boolean get() = width > 0 && height > 0

    /** Texte de la cible rendue par le pack (« Cible : 896 × 1152 »). */
    val targetLabel: String
        get() = when {
            sizeLoading -> "Cible : calcul…"
            targetWidth > 0 && targetHeight > 0 -> "Cible : $targetWidth × $targetHeight"
            else -> "Cible : inconnue"
        }

    /** Texte de la taille réelle du canvas (« Canvas : 896 × 1152 »). */
    val canvasLabel: String
        get() = if (hasSize) "Canvas : $width × $height" else "Canvas : inconnu"

    /**
     * Mode d'entrée DÉRIVÉ de l'outil : la main (déplacement/zoom) ou le tracé
     * (crayon et gomme dessinent tous les deux).
     */
    val inputMode: DrawInputMode
        get() = if (tool.pans) DrawInputMode.PAN else DrawInputMode.DRAW

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Le tracé est possible (canvas prêt, session vivante, aucun envoi en cours). */
    val canDraw: Boolean get() = hasSize && !expired && !sending

    /**
     * Vrai s'il y a quelque chose à envoyer : un trait visible, une image, ou un
     * canvas volontairement vidé par « Effacer tout » (le PNG vide remplace alors
     * l'image de la node).
     */
    val hasContent: Boolean
        get() = strokes.any { !it.eraser } || images.isNotEmpty() || background != null || cleared
}

/** Constantes du dessin (bornes + valeurs par défaut). */
object DrawCanvas {
    /** Encre par défaut (#111111, comme le canvas du pack). */
    const val DEFAULT_COLOR: Int = 0xFF111111.toInt()

    /**
     * Fond PLEIN par défaut du canvas (et du PNG envoyé) : brun pastel clair
     * #E6D5BC — lisible sous une encre sombre, et pas du blanc (qui se confond
     * avec un fond transparent à l'écran).
     */
    const val DEFAULT_PAPER_COLOR: Int = 0xFFE6D5BC.toInt()

    /**
     * Damier de TRANSPARENCE (affichage seulement, jamais exporté) : carreaux
     * gris/blanc façon Photoshop.
     */
    const val CHECKER_LIGHT: Int = 0xFFFFFFFF.toInt()
    const val CHECKER_DARK: Int = 0xFFCFCFCF.toInt()

    /** Nombre de carreaux sur le plus petit côté du canvas. */
    const val CHECKER_CELLS_PER_SIDE: Int = 32

    /** Côté minimal d'un carreau (px) : reste visible sur un petit canvas. */
    const val MIN_CHECKER_CELL: Int = 6

    /**
     * Côté d'un carreau du damier de transparence (px dans le repère du canvas) :
     * le plus petit côté divisé par [CHECKER_CELLS_PER_SIDE], borné par
     * [MIN_CHECKER_CELL]. Fonction PURE (testée en JVM).
     */
    fun checkerCell(width: Int, height: Int): Int {
        val side = minOf(width, height)
        if (side <= 0) return MIN_CHECKER_CELL
        return (side / CHECKER_CELLS_PER_SIDE).coerceAtLeast(MIN_CHECKER_CELL)
    }

    /**
     * Taille du canvas de dessin pour une CIBLE (px) : la cible elle-même, sauf
     * dépassement du budget mémoire [MAX_PIXELS] — le canvas est alors réduit
     * proportionnellement (le pack reconvertit le PNG à la cible à l'envoi).
     * Côtés pairs (les codecs d'image préfèrent) et bornés
     * [MIN_SIDE]..[MAX_SIDE]. `0 to 0` si la cible est inconnue.
     */
    fun canvasSizeFor(targetWidth: Int, targetHeight: Int): Pair<Int, Int> {
        if (targetWidth <= 0 || targetHeight <= 0) return 0 to 0
        var width = clampCanvasSide(even(targetWidth.toDouble()))
        var height = clampCanvasSide(even(targetHeight.toDouble()))
        val pixels = width.toLong() * height.toLong()
        if (pixels > MAX_PIXELS) {
            val factor = kotlin.math.sqrt(MAX_PIXELS.toDouble() / pixels.toDouble())
            width = clampCanvasSide(even(targetWidth * factor))
            height = clampCanvasSide(even(targetHeight * factor))
        }
        // Ceinture et bretelles : l'arrondi au pair a pu repasser le budget.
        while (width.toLong() * height.toLong() > MAX_PIXELS &&
            (width > MIN_SIDE || height > MIN_SIDE)
        ) {
            if (width >= height) {
                width = clampCanvasSide(width - 2)
            } else {
                height = clampCanvasSide(height - 2)
            }
        }
        return width to height
    }

    /** Épaisseur par défaut : 0,8 % de la largeur (≈ 8 px sur 1024). */
    const val DEFAULT_BRUSH: Float = 0.008f

    /** Bornes d'épaisseur (fraction de la largeur du canvas). */
    const val MIN_BRUSH: Float = 0.0015f
    const val MAX_BRUSH: Float = 0.06f

    /** Profondeur maximale de la pile « annuler ». */
    const val HISTORY_MAX: Int = 32

    /** Nombre maximal de points mémorisés par trait (borne mémoire). */
    const val MAX_POINTS_PER_STROKE: Int = 4096

    /** Bornes de la taille du canvas (px) — miroir du garde-fou du pack. */
    const val MIN_SIDE: Int = 64
    const val MAX_SIDE: Int = 16384

    /**
     * Budget mémoire d'un canvas : au-delà, l'export PNG serait un bitmap de
     * plusieurs centaines de Mo (OOM sur un téléphone).
     */
    const val MAX_PIXELS: Long = 16_000_000L

    /** Palette de l'écran (ARGB). */
    val PALETTE: List<Int> = listOf(
        0xFF111111.toInt(),
        0xFFFFFFFF.toInt(),
        0xFFE53935.toInt(),
        0xFFFB8C00.toInt(),
        0xFFFDD835.toInt(),
        0xFF43A047.toInt(),
        0xFF00ACC1.toInt(),
        0xFF1E88E5.toInt(),
        0xFF8E24AA.toInt(),
        0xFFD81B60.toInt(),
        0xFF6D4C41.toInt(),
    )

    /**
     * Fonds proposés dans la fenêtre « couleur » (ARGB). Le PREMIER est le défaut
     * historique [DEFAULT_PAPER_COLOR] (brun pastel clair) ; suivent des tons
     * neutres lisibles sous une encre sombre.
     */
    val PAPER_PALETTE: List<Int> = listOf(
        DEFAULT_PAPER_COLOR,
        0xFFFFFFFF.toInt(),
        0xFFE3E7EB.toInt(),
        0xFFF2E6C8.toInt(),
        0xFFB9C6B0.toInt(),
        0xFF141414.toInt(),
    )
}

/** Évènements du canvas de dessin. */
sealed class DrawCanvasEvent {
    /** Nouvelle session : le canvas repart de zéro. */
    object SessionStarted : DrawCanvasEvent()

    /** Session prête : cible connue + image de départ éventuelle. */
    data class SessionReady(
        val width: Int,
        val height: Int,
        /** `null` = mode inconnu (il ne sera pas envoyé : le pack garde le sien). */
        val resizeMode: DrawResizeMode? = null,
        /** Réglages de résolution de la node (relus dans la session). */
        val resolution: DrawResolutionSettings = DrawResolutionSettings(),
        val background: String? = null,
    ) : DrawCanvasEvent()

    /** Session illisible/expirée ou injoignable (traduit en erreur par l'écran). */
    data class SessionFailed(val outcome: DrawSessionOutcome) : DrawCanvasEvent()

    data class StrokeStart(val point: DrawPoint) : DrawCanvasEvent()
    data class StrokeMove(val point: DrawPoint) : DrawCanvasEvent()
    object StrokeEnd : DrawCanvasEvent()

    object Undo : DrawCanvasEvent()
    object Redo : DrawCanvasEvent()
    object Clear : DrawCanvasEvent()

    data class SelectTool(val tool: DrawTool) : DrawCanvasEvent()
    data class SelectColor(val color: Int) : DrawCanvasEvent()
    data class SetBrush(val brush: Float) : DrawCanvasEvent()
    data class SetTransparent(val transparent: Boolean) : DrawCanvasEvent()

    /** Couleur de FOND du canvas (et du PNG envoyé s'il n'est pas transparent). */
    data class SetPaper(val color: Int) : DrawCanvasEvent()

    data class SetInputMode(val mode: DrawInputMode) : DrawCanvasEvent()
    data class SetView(val zoom: Float, val panX: Float, val panY: Float) : DrawCanvasEvent()
    object ResetView : DrawCanvasEvent()

    data class SetResizeMode(val mode: DrawResizeMode) : DrawCanvasEvent()

    // ── réglages de la node (Resolution Preset v2) ─────────────────────────
    /** Modèle (`model_type`) : ``SDXL``, ``FLUX``, ``Megapixels``… */
    data class SetModel(val modelType: String) : DrawCanvasEvent()

    /** Version HD (`use_hd`) — sans effet hors des modèles qui en ont une. */
    data class SetHd(val useHd: Boolean) : DrawCanvasEvent()

    /** Budget en mégapixels (`megapixels`) — mode « Megapixels » seulement. */
    data class SetMegapixels(val megapixels: Float) : DrawCanvasEvent()

    /** Multiple d'arrondi (`multiple_of`) : 8, 16, 32 ou 64. */
    data class SetMultipleOf(val multipleOf: Int) : DrawCanvasEvent()

    /** Ratio (`aspect_ratio`), forme portrait : 9:16, 2:3, 3:4, 4:5, 1:1. */
    data class SetAspectRatio(val aspectRatio: String) : DrawCanvasEvent()

    /**
     * Orientation (`orientation`) : Portrait ou Paysage — comme sur la node, le
     * canvas PIVOTE immédiatement (largeur ↔ hauteur) puis la cible exacte
     * arrive du pack (`…/node-image/size`).
     */
    data class SetOrientation(val orientation: DrawOrientation) : DrawCanvasEvent()

    /** Le calcul de cible part (`…/node-image/size`). */
    object SizeRequested : DrawCanvasEvent()

    /** Cible rendue par le pack : la cible ET le canvas suivent. */
    data class TargetResolved(val width: Int, val height: Int) : DrawCanvasEvent()

    /** Le calcul de cible a échoué : le canvas garde sa taille, on le dit. */
    data class TargetFailed(val message: String?) : DrawCanvasEvent()

    data class ImageImported(val id: String) : DrawCanvasEvent()
    data class TogglePanel(val panel: DrawPanel) : DrawCanvasEvent()

    object SendStarted : DrawCanvasEvent()
    object SendSucceeded : DrawCanvasEvent()
    data class SendFailed(val message: String, val expired: Boolean = false) : DrawCanvasEvent()
    object ClearNotice : DrawCanvasEvent()
}

/** Borne un point dans le repère normalisé du canvas. */
internal fun DrawPoint.clamped(): DrawPoint = DrawPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

/** Borne une taille de canvas dans les limites du pack. */
internal fun clampCanvasSide(value: Int): Int = value.coerceIn(DrawCanvas.MIN_SIDE, DrawCanvas.MAX_SIDE)

/**
 * Réduction PURE du canvas : (état, évènement) → nouvel état.
 *
 * Toutes les opérations sont bornées : les points restent dans 0..1, l'épaisseur
 * dans [DrawCanvas.MIN_BRUSH]..[DrawCanvas.MAX_BRUSH], le zoom dans
 * [DrawCanvasGeometry.ZOOM_MIN]..[DrawCanvasGeometry.ZOOM_MAX], la taille du
 * canvas dans [DrawCanvas.MIN_SIDE]..[DrawCanvas.MAX_SIDE] et la pile « annuler »
 * est plafonnée à [DrawCanvas.HISTORY_MAX].
 */
fun reduceCanvas(state: DrawCanvasState, event: DrawCanvasEvent): DrawCanvasState = when (event) {
    is DrawCanvasEvent.SessionStarted -> DrawCanvasState(
        panel = state.panel,
        tool = state.tool,
        color = state.color,
        brush = state.brush,
        paper = state.paper,
        transparent = state.transparent,
        loading = true,
    )

    is DrawCanvasEvent.SessionReady -> {
        val width = clampCanvasSide(event.width)
        val height = clampCanvasSide(event.height)
        val (canvasWidth, canvasHeight) = DrawCanvas.canvasSizeFor(width, height)
        state.copy(
            targetWidth = width,
            targetHeight = height,
            width = canvasWidth,
            height = canvasHeight,
            resizeMode = event.resizeMode,
            resolution = event.resolution.normalized(),
            sizeLoading = false,
            sizeError = null,
            background = event.background,
            cleared = false,
            loading = false,
            outcome = DrawSessionOutcome.Ready(width, height, event.background != null),
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            message = null,
        )
    }

    is DrawCanvasEvent.SessionFailed -> state.copy(
        loading = false,
        outcome = event.outcome,
    )

    is DrawCanvasEvent.StrokeStart -> {
        if (!state.canDraw) {
            state
        } else {
            val stroke = DrawStroke(
                points = listOf(event.point.clamped()),
                color = state.color,
                width = state.brush,
                eraser = state.tool == DrawTool.ERASER,
            )
            state.copy(
                strokes = state.strokes + stroke,
                past = (state.past + listOf(state.strokes)).takeLast(DrawCanvas.HISTORY_MAX),
                future = emptyList(),
                notice = null,
                message = null,
            )
        }
    }

    is DrawCanvasEvent.StrokeMove -> {
        val last = state.strokes.lastOrNull()
        if (last == null || !state.canDraw) {
            state
        } else if (last.points.size >= DrawCanvas.MAX_POINTS_PER_STROKE) {
            state
        } else {
            val point = event.point.clamped()
            val previous = last.points.last()
            // Un doigt immobile n'ajoute pas de point (sinon la pile grossit pour rien).
            if (previous == point) {
                state
            } else {
                state.copy(strokes = state.strokes.dropLast(1) + last.copy(points = last.points + point))
            }
        }
    }

    // Fin de trait : la pile « annuler » a déjà été alimentée au StrokeStart.
    is DrawCanvasEvent.StrokeEnd -> state

    is DrawCanvasEvent.Undo -> if (state.past.isEmpty()) {
        state
    } else {
        state.copy(
            strokes = state.past.last(),
            past = state.past.dropLast(1),
            future = state.future + listOf(state.strokes),
        )
    }

    is DrawCanvasEvent.Redo -> if (state.future.isEmpty()) {
        state
    } else {
        state.copy(
            strokes = state.future.last(),
            future = state.future.dropLast(1),
            past = state.past + listOf(state.strokes),
        )
    }

    // « Effacer tout » : le canvas devient RÉELLEMENT vide — les traits, l'image
    // de départ (seed) ET les images importées, ainsi que les piles
    // annuler/rétablir (l'image de la node abandonnée ne revient donc jamais).
    // Le fond (papier courant ou transparent) et les réglages ne changent pas.
    is DrawCanvasEvent.Clear -> {
        val nothingToClear = state.strokes.isEmpty() &&
            state.background == null &&
            state.images.isEmpty() &&
            state.past.isEmpty() &&
            state.future.isEmpty() &&
            !state.cleared
        if (nothingToClear) {
            state
        } else {
            state.copy(
                strokes = emptyList(),
                past = emptyList(),
                future = emptyList(),
                background = null,
                images = emptyList(),
                cleared = true,
                notice = null,
            )
        }
    }

    // Choisir un outil (dans son overlay) REFERME l'overlay.
    is DrawCanvasEvent.SelectTool -> state.copy(tool = event.tool, panel = DrawPanel.NONE)

    is DrawCanvasEvent.SelectColor -> state.copy(color = event.color, tool = DrawTool.PEN)

    is DrawCanvasEvent.SetBrush -> state.copy(
        brush = event.brush.coerceIn(DrawCanvas.MIN_BRUSH, DrawCanvas.MAX_BRUSH),
    )

    is DrawCanvasEvent.SetTransparent -> state.copy(transparent = event.transparent)

    is DrawCanvasEvent.SetPaper -> state.copy(paper = event.color or 0xFF000000.toInt())

    is DrawCanvasEvent.SetInputMode -> state.copy(
        tool = if (event.mode == DrawInputMode.PAN) DrawTool.HAND else DrawTool.PEN,
        panel = DrawPanel.NONE,
    )

    is DrawCanvasEvent.SetView -> state.copy(
        zoom = event.zoom.coerceIn(DrawCanvasGeometry.ZOOM_MIN, DrawCanvasGeometry.ZOOM_MAX),
        panX = event.panX,
        panY = event.panY,
    )

    is DrawCanvasEvent.ResetView -> state.copy(zoom = 1f, panX = 0f, panY = 0f)

    is DrawCanvasEvent.SetResizeMode -> state.copy(resizeMode = event.mode)

    // ── réglages de la node : chaque choix est normalisé puis relu par le pack ─
    is DrawCanvasEvent.SetModel -> state.copy(
        resolution = state.resolution.copy(modelType = event.modelType).normalized(),
    )

    is DrawCanvasEvent.SetHd -> state.copy(
        resolution = state.resolution.copy(useHd = event.useHd).normalized(),
    )

    is DrawCanvasEvent.SetMegapixels -> state.copy(
        resolution = state.resolution.copy(megapixels = event.megapixels).normalized(),
    )

    is DrawCanvasEvent.SetMultipleOf -> state.copy(
        resolution = state.resolution.copy(multipleOf = event.multipleOf).normalized(),
    )

    is DrawCanvasEvent.SetAspectRatio -> state.copy(
        resolution = state.resolution.copy(aspectRatio = event.aspectRatio).normalized(),
    )

    // Orientation : comme sur la node, le canvas PIVOTE tout de suite
    // (largeur ↔ hauteur) ; la cible exacte arrive ensuite du pack.
    is DrawCanvasEvent.SetOrientation -> if (event.orientation == state.resolution.orientation) {
        state
    } else {
        state.copy(
            resolution = state.resolution.copy(orientation = event.orientation).normalized(),
            width = clampCanvasSide(state.height),
            height = clampCanvasSide(state.width),
            zoom = 1f,
            panX = 0f,
            panY = 0f,
        )
    }

    is DrawCanvasEvent.SizeRequested -> state.copy(sizeLoading = true, sizeError = null)

    // Cible rendue par le pack : elle fait loi (targetWidth/targetHeight) et le
    // canvas la suit — borné au budget mémoire (voir [DrawCanvas.canvasSizeFor]).
    is DrawCanvasEvent.TargetResolved -> {
        val targetWidth = clampCanvasSide(event.width)
        val targetHeight = clampCanvasSide(event.height)
        val (canvasWidth, canvasHeight) = DrawCanvas.canvasSizeFor(targetWidth, targetHeight)
        state.copy(
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            width = canvasWidth,
            height = canvasHeight,
            sizeLoading = false,
            sizeError = null,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
        )
    }

    is DrawCanvasEvent.TargetFailed -> state.copy(
        sizeLoading = false,
        sizeError = event.message ?: "Résolution cible indisponible.",
    )

    is DrawCanvasEvent.ImageImported -> {
        val id = event.id.trim()
        if (id.isEmpty() || state.images.contains(id)) {
            state
        } else {
            state.copy(images = state.images + id, notice = null, message = null)
        }
    }

    is DrawCanvasEvent.TogglePanel ->
        state.copy(panel = if (state.panel == event.panel) DrawPanel.NONE else event.panel)

    is DrawCanvasEvent.SendStarted -> if (!state.canDraw) {
        state
    } else {
        state.copy(sending = true, message = null, notice = null)
    }

    is DrawCanvasEvent.SendSucceeded -> state.copy(
        sending = false,
        notice = DRAW_SENT_NOTICE,
        message = null,
    )

    is DrawCanvasEvent.SendFailed -> state.copy(
        sending = false,
        message = event.message,
        expired = state.expired || event.expired,
    )

    is DrawCanvasEvent.ClearNotice -> state.copy(notice = null, message = null)
}

private fun even(value: Double): Int {
    val rounded = Math.round(value).toInt()
    val squared = if (rounded % 2 == 0) rounded else rounded + 1
    return if (squared <= 0) 2 else squared
}
