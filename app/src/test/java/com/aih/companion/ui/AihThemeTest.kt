package com.aih.companion.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Les SIX thèmes (3 sombres + 3 clairs) et la résolution de l'identifiant
 * enregistré dans les préférences. Les valeurs attendues sont celles du mockup
 * validé (`tmp/mockup_themes.html`), recopiées ici pour qu'une modification de
 * palette accidentelle casse le test.
 */
class AihThemeTest {

    @Test
    fun six_themes_trois_sombres_trois_clairs_ids_uniques() {
        assertEquals(6, AihTheme.entries.size)
        assertEquals(3, AihTheme.darkThemes.size)
        assertEquals(3, AihTheme.lightThemes.size)
        assertTrue("les sombres sont sombres", AihTheme.darkThemes.all { it.isDark })
        assertTrue("les clairs sont clairs", AihTheme.lightThemes.none { it.isDark })
        assertEquals(
            "aucun thème n'est oublié dans les groupes",
            AihTheme.entries.toSet(),
            (AihTheme.darkThemes + AihTheme.lightThemes).toSet(),
        )
        assertEquals("identifiants uniques", 6, AihTheme.entries.map { it.id }.toSet().size)
        // Un thème par famille ET par mode : Minuit/Ardoise/Carbone en sombre et en clair.
        assertEquals(
            listOf("minuit_dark", "ardoise_dark", "carbone_dark", "minuit_light", "ardoise_light", "carbone_light"),
            AihTheme.entries.map { it.id },
        )
        assertEquals(
            listOf("Minuit", "Ardoise", "Carbone"),
            AihTheme.darkThemes.map { it.label },
        )
        assertEquals(
            listOf("Minuit", "Ardoise", "Carbone"),
            AihTheme.lightThemes.map { it.label },
        )
    }

    @Test
    fun l_identifiant_choisi_est_relu_tel_quel() {
        for (theme in AihTheme.entries) {
            assertEquals(theme, AihTheme.fromId(theme.id))
            assertEquals("espaces autour de l'identifiant", theme, AihTheme.fromId("  ${theme.id} \n"))
        }
    }

    @Test
    fun un_identifiant_inconnu_ou_absent_retombe_sur_le_defaut() {
        assertEquals(AihTheme.MINUIT_DARK, AihTheme.DEFAULT)
        for (raw in listOf(null, "", "   ", "solarized_dark", "minuit", "MINUIT_DARK", "inconnu")) {
            assertEquals("repli pour '$raw'", AihTheme.DEFAULT, AihTheme.fromId(raw))
        }
    }

    @Test
    fun chaque_theme_a_un_schema_m3_complet_et_dans_la_palette() {
        val darkOutline = darkColorScheme().outline
        val lightOutline = lightColorScheme().outline
        for (theme in AihTheme.entries) {
            val cs = theme.colorScheme
            val roles = listOf(
                "primary" to cs.primary,
                "onPrimary" to cs.onPrimary,
                "primaryContainer" to cs.primaryContainer,
                "onPrimaryContainer" to cs.onPrimaryContainer,
                "secondary" to cs.secondary,
                "onSecondary" to cs.onSecondary,
                "secondaryContainer" to cs.secondaryContainer,
                "onSecondaryContainer" to cs.onSecondaryContainer,
                "tertiary" to cs.tertiary,
                "onTertiary" to cs.onTertiary,
                "background" to cs.background,
                "onBackground" to cs.onBackground,
                "surface" to cs.surface,
                "onSurface" to cs.onSurface,
                "surfaceVariant" to cs.surfaceVariant,
                "onSurfaceVariant" to cs.onSurfaceVariant,
                "outline" to cs.outline,
                "outlineVariant" to cs.outlineVariant,
                "error" to cs.error,
                "onError" to cs.onError,
                "surfaceContainerLowest" to cs.surfaceContainerLowest,
                "surfaceContainerLow" to cs.surfaceContainerLow,
                "surfaceContainer" to cs.surfaceContainer,
                "surfaceContainerHigh" to cs.surfaceContainerHigh,
                "surfaceContainerHighest" to cs.surfaceContainerHighest,
            )
            for ((name, color) in roles) {
                assertNotEquals("${theme.id} : rôle $name non défini", Color.Unspecified, color)
                assertEquals("${theme.id} : rôle $name opaque", 1f, color.alpha, 0f)
            }
            // `outline` était laissé au violet M3 par défaut (hors palette) : il
            // vient désormais de la palette du thème.
            assertNotEquals(theme.id, darkOutline, cs.outline)
            assertNotEquals(theme.id, lightOutline, cs.outline)
            assertNotEquals(theme.id + " : texte lisible sur son fond", cs.background, cs.onSurface)
            assertTrue(
                theme.id + " : le fond suit le mode annoncé",
                if (theme.isDark) cs.background.lum() < 0.5f else cs.background.lum() > 0.5f,
            )
        }
    }

    @Test
    fun les_palettes_sont_celles_du_mockup() {
        // Quelques rôles pivots de chaque thème (valeurs exactes du mockup).
        assertScheme(AihTheme.MINUIT_DARK, 0xFF090C16, 0xFF171E33, 0xFF04060C, 0xFF7CC7FF, 0xFF303A56)
        assertScheme(AihTheme.ARDOISE_DARK, 0xFF131517, 0xFF22262B, 0xFF090B0C, 0xFFFFB454, 0xFF3D454C)
        assertScheme(AihTheme.CARBONE_DARK, 0xFF0E100E, 0xFF1D201E, 0xFF070807, 0xFF5EEAA4, 0xFF34403A)
        assertScheme(AihTheme.MINUIT_LIGHT, 0xFFEAEFF9, 0xFFFFFFFF, 0xFFD3DCEE, 0xFF0B63C5, 0xFFBFC7DB)
        assertScheme(AihTheme.ARDOISE_LIGHT, 0xFFF7F3EC, 0xFFFFFDF8, 0xFFE0D7C6, 0xFF8B5000, 0xFFD2C8B8)
        assertScheme(AihTheme.CARBONE_LIGHT, 0xFFF4F7F4, 0xFFFFFFFF, 0xFFDCE5DE, 0xFF0B6E43, 0xFFBCC8C0)
        // Les six schémas sont distincts deux à deux.
        assertEquals(6, AihTheme.entries.map { it.colorScheme }.toSet().size)
    }

    @Test
    fun les_zones_prennent_le_palier_le_plus_eloigne_des_barres() {
        for (theme in AihTheme.entries) {
            val cs = theme.colorScheme
            val zones = theme.zones
            assertNotEquals("${theme.id} : barres et contenu confondus", zones.bars, zones.content)
            assertEquals("${theme.id} : barre d'outils", cs.surfaceContainerHigh, zones.toolbar)
            assertEquals("${theme.id} : trait de séparation", cs.outlineVariant, zones.divider)
            if (theme.isDark) {
                assertEquals("${theme.id} : barres sur surfaceContainer", cs.surfaceContainer, zones.bars)
                assertEquals("${theme.id} : contenu au palier le plus sombre", cs.surfaceContainerLowest, zones.content)
                assertEquals("${theme.id} : carte au palier le plus clair", cs.surfaceContainerHighest, zones.card)
            } else {
                assertEquals("${theme.id} : barres sur le blanc du thème", cs.surfaceContainerLowest, zones.bars)
                assertEquals("${theme.id} : contenu au palier le plus soutenu", cs.surfaceContainerHighest, zones.content)
                assertEquals("${theme.id} : carte sur le blanc du thème", cs.surfaceContainerLowest, zones.card)
            }
        }
    }

    @Test
    fun l_apercu_des_reglages_montre_trois_couleurs_distinctes() {
        for (theme in AihTheme.entries) {
            val preview = theme.preview
            assertEquals("${theme.id} : 3 carrés", 3, preview.size)
            assertEquals("${theme.id} : background", theme.colorScheme.background, preview[0])
            assertEquals("${theme.id} : surface", theme.zones.bars, preview[1])
            assertEquals("${theme.id} : primary", theme.colorScheme.primary, preview[2])
            assertEquals("${theme.id} : carrés distincts", 3, preview.toSet().size)
            assertFalse("${theme.id} : libellé complet", theme.fullLabel.isBlank())
        }
    }

    private fun assertScheme(
        theme: AihTheme,
        background: Long,
        bars: Long,
        content: Long,
        primary: Long,
        outlineVariant: Long,
    ) {
        val cs = theme.colorScheme
        assertEquals("${theme.id} background", Color(background), cs.background)
        assertEquals("${theme.id} surface", Color(background), cs.surface)
        assertEquals("${theme.id} surfaceContainer (barres)", Color(bars), theme.zones.bars)
        assertEquals("${theme.id} surfaceContainerLowest|Highest", Color(content), theme.zones.content)
        assertEquals("${theme.id} primary", Color(primary), cs.primary)
        assertEquals("${theme.id} outlineVariant", Color(outlineVariant), cs.outlineVariant)
    }

    private fun Color.lum(): Float =
        0.2126f * red + 0.7152f * green + 0.0722f * blue
}
