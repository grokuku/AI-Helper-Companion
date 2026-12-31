package com.aih.companion.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Habillage de l'application : SIX thèmes M3 — 3 sombres et leurs 3 équivalents
 * clairs (palettes du mockup validé `tmp/mockup_themes.html`, ratios WCAG
 * mesurés : texte ≥ 4.5:1 partout, `primary` ≥ 5.8:1 sur les barres).
 *
 *  - « Minuit »  : bleu nuit indigo, accent azur ;
 *  - « Ardoise » : gris ardoise neutre, accent ambre cuivré ;
 *  - « Carbone » : noir neutre, accent menthe émeraude.
 *
 * L'ancien thème Solarized dark est SUPPRIMÉ : il n'y a plus de palette par
 * défaut hors de ces six-là.
 *
 * Ce que le mockup apporte en plus des couleurs (voir [AihZones]) : une échelle
 * tonale `surfaceContainer` à 5 paliers (les barres et la zone de contenu
 * prennent des paliers DIFFÉRENTS, la séparation ne dépend plus de la teinte),
 * un trait de 1 dp `outlineVariant` à chaque jointure et un indicateur d'onglet
 * actif en `primaryContainer`.
 */

/**
 * Couleurs des ZONES de l'interface (barres / contenu / carte), dérivées du
 * thème courant — paliers tonaux du mockup :
 *
 *  - sombre : barres = `surfaceContainer`, contenu = `surfaceContainerLowest`
 *    (le palier le plus ÉLOIGNÉ des barres), carte = `surfaceContainerHighest` ;
 *  - clair  : barres = `surfaceContainerLowest`, contenu =
 *    `surfaceContainerHighest`, carte = `surfaceContainerLowest`.
 *
 * La barre d'outils du dessin est toujours sur `surfaceContainerHigh`.
 */
data class AihZones(
    /** Barre de titre, barre d'onglets, fond sous les barres système. */
    val bars: Color,
    /** Zone de contenu (derrière le canvas de dessin). */
    val content: Color,
    /** Barre d'outils basse du dessin (48 dp). */
    val toolbar: Color,
    /** Cartes et overlays posés sur le contenu. */
    val card: Color,
    /** Trait de 1 dp entre deux zones (`outlineVariant`). */
    val divider: Color,
)

/**
 * Rôles M3 d'un thème (hex du mockup). Trois rôles absents du mockup sont
 * dérivés dans [AihPalette.toScheme] : `tertiary` (= `secondary`), les
 * conteneurs d'erreur et les surfaces « inverses ».
 */
private class AihPalette(
    val background: Long,
    val onSurface: Long,
    val onSurfaceVariant: Long,
    val surfaceVariant: Long,
    val scLowest: Long,
    val scLow: Long,
    val sc: Long,
    val scHigh: Long,
    val scHighest: Long,
    val outline: Long,
    val outlineVariant: Long,
    val primary: Long,
    val onPrimary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val onSecondary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val error: Long,
    val onError: Long,
)

/** Palettes des six thèmes (valeurs EXACTES de `tmp/mockup_themes.html`). */
private object AihPalettes {

    val minuitDark = AihPalette(
        background = 0xFF090C16,
        onSurface = 0xFFE7EBF7,
        onSurfaceVariant = 0xFFB9C2DC,
        surfaceVariant = 0xFF232B44,
        scLowest = 0xFF04060C,
        scLow = 0xFF10152A,
        sc = 0xFF171E33,
        scHigh = 0xFF202840,
        scHighest = 0xFF2A3350,
        outline = 0xFF6C7A9E,
        outlineVariant = 0xFF303A56,
        primary = 0xFF7CC7FF,
        onPrimary = 0xFF00263A,
        primaryContainer = 0xFF00496B,
        onPrimaryContainer = 0xFFC7E7FF,
        secondary = 0xFFC0B3FF,
        onSecondary = 0xFF231A50,
        secondaryContainer = 0xFF3A3183,
        onSecondaryContainer = 0xFFE6DEFF,
        error = 0xFFFF8A80,
        onError = 0xFF4A0500,
    )

    val minuitLight = AihPalette(
        background = 0xFFEAEFF9,
        onSurface = 0xFF141926,
        onSurfaceVariant = 0xFF48516B,
        surfaceVariant = 0xFFE4EAF6,
        scLowest = 0xFFFFFFFF,
        scLow = 0xFFF6F9FE,
        sc = 0xFFEEF3FC,
        scHigh = 0xFFE6ECF8,
        scHighest = 0xFFD3DCEE,
        outline = 0xFF6C7691,
        outlineVariant = 0xFFBFC7DB,
        primary = 0xFF0B63C5,
        onPrimary = 0xFFFFFFFF,
        primaryContainer = 0xFFCFE2FF,
        onPrimaryContainer = 0xFF001B3C,
        secondary = 0xFF5A5FA8,
        onSecondary = 0xFFFFFFFF,
        secondaryContainer = 0xFFE1E0FF,
        onSecondaryContainer = 0xFF16164A,
        error = 0xFFB3261E,
        onError = 0xFFFFFFFF,
    )

    val ardoiseDark = AihPalette(
        background = 0xFF131517,
        onSurface = 0xFFEAEDF0,
        onSurfaceVariant = 0xFFB5BDC5,
        surfaceVariant = 0xFF282D33,
        scLowest = 0xFF090B0C,
        scLow = 0xFF191C1F,
        sc = 0xFF22262B,
        scHigh = 0xFF2B3137,
        scHighest = 0xFF353C44,
        outline = 0xFF7B848D,
        outlineVariant = 0xFF3D454C,
        primary = 0xFFFFB454,
        onPrimary = 0xFF3A2000,
        primaryContainer = 0xFF5C3A00,
        onPrimaryContainer = 0xFFFFDDB0,
        secondary = 0xFFC9B79C,
        onSecondary = 0xFF33291A,
        secondaryContainer = 0xFF4A3E2C,
        onSecondaryContainer = 0xFFF3E3CC,
        error = 0xFFFF8B7E,
        onError = 0xFF4A0700,
    )

    val ardoiseLight = AihPalette(
        background = 0xFFF7F3EC,
        onSurface = 0xFF1E1B16,
        onSurfaceVariant = 0xFF4E4638,
        surfaceVariant = 0xFFEFE7DA,
        scLowest = 0xFFFFFDF8,
        scLow = 0xFFF9F5ED,
        sc = 0xFFF4EFE6,
        scHigh = 0xFFEDE6DA,
        scHighest = 0xFFE0D7C6,
        outline = 0xFF7C7263,
        outlineVariant = 0xFFD2C8B8,
        primary = 0xFF8B5000,
        onPrimary = 0xFFFFFFFF,
        primaryContainer = 0xFFFFDDB0,
        onPrimaryContainer = 0xFF2B1A00,
        secondary = 0xFF6C6053,
        onSecondary = 0xFFFFFFFF,
        secondaryContainer = 0xFFEFE0CE,
        onSecondaryContainer = 0xFF261A10,
        error = 0xFFB3261E,
        onError = 0xFFFFFFFF,
    )

    val carboneDark = AihPalette(
        background = 0xFF0E100E,
        onSurface = 0xFFE9EEE9,
        onSurfaceVariant = 0xFFB3BEB6,
        surfaceVariant = 0xFF232724,
        scLowest = 0xFF070807,
        scLow = 0xFF161917,
        sc = 0xFF1D201E,
        scHigh = 0xFF262A27,
        scHighest = 0xFF30352F,
        outline = 0xFF6E7F75,
        outlineVariant = 0xFF34403A,
        primary = 0xFF5EEAA4,
        onPrimary = 0xFF00381F,
        primaryContainer = 0xFF005232,
        onPrimaryContainer = 0xFFA8FFD0,
        secondary = 0xFF9AC7AE,
        onSecondary = 0xFF0B3622,
        secondaryContainer = 0xFF2B4A3A,
        onSecondaryContainer = 0xFFCEFFE0,
        error = 0xFFFF8A8A,
        onError = 0xFF4A0505,
    )

    val carboneLight = AihPalette(
        background = 0xFFF4F7F4,
        onSurface = 0xFF101512,
        onSurfaceVariant = 0xFF3F4A43,
        surfaceVariant = 0xFFE8EEE9,
        scLowest = 0xFFFFFFFF,
        scLow = 0xFFF7FAF7,
        sc = 0xFFF2F6F2,
        scHigh = 0xFFE9F0EA,
        scHighest = 0xFFDCE5DE,
        outline = 0xFF6B7A71,
        outlineVariant = 0xFFBCC8C0,
        primary = 0xFF0B6E43,
        onPrimary = 0xFFFFFFFF,
        primaryContainer = 0xFFA8F0C8,
        onPrimaryContainer = 0xFF00210F,
        secondary = 0xFF4A6355,
        onSecondary = 0xFFFFFFFF,
        secondaryContainer = 0xFFCCEADC,
        onSecondaryContainer = 0xFF072016,
        error = 0xFFB3261E,
        onError = 0xFFFFFFFF,
    )
}

/**
 * Construit le [ColorScheme] M3 complet d'une palette (les rôles que le mockup
 * ne nomme pas sont dérivés pour rester DANS la palette : `tertiary` reprend
 * `secondary`, les conteneurs d'erreur suivent `error`/`onError`).
 */
private fun AihPalette.toScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val background = Color(background)
    val onSurface = Color(onSurface)
    val primary = Color(primary)
    val secondary = Color(secondary)
    return base.copy(
        primary = primary,
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        inversePrimary = Color(primaryContainer),
        secondary = secondary,
        onSecondary = Color(onSecondary),
        secondaryContainer = Color(secondaryContainer),
        onSecondaryContainer = Color(onSecondaryContainer),
        // Le mockup ne définit pas de rôle tertiaire : il suit `secondary`.
        tertiary = secondary,
        onTertiary = Color(onSecondary),
        tertiaryContainer = Color(secondaryContainer),
        onTertiaryContainer = Color(onSecondaryContainer),
        background = background,
        onBackground = onSurface,
        surface = background,
        onSurface = onSurface,
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        surfaceTint = primary,
        inverseSurface = onSurface,
        inverseOnSurface = background,
        error = Color(error),
        onError = Color(onError),
        errorContainer = if (dark) Color(onError) else Color(0xFFFFDAD6),
        onErrorContainer = if (dark) Color(error) else Color(0xFF410002),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        scrim = Color(0xFF000000),
        surfaceDim = if (dark) background else Color(scHighest),
        surfaceBright = if (dark) Color(scHighest) else Color(scLowest),
        surfaceContainerLowest = Color(scLowest),
        surfaceContainerLow = Color(scLow),
        surfaceContainer = Color(sc),
        surfaceContainerHigh = Color(scHigh),
        surfaceContainerHighest = Color(scHighest),
    )
}

/**
 * Thème choisi dans les Réglages (persisté par `AppPrefs` sous la clé
 * `app_theme` = [id]). Un identifiant inconnu retombe sur [DEFAULT] (Minuit
 * sombre) — voir [fromId].
 */
enum class AihTheme(
    val id: String,
    /** Nom du thème, commun à la version sombre et à la version claire. */
    val label: String,
    val modeLabel: String,
    val isDark: Boolean,
    val colorScheme: ColorScheme,
) {
    MINUIT_DARK("minuit_dark", "Minuit", "Sombre", true, AihPalettes.minuitDark.toScheme(dark = true)),
    ARDOISE_DARK("ardoise_dark", "Ardoise", "Sombre", true, AihPalettes.ardoiseDark.toScheme(dark = true)),
    CARBONE_DARK("carbone_dark", "Carbone", "Sombre", true, AihPalettes.carboneDark.toScheme(dark = true)),
    MINUIT_LIGHT("minuit_light", "Minuit", "Clair", false, AihPalettes.minuitLight.toScheme(dark = false)),
    ARDOISE_LIGHT("ardoise_light", "Ardoise", "Clair", false, AihPalettes.ardoiseLight.toScheme(dark = false)),
    CARBONE_LIGHT("carbone_light", "Carbone", "Clair", false, AihPalettes.carboneLight.toScheme(dark = false)),
    ;

    /**
     * Zones de l'interface pour ce thème : le contenu prend le palier le plus
     * ÉLOIGNÉ des barres, la carte le plus proche du contraste maximal
     * (voir [AihZones]).
     */
    val zones: AihZones
        get() {
            val cs = colorScheme
            return AihZones(
                bars = if (isDark) cs.surfaceContainer else cs.surfaceContainerLowest,
                content = if (isDark) cs.surfaceContainerLowest else cs.surfaceContainerHighest,
                toolbar = cs.surfaceContainerHigh,
                card = if (isDark) cs.surfaceContainerHighest else cs.surfaceContainerLowest,
                divider = cs.outlineVariant,
            )
        }

    /** Les trois couleurs de l'aperçu affiché dans les Réglages. */
    val preview: List<Color>
        get() = listOf(colorScheme.background, zones.bars, colorScheme.primary)

    /** Libellé complet, ex. « Minuit (sombre) ». */
    val fullLabel: String get() = "$label (${modeLabel.lowercase()})"

    companion object {
        /** Défaut raisonnable : Minuit sombre. */
        val DEFAULT: AihTheme = MINUIT_DARK

        /** Les trois thèmes sombres, dans l'ordre du sélecteur des Réglages. */
        val darkThemes: List<AihTheme> = listOf(MINUIT_DARK, ARDOISE_DARK, CARBONE_DARK)

        /** Les trois thèmes clairs, dans l'ordre du sélecteur des Réglages. */
        val lightThemes: List<AihTheme> = listOf(MINUIT_LIGHT, ARDOISE_LIGHT, CARBONE_LIGHT)

        /** Identifiant enregistré → thème ; `null` ou inconnu → [DEFAULT]. */
        fun fromId(raw: String?): AihTheme {
            val id = raw?.trim().orEmpty()
            if (id.isEmpty()) return DEFAULT
            return entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }
}

/** Thème courant, exposé à toute la composition (zones, aperçus des Réglages). */
val LocalAihTheme = staticCompositionLocalOf { AihTheme.DEFAULT }

/**
 * Applique le thème M3 choisi à toute l'application (racine : `MainActivity`).
 *
 * `MaterialTheme` porte le [ColorScheme] (composants M3 : ColorScheme des
 * `Surface`, `Text`, `FilterChip`…) et [LocalAihTheme] porte le thème LUI-MÊME,
 * dont les composants lisent les zones (`LocalAihTheme.current.zones`).
 */
@Composable
fun AihTheme(theme: AihTheme = AihTheme.DEFAULT, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAihTheme provides theme) {
        MaterialTheme(colorScheme = theme.colorScheme, content = content)
    }
}
