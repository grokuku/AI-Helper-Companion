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
 *  1. la feuille (blanc visible à l'écran ; à l'export, blanc UNIQUEMENT si
 *     « fond transparent » est décoché) ;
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
     * @param paper vrai pour peindre la feuille blanche (affichage) ; faux pour
     *   laisser le fond transparent (export PNG d'un masque).
     */
    fun render(canvas: Canvas, state: DrawCanvasState, images: Map<String, Bitmap>, paper: Boolean) {
        val width = state.width
        val height = state.height
        if (width <= 0 || height <= 0) return
        val save = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        if (paper) canvas.drawColor(android.graphics.Color.WHITE)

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
     * Le fond est transparent sauf si l'utilisateur a décoché « fond transparent ».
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
