package com.aih.companion.feature.gallery

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Bouton Retour Android dans la galerie : la réduction pure choisit la
 * surcouche à refermer (dialogue d'informations, puis visionneuse plein écran)
 * et laisse le comportement Android par défaut sur la grille.
 */
class GalleryBackTest {

    @Test
    fun sur_la_grille_le_retour_reste_au_comportement_android() {
        assertEquals(
            GalleryBackTarget.GRID,
            galleryBackTarget(viewerOpen = false, infoDialogOpen = false),
        )
    }

    @Test
    fun visionneuse_ouverte_le_retour_la_referme() {
        assertEquals(
            GalleryBackTarget.CLOSE_VIEWER,
            galleryBackTarget(viewerOpen = true, infoDialogOpen = false),
        )
    }

    @Test
    fun le_dialogue_d_informations_se_referme_avant_la_visionneuse() {
        assertEquals(
            GalleryBackTarget.CLOSE_INFO,
            galleryBackTarget(viewerOpen = true, infoDialogOpen = true),
        )
    }

    @Test
    fun un_dialogue_sans_visionneuse_ne_reclame_pas_le_retour() {
        assertEquals(
            GalleryBackTarget.GRID,
            galleryBackTarget(viewerOpen = false, infoDialogOpen = true),
        )
    }
}
