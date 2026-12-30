package com.aih.companion.data.gallery

import com.aih.companion.core.net.ApiResult
import java.io.File

/**
 * Accès aux médias de l'utilisateur (galerie).
 *
 * Interface pure (aucune dépendance Android) : l'implémentation HTTP est
 * [GalleryApi], les tests de view model utilisent un faux dépôt en mémoire.
 * Les appels sont BLOQUANTS → à exécuter sur un dispatcher IO.
 */
interface GalleryRepository {

    fun list(filters: GalleryFilters, page: Int, limit: Int): ApiResult<GalleryPage>

    fun folders(status: MediaStatus): ApiResult<List<FolderCount>>

    fun formats(status: MediaStatus): ApiResult<List<FormatCount>>

    fun tags(status: MediaStatus): ApiResult<List<TagCount>>

    fun setFavorite(id: Int, favorite: Boolean): ApiResult<GalleryItem>

    /** Corbeille (suppression douce, restaurable). */
    fun trash(id: Int): ApiResult<GalleryItem>

    fun restore(id: Int): ApiResult<GalleryItem>

    /** Télécharge l'original dans [dest] (partage via FileProvider). */
    fun downloadToFile(id: Int, dest: File): ApiResult<File>

    /** P1b — création d'un album public à partir d'une sélection (snapshot figé). */
    fun createAlbum(title: String, ids: List<Int>): ApiResult<Int>
}
