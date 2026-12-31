package com.aih.companion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Icônes de l'application, PORTÉES de la brique `holaf-icons.js` de
 * `/projects/holaf-lib` (v0.1.12) : le set holaf est la SOURCE DE VÉRITÉ des
 * icônes de l'écosystème (style « feather » : viewBox 24×24, trait 2,
 * `fill="none"`, `stroke=currentColor`, extrémités et jonctions arrondies).
 *
 * Pourquoi un portage : aucune dépendance nouvelle n'est ajoutée, le set porte
 * des icônes absentes de Material (main / déplacement du canvas, épaisseur de
 * trait), et le rendu reste celui de holaf. Chaque `ImageVector` reprend les
 * `d` SVG **à l'identique** ; seules les formes non-`<path>` du SVG (cercle,
 * ligne, rect, polyline) ont été converties en `d` équivalent — aucune
 * géométrie n'est modifiée.
 *
 * La couleur vient du `tint` de `Icon(...)` : les tracés sont déclarés en noir
 * et la teinte de l'icône les recolore, comme le `currentColor` du SVG.
 */
object HolafIcons {

    /** `image` (§2 de README-holaf-icons.md). */
    val Image: ImageVector by lazy {
        icon(
            "image",
            HolafPath("M5 3H19A2 2 0 0 1 21 5V19A2 2 0 0 1 19 21H5A2 2 0 0 1 3 19V5A2 2 0 0 1 5 3Z", filled = false),
            HolafPath("M7 8.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0 -3 0", filled = false),
            HolafPath("M21 15L16 10L5 21", filled = false),
        )
    }

    /** `message-square` (§2 de README-holaf-icons.md). */
    val MessageSquare: ImageVector by lazy {
        icon(
            "message-square",
            HolafPath("M22 17a2 2 0 0 1-2 2H6.828a2 2 0 0 0-1.414.586l-2.202 2.202A.71.71 0 0 1 2 21.286V5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2z", filled = false),
        )
    }

    /** `pencil` (§2 de README-holaf-icons.md). */
    val Pencil: ImageVector by lazy {
        icon(
            "pencil",
            HolafPath("M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7", filled = false),
            HolafPath("M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z", filled = false),
        )
    }

    /** `activity` (§2 de README-holaf-icons.md). */
    val Activity: ImageVector by lazy {
        icon(
            "activity",
            HolafPath("M22 12h-2.48a2 2 0 0 0-1.93 1.46l-2.35 8.36a.25.25 0 0 1-.48 0L9.24 2.18a.25.25 0 0 0-.48 0l-2.35 8.36A2 2 0 0 1 4.49 12H2", filled = false),
        )
    }

    /** `gear` (§2 de README-holaf-icons.md). */
    val Gear: ImageVector by lazy {
        icon(
            "gear",
            HolafPath("M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", filled = false),
            HolafPath("M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z", filled = false),
        )
    }

    /** `hand` (§2 de README-holaf-icons.md). */
    val Hand: ImageVector by lazy {
        icon(
            "hand",
            HolafPath("M18 11V6a2 2 0 0 0-2-2a2 2 0 0 0-2 2m0 4V4a2 2 0 0 0-2-2a2 2 0 0 0-2 2v2m0 4.5V6a2 2 0 0 0-2-2a2 2 0 0 0-2 2v8", filled = false),
            HolafPath("M18 8a2 2 0 1 1 4 0v6a8 8 0 0 1-8 8h-2c-2.8 0-4.5-.86-5.99-2.34l-3.6-3.6a2 2 0 0 1 2.83-2.82L7 15", filled = false),
        )
    }

    /** `eraser` (§2 de README-holaf-icons.md). */
    val Eraser: ImageVector by lazy {
        icon(
            "eraser",
            HolafPath("M21 21H8a2 2 0 0 1-1.42-.587l-3.994-3.999a2 2 0 0 1 0-2.828l10-10a2 2 0 0 1 2.829 0l5.999 6a2 2 0 0 1 0 2.828L12.834 21m-7.752-9.91l8.828 8.828", filled = false),
        )
    }

    /** `line-weight` (§2 de README-holaf-icons.md). */
    val LineWeight: ImageVector by lazy {
        icon(
            "line-weight",
            HolafPath("M4 5H20A1 1 0 0 1 21 6A1 1 0 0 1 20 7H4A1 1 0 0 1 3 6A1 1 0 0 1 4 5Z", filled = true),
            HolafPath("M4.75 11H19.25A1.75 1.75 0 0 1 21 12.75A1.75 1.75 0 0 1 19.25 14.5H4.75A1.75 1.75 0 0 1 3 12.75A1.75 1.75 0 0 1 4.75 11Z", filled = true),
            HolafPath("M5.5 18H18.5A2.5 2.5 0 0 1 21 20.5A2.5 2.5 0 0 1 18.5 23H5.5A2.5 2.5 0 0 1 3 20.5A2.5 2.5 0 0 1 5.5 18Z", filled = true),
        )
    }

    /** `palette` (§2 de README-holaf-icons.md). */
    val Palette: ImageVector by lazy {
        icon(
            "palette",
            HolafPath("M13 6.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0", filled = true),
            HolafPath("M17 10.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0", filled = true),
            HolafPath("M8 7.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0", filled = true),
            HolafPath("M6 12.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0", filled = true),
            HolafPath("M12 2C6.5 2 2 6.5 2 12s4.5 10 10 10c.926 0 1.648-.746 1.648-1.688 0-.437-.18-.835-.437-1.125-.29-.289-.438-.652-.438-1.125a1.64 1.64 0 0 1 1.668-1.668h1.996c3.051 0 5.555-2.503 5.555-5.554C21.965 6.012 17.461 2 12 2z", filled = false),
        )
    }

    /** `maximize` (§2 de README-holaf-icons.md). */
    val Maximize: ImageVector by lazy {
        icon(
            "maximize",
            HolafPath("M8 3H5a2 2 0 0 0-2 2v3m18 0V5a2 2 0 0 0-2-2h-3m0 18h3a2 2 0 0 0 2-2v-3M3 16v3a2 2 0 0 0 2 2h3", filled = false),
        )
    }

    /** `undo-2` (§2 de README-holaf-icons.md). */
    val Undo2: ImageVector by lazy {
        icon(
            "undo-2",
            HolafPath("M9 14 4 9l5-5", filled = false),
            HolafPath("M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5a5.5 5.5 0 0 1-5.5 5.5H11", filled = false),
        )
    }

    /** `redo-2` (§2 de README-holaf-icons.md). */
    val Redo2: ImageVector by lazy {
        icon(
            "redo-2",
            HolafPath("m15 14 5-5-5-5", filled = false),
            HolafPath("M20 9H9.5A5.5 5.5 0 0 0 4 14.5A5.5 5.5 0 0 0 9.5 20H13", filled = false),
        )
    }

    /** `send` (§2 de README-holaf-icons.md). */
    val Send: ImageVector by lazy {
        icon(
            "send",
            HolafPath("M14.536 21.686a.5.5 0 0 0 .937-.024l6.5-19a.496.496 0 0 0-.635-.635l-19 6.5a.5.5 0 0 0-.024.937l7.93 3.18a2 2 0 0 1 1.112 1.11z", filled = false),
            HolafPath("m21.854 2.147-10.94 10.939", filled = false),
        )
    }

    /** `zoom-in` (§2 de README-holaf-icons.md). */
    val ZoomIn: ImageVector by lazy {
        icon(
            "zoom-in",
            HolafPath("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", filled = false),
            HolafPath("M21 21L16.65 16.65", filled = false),
            HolafPath("M11 8L11 14", filled = false),
            HolafPath("M8 11L14 11", filled = false),
        )
    }

    /** `zoom-out` (§2 de README-holaf-icons.md). */
    val ZoomOut: ImageVector by lazy {
        icon(
            "zoom-out",
            HolafPath("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", filled = false),
            HolafPath("M21 21L16.65 16.65", filled = false),
            HolafPath("M8 11L14 11", filled = false),
        )
    }

    /** `upload` (§2 de README-holaf-icons.md). */
    val Upload: ImageVector by lazy {
        icon(
            "upload",
            HolafPath("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", filled = false),
            HolafPath("M17 8L12 3L7 8", filled = false),
            HolafPath("M12 3L12 15", filled = false),
        )
    }

    /** `trash-2` (§2 de README-holaf-icons.md). */
    val Trash2: ImageVector by lazy {
        icon(
            "trash-2",
            HolafPath("M10 11v6m4-6v6m5-11v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2", filled = false),
        )
    }

    /** `x` (§2 de README-holaf-icons.md). */
    val X: ImageVector by lazy {
        icon(
            "x",
            HolafPath("M18 6L6 18", filled = false),
            HolafPath("M6 6L18 18", filled = false),
        )
    }

    /** `rotate-ccw` (§2 de README-holaf-icons.md) — pivot de l'orientation du canvas. */
    val RotateCcw: ImageVector by lazy {
        icon(
            "rotate-ccw",
            HolafPath("M3 12a9 9 0 1 0 9-9a9.75 9.75 0 0 0-6.74 2.74L3 8", filled = false),
            HolafPath("M3 3v5h5", filled = false),
        )
    }

    /**
     * Construit un [ImageVector] 24×24 à partir de tracés SVG : un [HolafPath]
     * plein porte le `fill="currentColor"` du SVG, sinon c'est un trait de 2
     * (`stroke-width="2"` du wrapper holaf, extrémités et jonctions arrondies).
     */
    private fun icon(name: String, vararg paths: HolafPath): ImageVector {
        val builder = ImageVector.Builder(
            name = "holaf.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        for (path in paths) {
            val nodes = PathParser().parsePathString(path.data).toNodes()
            if (path.filled) {
                builder.addPath(pathData = nodes, fill = SolidColor(Color.Black))
            } else {
                builder.addPath(
                    pathData = nodes,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 2f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }
        return builder.build()
    }
}

/** Un tracé du set holaf : son `d` SVG et s'il est PLEIN (au lieu d'un trait). */
private class HolafPath(val data: String, val filled: Boolean = false)
