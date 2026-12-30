package com.aih.companion.feature.gallery

/**
 * Cible du bouton Retour système (Android) dans la galerie.
 *
 * La galerie n'a qu'une surcouche : la visionneuse plein écran
 * ([PhotoViewerScreen]) et, par-dessus, son dialogue « Informations ». Le
 * retour doit les refermer au lieu de quitter l'application ; sur la grille
 * (aucune surcouche), il garde le comportement Android par défaut.
 */
enum class GalleryBackTarget {
    /** Aucune surcouche ouverte : comportement Android par défaut (rien à faire). */
    GRID,

    /** Le dialogue « Informations » est ouvert : le refermer, la visionneuse reste. */
    CLOSE_INFO,

    /** La visionneuse plein écran est ouverte : la refermer et revenir à la grille. */
    CLOSE_VIEWER,
}

/**
 * Réduction pure du Retour système : (visionneuse ouverte, dialogue
 * d'informations ouvert) → action à appliquer. Aucune dépendance Android :
 * testable en JVM.
 */
fun galleryBackTarget(viewerOpen: Boolean, infoDialogOpen: Boolean): GalleryBackTarget = when {
    !viewerOpen -> GalleryBackTarget.GRID
    infoDialogOpen -> GalleryBackTarget.CLOSE_INFO
    else -> GalleryBackTarget.CLOSE_VIEWER
}
