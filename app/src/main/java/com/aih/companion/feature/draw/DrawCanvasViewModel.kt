package com.aih.companion.feature.draw

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.prefs.AppPrefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * View model du canvas de dessin NATIF.
 *
 * Toute la logique de dessin est dans [reduceCanvas] (pure, testée en JVM) ; ce
 * view model ne fait que :
 *
 *  1. ouvrir la session : `GET …/draw/<jeton>/image` (c'est l'appel qui CONNECTE
 *     la session côté pack ET rend l'image courante de la node — 204 = aucune
 *     image, le canvas s'ouvre vierge), puis lire les réglages + la cible ;
 *  2. dispatcher les gestes de l'écran vers le reducer, et les RÉGLAGES DE
 *     RÉSOLUTION (mêmes widgets que la node) vers `GET …/node-image/size`, qui
 *     est la SOURCE UNIQUE de la cible (aucune formule dans l'app) ;
 *  3. envoyer le PNG en multipart (une session peut servir PLUSIEURS FOIS :
 *     après un envoi réussi on reste sur le canvas et on peut redessiner), avec
 *     les six réglages + le mode de conversion pour que la node se synchronise.
 *
 * @param prefs préférences de l'app : le FOND choisi dans la fenêtre « couleur »
 *   (couleur + « fond transparent ») y est enregistré et devient le défaut des
 *   ouvertures suivantes (repli : [DrawCanvas.DEFAULT_PAPER_COLOR]).
 * @param decode décodeur d'image injecté (les tests JVM passent `{ null }` :
 *   `BitmapFactory` n'existe pas hors Android).
 */
class DrawCanvasViewModel(
    private val api: DrawCanvasApi,
    private val prefs: AppPrefs,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val decode: (ByteArray) -> Bitmap? = { DrawCanvasRender.decode(it) },
) : ViewModel() {

    private val _state = MutableStateFlow(
        DrawCanvasState(
            paper = storedPaper(),
            transparent = prefs.getDrawPaperTransparent(),
        )
    )
    val state: StateFlow<DrawCanvasState> = _state.asStateFlow()

    /** Images du canvas : image de départ ([DRAW_BACKGROUND_ID]) + images importées. */
    private val _images = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val images: StateFlow<Map<String, Bitmap>> = _images.asStateFlow()

    private var targets: DrawTargets? = null
    private var openedUrl: String? = null
    private var loadJob: Job? = null
    private var sendJob: Job? = null
    private var sizeJob: Job? = null
    private var importCounter = 0
    /** Taille du viewport du canvas (px écran), pour ancrer le zoom. */
    private var viewportW = 0f
    private var viewportH = 0f

    // ── session ────────────────────────────────────────────────────────────

    /**
     * Ouvre la session de dessin désignée par [url] (lien du QR code).
     *
     * Relancé après un « Réessayer » (l'écran est démonté puis remonté) : le
     * canvas repart alors de zéro avec la même session.
     */
    fun open(url: String) {
        // Même session DÉJÀ ouverte (retour sur l'onglet Dessin, recomposition) :
        // on garde le dessin en cours au lieu de repartir de zéro. Une session
        // expirée est rejouée (elle doit afficher son erreur, pas un canvas mort).
        if (url == openedUrl && _state.value.hasSize && !_state.value.expired) return
        openedUrl = url
        loadJob?.cancel()
        sendJob?.cancel()
        sizeJob?.cancel()
        importCounter = 0
        _images.value = emptyMap()
        // Fond enregistré dans les préférences : il devient le défaut de CHAQUE
        // ouverture de session (couleur + « fond transparent »).
        dispatch(DrawCanvasEvent.SetPaper(storedPaper()))
        dispatch(DrawCanvasEvent.SetTransparent(prefs.getDrawPaperTransparent()))
        dispatch(DrawCanvasEvent.SessionStarted)

        val resolved = DrawTransport.targets(url)
        targets = resolved
        if (resolved == null) {
            dispatch(
                DrawCanvasEvent.SessionFailed(
                    DrawSessionOutcome.HttpError(
                        code = 400,
                        detail = "lien de dessin illisible (attendu : …/aih/draw/<jeton> ou …/api/comfy/draw/<jeton>)",
                    )
                )
            )
            return
        }
        loadJob = viewModelScope.launch {
            val event = withContext(io) { load(resolved) }
            dispatch(event)
        }
    }

    /** Chargement bloquant (dispatcher IO) : image de départ (connexion) → cible. */
    private fun load(target: DrawTargets): DrawCanvasEvent {
        // 1) L'APPEL D'OUVERTURE : l'image courante de la node. Il CONNECTE la
        //    session (le QR disparaît de la node, plus de limite de temps).
        //    204 ⇒ aucune image : le canvas s'ouvre vierge, ce n'est pas une erreur.
        val imageBytes = when (val image = api.fetchImage(target.imageUrl)) {
            is ApiResult.Ok -> image.value
            is ApiResult.HttpError -> return DrawCanvasEvent.SessionFailed(
                DrawSessionOutcome.HttpError(image.code, image.reason, image.message)
            )
            is ApiResult.Failure -> return DrawCanvasEvent.SessionFailed(
                DrawSessionOutcome.NetworkError(image.message)
            )
        }

        // 2) Cible + réglages de la node : session du pack en direct, session
        //    RELAYÉE via `/api/comfy/draw-session/<jeton>` (Bearer de l'app) en
        //    relais/tunnel ; repli sur la cible par défaut (mode inconnu) si
        //    cette route ne répond pas.
        val info = when (val session = api.session(target)) {
            is ApiResult.Ok -> session.value
            is ApiResult.HttpError -> return DrawCanvasEvent.SessionFailed(
                DrawSessionOutcome.HttpError(session.code, session.reason, session.message)
            )
            is ApiResult.Failure -> return DrawCanvasEvent.SessionFailed(
                DrawSessionOutcome.NetworkError(session.message)
            )
        }

        // 3) Les réglages de la session (mêmes widgets que la node) deviennent
        //    ceux du canvas, et la CIBLE est redemandée au pack AVEC ces
        //    réglages : `…/node-image/size` est la source unique du calcul. Si
        //    la session ne dit pas les réglages (relais sur un serveur plus
        //    ancien), on GARDE sa taille : envoyer nos défauts écraserait ceux
        //    de la node (le relais ne préremplit que sur une query VIDE). Si le
        //    calcul échoue, la taille de la session sert de repli.
        val resolution = DrawResolutionSettings.fromSettings(info.settings)
        val sized = if (info.settings.isEmpty()) {
            info.width to info.height
        } else {
            when (val size = api.size(target, resolution)) {
                is ApiResult.Ok -> size.value
                else -> info.width to info.height
            }
        }

        // 4) L'image de la session devient le FOND du canvas (l'utilisateur
        //    dessine par-dessus). Illisible ⇒ canvas vierge, jamais une erreur.
        val background = imageBytes?.let { bytes ->
            decode(bytes)?.let { bitmap ->
                _images.value = mapOf(DRAW_BACKGROUND_ID to bitmap)
                DRAW_BACKGROUND_ID
            }
        }

        return DrawCanvasEvent.SessionReady(
            width = sized.first,
            height = sized.second,
            resizeMode = info.resizeMode,
            resolution = resolution,
            background = background,
        )
    }

    // ── résolution de la node (Resolution Preset v2) ────────────────────────

    fun setModel(modelType: String) = applyResolution(DrawCanvasEvent.SetModel(modelType))

    fun setHd(useHd: Boolean) = applyResolution(DrawCanvasEvent.SetHd(useHd))

    fun setMegapixels(megapixels: Float) = applyResolution(DrawCanvasEvent.SetMegapixels(megapixels))

    fun setMultipleOf(multipleOf: Int) = applyResolution(DrawCanvasEvent.SetMultipleOf(multipleOf))

    fun setAspectRatio(aspectRatio: String) = applyResolution(DrawCanvasEvent.SetAspectRatio(aspectRatio))

    /**
     * Orientation Portrait ↔ Paysage : le canvas pivote immédiatement (comme
     * sur la node) puis la cible exacte est redemandée au pack.
     */
    fun setOrientation(orientation: DrawOrientation) =
        applyResolution(DrawCanvasEvent.SetOrientation(orientation))

    /**
     * Applique UN réglage de résolution : l'état est mis à jour tout de suite
     * (l'interface réagit sans attendre le réseau) et la cible est recalculée
     * par le PACK (`…/node-image/size`) — la requête précédente est annulée :
     * seule la dernière demande fait foi. Un réglage inchangé (ou normalisé à
     * la même valeur) ne déclenche aucune requête.
     */
    private fun applyResolution(event: DrawCanvasEvent) {
        val before = _state.value
        val after = reduceCanvas(before, event)
        if (after == before) return
        _state.value = after
        requestSize()
    }

    /** Demande la cible au pack pour les réglages courants (dernière demande gagne). */
    private fun requestSize() {
        val target = targets ?: return
        val resolution = _state.value.resolution
        dispatch(DrawCanvasEvent.SizeRequested)
        sizeJob?.cancel()
        sizeJob = viewModelScope.launch {
            val result = withContext(io) { api.size(target, resolution) }
            dispatch(
                when (result) {
                    is ApiResult.Ok -> DrawCanvasEvent.TargetResolved(result.value.first, result.value.second)
                    is ApiResult.HttpError -> DrawCanvasEvent.TargetFailed(
                        "Résolution indisponible (HTTP ${result.code})."
                    )
                    is ApiResult.Failure -> DrawCanvasEvent.TargetFailed(result.message)
                }
            )
        }
    }

    // ── gestes / outils ────────────────────────────────────────────────────

    fun strokeStart(point: DrawPoint) = dispatch(DrawCanvasEvent.StrokeStart(point))

    fun strokeMove(point: DrawPoint) = dispatch(DrawCanvasEvent.StrokeMove(point))

    fun strokeEnd() = dispatch(DrawCanvasEvent.StrokeEnd)

    fun undo() = dispatch(DrawCanvasEvent.Undo)

    fun redo() = dispatch(DrawCanvasEvent.Redo)

    /**
     * « Effacer tout » : le canvas devient VIDE — traits, images et piles
     * annuler/rétablir (voir [DrawCanvasEvent.Clear]).
     *
     * Les BITMAPS du magasin suivent : l'image de départ de la node et les
     * images importées sont libérées, sinon un rendu ou un envoi pourrait
     * encore les peindre. L'image de la session n'est PAS re-téléchargée : la
     * réouverture de la même session garde le canvas vidé.
     */
    fun clear() {
        dispatch(DrawCanvasEvent.Clear)
        _images.value = emptyMap()
    }

    fun selectTool(tool: DrawTool) = dispatch(DrawCanvasEvent.SelectTool(tool))

    fun selectColor(color: Int) = dispatch(DrawCanvasEvent.SelectColor(color))

    fun setBrush(brush: Float) = dispatch(DrawCanvasEvent.SetBrush(brush))

    /**
     * Couleur de FOND du canvas : elle est ENREGISTRÉE (préférences) et devient
     * le défaut des prochaines ouvertures du canvas.
     */
    fun selectPaper(color: Int) {
        val opaque = color or 0xFF000000.toInt()
        prefs.setDrawPaperColor(opaque)
        dispatch(DrawCanvasEvent.SetPaper(opaque))
    }

    /** « Fond transparent » : enregistré lui aussi, pour être conservé. */
    fun setTransparent(transparent: Boolean) {
        prefs.setDrawPaperTransparent(transparent)
        dispatch(DrawCanvasEvent.SetTransparent(transparent))
    }

    /** Taille du viewport du canvas (px écran) : ancrage du zoom (double-tap). */
    fun setViewport(width: Int, height: Int) {
        viewportW = width.toFloat().coerceAtLeast(0f)
        viewportH = height.toFloat().coerceAtLeast(0f)
    }

    /**
     * DOUBLE-TAP en mode Déplacer : image entière (fit) ↔ zoom 100 %, ancré sur
     * le point touché (le point double-cliqué reste sous le doigt).
     */
    fun toggleZoomAt(x: Float, y: Float) {
        val current = _state.value
        if (!current.hasSize || viewportW <= 0f || viewportH <= 0f) return
        val view = DrawCanvasGeometry.toggleZoom(
            viewportW = viewportW,
            viewportH = viewportH,
            canvasW = current.width,
            canvasH = current.height,
            view = DrawView(current.zoom, current.panX, current.panY),
            anchorX = x,
            anchorY = y,
        )
        dispatch(DrawCanvasEvent.SetView(view.zoom, view.panX, view.panY))
    }

    /** Bouton zoom de la barre de titre : même bascule, ancrée au centre du canvas. */
    fun toggleZoomCenter() = toggleZoomAt(viewportW / 2f, viewportH / 2f)

    fun toggleInputMode() {
        val next = if (_state.value.inputMode == DrawInputMode.DRAW) DrawInputMode.PAN else DrawInputMode.DRAW
        dispatch(DrawCanvasEvent.SetInputMode(next))
    }

    /** Pincement/glissement : la géométrie (pure) rend la nouvelle vue bornée. */
    fun transform(
        viewportW: Float,
        viewportH: Float,
        centroidX: Float,
        centroidY: Float,
        zoomFactor: Float,
        panDx: Float,
        panDy: Float,
    ) {
        val current = _state.value
        val view = DrawCanvasGeometry.transform(
            viewportW = viewportW,
            viewportH = viewportH,
            canvasW = current.width,
            canvasH = current.height,
            view = DrawView(current.zoom, current.panX, current.panY),
            centroidX = centroidX,
            centroidY = centroidY,
            zoomFactor = zoomFactor,
            panDx = panDx,
            panDy = panDy,
        )
        dispatch(DrawCanvasEvent.SetView(view.zoom, view.panX, view.panY))
    }

    fun zoomBy(factor: Float, viewportW: Float, viewportH: Float) = transform(
        viewportW = viewportW,
        viewportH = viewportH,
        centroidX = viewportW / 2f,
        centroidY = viewportH / 2f,
        zoomFactor = factor,
        panDx = 0f,
        panDy = 0f,
    )

    fun resetView() = dispatch(DrawCanvasEvent.ResetView)

    fun setResizeMode(mode: DrawResizeMode) = dispatch(DrawCanvasEvent.SetResizeMode(mode))

    fun togglePanel(panel: DrawPanel) = dispatch(DrawCanvasEvent.TogglePanel(panel))

    fun clearNotice() = dispatch(DrawCanvasEvent.ClearNotice)

    /**
     * Import d'une image dans le canvas (elle est posée PAR-DESSUS l'image de
     * départ, donc les traits dessinés ensuite passent devant elle).
     */
    fun importImage(bytes: ByteArray) {
        val state = _state.value
        if (!state.hasSize || state.sending) return
        viewModelScope.launch {
            val bitmap = withContext(io) { decode(bytes) }
            if (bitmap == null) {
                dispatch(DrawCanvasEvent.SendFailed("Image illisible : choisis un fichier PNG ou JPEG."))
                return@launch
            }
            val id = "img-${++importCounter}"
            _images.value = _images.value + (id to bitmap)
            dispatch(DrawCanvasEvent.ImageImported(id))
        }
    }

    // ── envoi ───────────────────────────────────────────────────────────────

    /**
     * Envoie le dessin : [export] fabrique le PNG (rasterisation du canvas, côté
     * Android) ; le POST multipart part ensuite sur le dispatcher IO.
     *
     * MULTI-ENVOI : la session n'est jamais consommée par un envoi. Après un
     * envoi réussi on reste sur le canvas (message discret « envoyé ») et
     * l'utilisateur redessine/renvoie autant de fois qu'il veut.
     */
    fun send(export: () -> ByteArray?) {
        val target = targets ?: return
        val current = _state.value
        if (current.sending || current.expired || !current.hasSize) return

        val png = try {
            export()
        } catch (e: Exception) {
            null
        }
        if (png == null || png.isEmpty()) {
            dispatch(
                DrawCanvasEvent.SendFailed(
                    "Image non générée (${current.width}×${current.height}) : réduis la résolution."
                )
            )
            return
        }

        // Mode INCONNU (`null`) : aucun `resize_mode` n'est envoyé, le pack
        // garde celui de sa node (l'écraser réécrirait le widget de la node).
        // Les SIX réglages de résolution, eux, partent TOUJOURS : c'est ce qui
        // synchronise la node (modèle, HD, budget, multiple, ratio,
        // orientation) au moment du « done » du dessin.
        val fields = DrawTransport.multipartFields(current.resizeMode, current.resolution.toSettings())
        dispatch(DrawCanvasEvent.SendStarted)
        sendJob?.cancel()
        sendJob = viewModelScope.launch {
            val result = withContext(io) { api.upload(target.uploadUrl, png, fields) }
            dispatch(
                when (result) {
                    is ApiResult.Ok -> DrawCanvasEvent.SendSucceeded
                    is ApiResult.HttpError -> DrawCanvasEvent.SendFailed(
                        uploadErrorMessage(result),
                        expired = result.code == 410 || result.code == 404,
                    )
                    is ApiResult.Failure -> DrawCanvasEvent.SendFailed(result.message)
                }
            )
        }
    }

    private fun uploadErrorMessage(error: ApiResult.HttpError): String = when (error.code) {
        410 -> "Session de dessin terminée ou expirée (410) : relance la node pour un nouveau QR code."
        404 -> "Session de dessin introuvable (404) : la node a-t-elle été fermée ?"
        413 -> "Image trop volumineuse pour le serveur (413)."
        else -> "Envoi refusé : ${error.message} (HTTP ${error.code})"
    }

    // ── interne ─────────────────────────────────────────────────────────────

    private fun dispatch(event: DrawCanvasEvent) {
        _state.value = reduceCanvas(_state.value, event)
    }

    /**
     * Fond enregistré dans les préférences, ou le défaut historique (brun pastel
     * #E6D5BC) : une valeur absente ou illisible retombe sur le défaut.
     */
    private fun storedPaper(): Int =
        prefs.getDrawPaperColor() ?: DrawCanvas.DEFAULT_PAPER_COLOR
}
