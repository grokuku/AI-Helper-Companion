package com.aih.companion.feature.draw

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.net.ApiResult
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
 *     image, le canvas s'ouvre vierge), puis lire la cible + les réglages ;
 *  2. dispatcher les gestes de l'écran vers le reducer ;
 *  3. envoyer le PNG en multipart (une session peut servir PLUSIEURS FOIS :
 *     après un envoi réussi on reste sur le canvas et on peut redessiner).
 *
 * @param decode décodeur d'image injecté (les tests JVM passent `{ null }` :
 *   `BitmapFactory` n'existe pas hors Android).
 */
class DrawCanvasViewModel(
    private val api: DrawCanvasApi,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val decode: (ByteArray) -> Bitmap? = { DrawCanvasRender.decode(it) },
) : ViewModel() {

    private val _state = MutableStateFlow(DrawCanvasState())
    val state: StateFlow<DrawCanvasState> = _state.asStateFlow()

    /** Images du canvas : image de départ ([DRAW_BACKGROUND_ID]) + images importées. */
    private val _images = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val images: StateFlow<Map<String, Bitmap>> = _images.asStateFlow()

    private var targets: DrawTargets? = null
    private var openedUrl: String? = null
    private var loadJob: Job? = null
    private var sendJob: Job? = null
    private var importCounter = 0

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
        importCounter = 0
        _images.value = emptyMap()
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

        // 2) Cible + réglages de la node (session en direct, taille par défaut
        //    derrière le relais).
        val info = when (val session = api.session(target)) {
            is ApiResult.Ok -> session.value
            is ApiResult.HttpError -> return DrawCanvasEvent.SessionFailed(
                DrawSessionOutcome.HttpError(session.code, session.reason, session.message)
            )
            is ApiResult.Failure -> return DrawCanvasEvent.SessionFailed(
                DrawSessionOutcome.NetworkError(session.message)
            )
        }

        // 3) L'image de la session devient le FOND du canvas (l'utilisateur
        //    dessine par-dessus). Illisible ⇒ canvas vierge, jamais une erreur.
        val background = imageBytes?.let { bytes ->
            decode(bytes)?.let { bitmap ->
                _images.value = mapOf(DRAW_BACKGROUND_ID to bitmap)
                DRAW_BACKGROUND_ID
            }
        }

        return DrawCanvasEvent.SessionReady(
            width = info.width,
            height = info.height,
            resizeMode = info.resizeMode,
            settings = info.settings,
            background = background,
        )
    }

    // ── gestes / outils ────────────────────────────────────────────────────

    fun strokeStart(point: DrawPoint) = dispatch(DrawCanvasEvent.StrokeStart(point))

    fun strokeMove(point: DrawPoint) = dispatch(DrawCanvasEvent.StrokeMove(point))

    fun strokeEnd() = dispatch(DrawCanvasEvent.StrokeEnd)

    fun undo() = dispatch(DrawCanvasEvent.Undo)

    fun redo() = dispatch(DrawCanvasEvent.Redo)

    fun clear() = dispatch(DrawCanvasEvent.Clear)

    fun selectTool(tool: DrawTool) = dispatch(DrawCanvasEvent.SelectTool(tool))

    fun selectColor(color: Int) = dispatch(DrawCanvasEvent.SelectColor(color))

    fun setBrush(brush: Float) = dispatch(DrawCanvasEvent.SetBrush(brush))

    fun setTransparent(transparent: Boolean) = dispatch(DrawCanvasEvent.SetTransparent(transparent))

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

    fun setCanvasSize(width: Int, height: Int) = dispatch(DrawCanvasEvent.SetCanvasSize(width, height))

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

        val fields = DrawTransport.multipartFields(current.resizeMode, current.settings)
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
}
