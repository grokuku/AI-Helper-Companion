package com.aih.companion.feature.draw

import java.util.Locale

/**
 * Options de RÉSOLUTION du canvas natif — MIROIR EXACT des widgets de la node
 * ComfyUI ``AIHImageCanvas`` (``nodes/holaf_image_canvas.py``), elle-même
 * reprise de la Resolution Preset v2 (``nodes/holaf_resolution_preset_v2.py``).
 *
 * SOURCE UNIQUE côté pack : ``aih/node_image.py`` (``resolution_input_specs``,
 * ``ratio_options``, ``aspect_ratio_default``, ``RESIZE_MODES``). L'app ne
 * recalcule JAMAIS une dimension : elle envoie ces réglages à
 * ``GET …/node-image/size`` et affiche la cible rendue par le pack. Les listes
 * ci-dessous sont donc recopiées À L'IDENTIQUE (mêmes valeurs, mêmes libellés
 * que sur la node) et verrouillées par les tests.
 */
object DrawResolutionOptions {

    /** ``MODEL_OPTIONS`` de la v2 (ordre du COMBO de la node). */
    val MODELS: List<String> = listOf(
        "SD1.5",
        "SDXL",
        "FLUX",
        "Z-Image",
        "Ideogram4",
        "Krea2 Turbo",
        "Nucleus-Image",
        "Qwen",
        "Megapixels",
    )

    /** Mode « budget en mégapixels » : la cible est calculée, pas tabulée. */
    const val MODEL_MEGAPIXELS: String = "Megapixels"

    /** Défaut du widget ``model_type`` (``INPUT_TYPES`` de la v2). */
    const val DEFAULT_MODEL: String = "SDXL"

    /**
     * Modèles qui exposent une variante HD dans la table du pack (``HD_MAP``).
     * Pour les autres, `use_hd` est silencieusement ignoré par la node.
     */
    val HD_MODELS: Set<String> = setOf("FLUX", "Z-Image", "Ideogram4", "Krea2 Turbo")

    /** Bornes du widget ``megapixels`` (FLOAT 0.25 → 64.00, pas 0.01). */
    const val MIN_MEGAPIXELS: Float = 0.25f
    const val MAX_MEGAPIXELS: Float = 64f
    const val DEFAULT_MEGAPIXELS: Float = 2.5f

    /**
     * Budgets proposés en accès rapide (le curseur permet les valeurs
     * intermédiaires : la plage du pack va de 0,25 à 64 Mpx).
     */
    val MEGAPIXEL_PRESETS: List<Float> = listOf(
        0.25f, 0.5f, 1f, 2f, 2.5f, 4f, 8f, 16f, 32f, 64f,
    )

    /** ``multiple_of`` : COMBO de la v2, défaut 16. */
    val MULTIPLES: List<Int> = listOf(8, 16, 32, 64)
    const val DEFAULT_MULTIPLE: Int = 16

    /**
     * ``FIVE_RATIOS`` : les cinq ratios de la node (forme PORTRAIT), SANS
     * « Random » — la cible d'édition doit rester stable (``ratio_options``).
     */
    val ASPECT_RATIOS: List<String> = listOf("9:16", "2:3", "3:4", "4:5", "1:1")

    /** Défaut du widget ``aspect_ratio`` (``aspect_ratio_default`` du pack). */
    const val DEFAULT_ASPECT_RATIO: String = "3:4"

    /** Libellé d'un budget Mpx : « 2,5 », « 64 », « 0,25 » (virgule française). */
    fun megapixelsLabel(value: Float): String =
        formatMegapixels(value).replace('.', ',')

    /** Valeur texte d'un budget Mpx pour le pack (point décimal, zéros inutiles ôtés). */
    fun formatMegapixels(value: Float): String {
        val rounded = (Math.round(value * 100f) / 100f)
        val text = String.format(Locale.US, "%.2f", rounded)
        return text.trimEnd('0').trimEnd('.')
    }
}

/**
 * Orientation de la cible — miroir du widget booléen ``orientation`` de la node
 * (`false` = portrait, `true` = paysage). Le ratio reste celui de la forme
 * portrait : le pack choisit la clé portrait ou paysage selon ce drapeau.
 */
enum class DrawOrientation(val landscape: Boolean, val label: String) {
    PORTRAIT(false, "Portrait"),
    LANDSCAPE(true, "Paysage");

    companion object {
        fun of(landscape: Boolean): DrawOrientation = if (landscape) LANDSCAPE else PORTRAIT
    }
}

/**
 * Les SIX réglages de résolution de la node (``RESOLUTION_WIDGETS`` +
 * ``aspect_ratio``), tels que l'utilisateur les choisit dans l'overlay.
 *
 * Immuable et sans dépendance Android : testable en JVM. La CIBLE (largeur ×
 * hauteur) n'est jamais déduite ici — elle vient de ``GET …/node-image/size``
 * (voir [DrawTransport.sizeUrl]).
 */
data class DrawResolutionSettings(
    val modelType: String = DrawResolutionOptions.DEFAULT_MODEL,
    val useHd: Boolean = false,
    val megapixels: Float = DrawResolutionOptions.DEFAULT_MEGAPIXELS,
    val multipleOf: Int = DrawResolutionOptions.DEFAULT_MULTIPLE,
    val aspectRatio: String = DrawResolutionOptions.DEFAULT_ASPECT_RATIO,
    val orientation: DrawOrientation = DrawOrientation.PORTRAIT,
) {
    /** Vrai en mode « budget en mégapixels » (ni HD, ni table de modèle). */
    val isMegapixels: Boolean get() = modelType == DrawResolutionOptions.MODEL_MEGAPIXELS

    /**
     * Vrai si le modèle choisi a une variante HD dans la table du pack. Faux
     * pour les modèles sans variante (le pack ignore alors `use_hd`) et en mode
     * Megapixels (le budget remplace la table).
     */
    val hdAvailable: Boolean
        get() = !isMegapixels && modelType in DrawResolutionOptions.HD_MODELS

    /**
     * Les six réglages au format TEXTE attendu par le pack — même contrat que
     * les champs texte du multipart et que la query de `/node-image/size`
     * (`use_hd`/`orientation` en `true`/`false`, budget à point décimal).
     */
    fun toSettings(): Map<String, String> = linkedMapOf(
        "model_type" to modelType,
        "use_hd" to if (useHd) "true" else "false",
        "megapixels" to DrawResolutionOptions.formatMegapixels(megapixels),
        "multiple_of" to multipleOf.toString(),
        "aspect_ratio" to aspectRatio,
        "orientation" to if (orientation.landscape) "true" else "false",
    )

    /** Normalise les valeurs (bornes du pack) et retombe sur les défauts. */
    fun normalized(): DrawResolutionSettings = DrawResolutionSettings(
        modelType = modelType.trim().takeIf { it in DrawResolutionOptions.MODELS }
            ?: DrawResolutionOptions.DEFAULT_MODEL,
        useHd = useHd,
        megapixels = if (megapixels.isNaN()) {
            DrawResolutionOptions.DEFAULT_MEGAPIXELS
        } else {
            megapixels.coerceIn(
                DrawResolutionOptions.MIN_MEGAPIXELS,
                DrawResolutionOptions.MAX_MEGAPIXELS,
            )
        },
        multipleOf = multipleOf.takeIf { it in DrawResolutionOptions.MULTIPLES }
            ?: DrawResolutionOptions.DEFAULT_MULTIPLE,
        aspectRatio = aspectRatio.trim().takeIf { it in DrawResolutionOptions.ASPECT_RATIOS }
            ?: DrawResolutionOptions.DEFAULT_ASPECT_RATIO,
        orientation = orientation,
    )

    companion object {
        /**
         * Relit les réglages d'une session (``settings`` de
         * `GET …/draw-session/<jeton>`) — TOLÉRANT : une clé absente ou une
         * valeur hors liste retombe sur le défaut de la node (le pack fait de
         * même : modèle inconnu → SDXL, ratio inconnu → 1:1/3:4).
         */
        fun fromSettings(settings: Map<String, String?>): DrawResolutionSettings {
            fun text(name: String): String = settings[name]?.trim().orEmpty()
            return DrawResolutionSettings(
                modelType = text("model_type"),
                useHd = bool(text("use_hd"), false),
                megapixels = text("megapixels").toFloatOrNull()
                    ?: DrawResolutionOptions.DEFAULT_MEGAPIXELS,
                multipleOf = text("multiple_of").toDoubleOrNull()?.toInt()
                    ?: DrawResolutionOptions.DEFAULT_MULTIPLE,
                aspectRatio = text("aspect_ratio"),
                orientation = DrawOrientation.of(bool(text("orientation"), false)),
            ).normalized()
        }

        /** Mots admis par le pack pour un booléen (`_TRUE_WORDS`/`_FALSE_WORDS`). */
        private fun bool(raw: String, fallback: Boolean): Boolean {
            val text = raw.trim().lowercase(Locale.ROOT)
            if (text.isEmpty()) return fallback
            return when (text) {
                "1", "true", "yes", "on", "y", "t" -> true
                "0", "false", "no", "off", "n", "f" -> false
                else -> fallback
            }
        }
    }
}
