package com.aih.companion.feature.draw

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import java.io.ByteArrayOutputStream

/**
 * Rendu (Android) du canvas de dessin : MÊME code pour l'écran et pour l'export
 * PNG — ce que l'utilisateur voit est exactement ce qui part vers ComfyUI.
 *
 * Ordre de composition :
 *
 *  1. la feuille : à l'écran un DAMIER DE TRANSPARENCE quand « fond transparent »
 *     est actif (il montre où le dessin est transparent), sinon un fond PLEIN
 *     [DrawCanvasState.paper] (brun pastel clair #E6D5BC par défaut, choisi par
 *     l'utilisateur et enregistré dans les préférences) ; à l'export, le fond
 *     plein est peint (alpha OPAQUE) sauf si « fond transparent » est actif —
 *     le damier n'est JAMAIS exporté ;
 *  2. l'image de départ (image courante de la node) ajustée « contain » au
 *     canvas — jamais gommée : c'est le fond ;
 *  3. un calque « encre » (saveLayer) qui porte les images importées puis les
 *     traits : la gomme (`PorterDuff.Mode.CLEAR`) n'efface QUE ce calque.
 *
 * Toutes les coordonnées des traits sont NORMALISÉES (0..1) : elles sont
 * multipliées par la taille du canvas au moment du rendu, donc un changement de
 * résolution ne déforme rien.
 */
object DrawCanvasRender {

    /** Identifiant de l'image de départ dans le magasin d'images du view model. */
    const val BACKGROUND_ID = DRAW_BACKGROUND_ID

    /** Côté maximal d'une image décodée (borne mémoire : un téléphone photo 12 Mpx). */
    const val MAX_DECODE_SIDE = 2048

    private val IMAGE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)
    private val CLEAR = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    /**
     * Damier de TRANSPARENCE derrière le canvas (AFFICHAGE seulement — jamais
     * exporté dans le PNG) : carreaux gris/blanc alternés, en coordonnées du
     * canvas (il suit donc le zoom et le déplacement avec le dessin).
     */
    fun drawCheckerboard(canvas: Canvas, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val cell = DrawCanvas.checkerCell(width, height)
        val paint = try {
            Paint().apply {
                shader = android.graphics.BitmapShader(
                    checkerTile(cell),
                    android.graphics.Shader.TileMode.REPEAT,
                    android.graphics.Shader.TileMode.REPEAT,
                )
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
        if (paint == null) {
            // Repli sans shader (allocation impossible) : fond clair uni.
            canvas.drawColor(DrawCanvas.CHECKER_LIGHT)
            return
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    /** Motif 2×2 carreaux (répété par le [BitmapShader]) — mis en cache par taille. */
    private fun checkerTile(cell: Int): Bitmap {
        val cached = tileCache
        if (cached != null && tileCell == cell) return cached
        val tile = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888)
        val painter = Canvas(tile)
        val light = Paint().apply { color = DrawCanvas.CHECKER_LIGHT }
        val dark = Paint().apply { color = DrawCanvas.CHECKER_DARK }
        val side = (cell * 2).toFloat()
        painter.drawRect(0f, 0f, side, side, light)
        painter.drawRect(0f, 0f, cell.toFloat(), cell.toFloat(), dark)
        painter.drawRect(cell.toFloat(), cell.toFloat(), side, side, dark)
        tileCache = tile
        tileCell = cell
        return tile
    }

    @Volatile
    private var tileCache: Bitmap? = null

    @Volatile
    private var tileCell: Int = 0

    /**
     * Décode des octets d'image en bitmap ARGB_8888 sous-échantillonné pour ne
     * jamais dépasser [maxSide] (photo de téléphone de plusieurs dizaines de Mpx).
     */
    fun decode(bytes: ByteArray, maxSide: Int = MAX_DECODE_SIDE): Bitmap? {
        if (bytes.isEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Dessine le canvas dans son repère « image » (0,0 → width,height).
     *
     * @param paper vrai pour peindre le fond PLEIN [DrawCanvasState.paper] (brun
     *   pastel clair par défaut, alpha opaque) ; faux pour laisser le fond
     *   transparent (le damier de l'écran reste alors visible, et l'export garde
     *   l'alpha).
     */
    fun render(canvas: Canvas, state: DrawCanvasState, images: Map<String, Bitmap>, paper: Boolean) {
        val width = state.width
        val height = state.height
        if (width <= 0 || height <= 0) return
        val save = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        if (paper) canvas.drawColor(state.paper or 0xFF000000.toInt())

        state.background?.let { id -> images[id]?.let { drawFitted(canvas, it, width, height) } }

        // Calque « encre » : la gomme (CLEAR) ne perce QUE ce calque.
        canvas.saveLayer(null, null)
        for (id in state.images) images[id]?.let { drawFitted(canvas, it, width, height) }
        drawStrokes(canvas, state, width, height)
        canvas.restore()
        canvas.restoreToCount(save)
    }

    /**
     * Exporte le canvas en PNG (ARGB_8888, `null` si l'allocation échoue).
     *
     * Le fond est PLEIN ([DrawCanvasState.paper], brun pastel clair par défaut,
     * alpha opaque) ; il reste transparent seulement si l'utilisateur a activé
     * « fond transparent ». Le damier de transparence n'est JAMAIS exporté
     * (c'est un affichage).
     */
    fun exportPng(state: DrawCanvasState, images: Map<String, Bitmap>): ByteArray? {
        val width = state.width
        val height = state.height
        if (width <= 0 || height <= 0) return null
        if (width.toLong() * height > DrawCanvas.MAX_PIXELS) return null
        val bitmap = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (e: OutOfMemoryError) {
            return null
        } catch (e: Exception) {
            return null
        }
        return try {
            render(Canvas(bitmap), state, images, paper = !state.transparent)
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) null else out.toByteArray()
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: Exception) {
            null
        } finally {
            bitmap.recycle()
        }
    }

    // ── interne ────────────────────────────────────────────────────────────

    private fun drawStrokes(canvas: Canvas, state: DrawCanvasState, width: Int, height: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        for (stroke in state.strokes) {
            val points = stroke.points
            if (points.isEmpty()) continue
            val thickness = (stroke.width * width).coerceAtLeast(1f)
            paint.strokeWidth = thickness
            if (stroke.eraser) {
                paint.xfermode = CLEAR
                paint.color = android.graphics.Color.BLACK
                dot.xfermode = CLEAR
                dot.color = android.graphics.Color.BLACK
            } else {
                paint.xfermode = null
                paint.color = stroke.color
                dot.xfermode = null
                dot.color = stroke.color
            }
            if (points.size == 1) {
                val point = points[0]
                canvas.drawCircle(point.x * width, point.y * height, thickness / 2f, dot)
            } else {
                val path = Path()
                path.moveTo(points[0].x * width, points[0].y * height)
                for (index in 1 until points.size) {
                    path.lineTo(points[index].x * width, points[index].y * height)
                }
                canvas.drawPath(path, paint)
            }
        }
    }

    /** Ajuste l'image dans le canvas (« contain », centrée) — aucune déformation. */
    private fun drawFitted(canvas: Canvas, bitmap: Bitmap, width: Int, height: Int) {
        val sourceWidth = bitmap.width
        val sourceHeight = bitmap.height
        if (sourceWidth <= 0 || sourceHeight <= 0) return
        val scale = minOf(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        val targetWidth = sourceWidth * scale
        val targetHeight = sourceHeight * scale
        val left = (width - targetWidth) / 2f
        val top = (height - targetHeight) / 2f
        canvas.drawBitmap(
            bitmap,
            null,
            RectF(left, top, left + targetWidth, top + targetHeight),
            IMAGE_PAINT,
        )
    }
}
