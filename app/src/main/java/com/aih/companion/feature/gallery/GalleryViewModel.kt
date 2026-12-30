package com.aih.companion.feature.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.errorText
import com.aih.companion.data.gallery.FolderCount
import com.aih.companion.data.gallery.FormatCount
import com.aih.companion.data.gallery.GalleryFilters
import com.aih.companion.data.gallery.GalleryItem
import com.aih.companion.data.gallery.GalleryRepository
import com.aih.companion.data.gallery.GallerySort
import com.aih.companion.data.gallery.MediaStatus
import com.aih.companion.data.gallery.TagCount
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** État complet de la galerie (grille + filtres + erreurs). */
data class GalleryUiState(
    val items: List<GalleryItem> = emptyList(),
    val total: Int = 0,
    val totalAll: Int = 0,
    val page: Int = 0,
    val limit: Int = GalleryViewModel.DEFAULT_PAGE_SIZE,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val filters: GalleryFilters = GalleryFilters(),
    val folders: List<FolderCount> = emptyList(),
    val formats: List<FormatCount> = emptyList(),
    val tags: List<TagCount> = emptyList(),
    val filterOptionsLoading: Boolean = false,
) {
    /** Grille vide et rien en cours : afficher l'état vide. */
    val isEmpty: Boolean get() = items.isEmpty() && !loading && !refreshing && error == null
}

/**
 * View model de la galerie : pagination (défilement infini), filtres, favori,
 * corbeille / restauration, sélection pour la visionneuse.
 *
 * Le dépôt est une interface ([GalleryRepository]) : les tests JVM injectent un
 * faux dépôt synchrone et un dispatcher immédiat.
 */
class GalleryViewModel(
    private val repo: GalleryRepository,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(GalleryUiState(limit = pageSize))
    val state: StateFlow<GalleryUiState> = _state.asStateFlow()

    private val _viewer = MutableStateFlow<GalleryItem?>(null)
    val viewer: StateFlow<GalleryItem?> = _viewer.asStateFlow()

    /** Jeton de génération : une réponse de première page périmée est ignorée. */
    private var generation = 0
    private var started = false

    /** Premier chargement (idempotent : ne recharge pas si la grille est prête). */
    fun start() {
        if (started) return
        started = true
        loadFilterOptions()
        loadFirstPage(refreshing = false)
    }

    /** Pull-to-refresh : recharge la première page et les options de filtres. */
    fun refresh() {
        started = true
        loadFilterOptions()
        loadFirstPage(refreshing = true)
    }

    /** Défilement infini : page suivante, sans doublon. */
    fun loadMore() {
        val snapshot = _state.value
        if (snapshot.loading || snapshot.loadingMore || snapshot.refreshing) return
        if (!snapshot.hasMore || snapshot.page < 1) return
        val token = generation
        val nextPage = snapshot.page + 1
        val filters = snapshot.filters
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val result = withContext(io) { repo.list(filters, nextPage, pageSize) }
            if (token != generation) return@launch
            val page = result.valueOrNull()
            if (page != null) {
                _state.update { current ->
                    val known = current.items.map { it.id }.toSet()
                    current.copy(
                        items = current.items + page.items.filter { it.id !in known },
                        total = page.total,
                        totalAll = page.totalAll,
                        page = page.page,
                        limit = page.limit,
                        hasMore = page.hasMore,
                        loadingMore = false,
                        error = null,
                    )
                }
            } else {
                _state.update { it.copy(loadingMore = false, error = result.errorText()) }
            }
        }
    }

    fun applyFilters(filters: GalleryFilters) {
        val current = _state.value.filters
        if (filters == current) return
        _state.update { it.copy(filters = filters) }
        if (filters.status != current.status) loadFilterOptions()
        started = true
        loadFirstPage(refreshing = false)
    }

    fun setSort(sort: GallerySort) = applyFilters(_state.value.filters.withSort(sort))

    fun setStatus(status: MediaStatus) = applyFilters(_state.value.filters.withStatus(status))

    fun setFavoriteFilter(favorite: Boolean?) = applyFilters(_state.value.filters.withFavorite(favorite))

    fun clearFilters() = applyFilters(_state.value.filters.cleared())

    // ── actions sur un média ───────────────────────────────────────────────

    fun toggleFavorite(item: GalleryItem) =
        mutate { repo.setFavorite(item.id, !item.favorite) }

    fun trash(item: GalleryItem) = mutate { repo.trash(item.id) }

    fun restore(item: GalleryItem) = mutate { repo.restore(item.id) }

    private fun mutate(action: () -> ApiResult<GalleryItem>) {
        viewModelScope.launch {
            val result = withContext(io) { action() }
            val updated = result.valueOrNull()
            if (updated != null) {
                applyUpdated(updated)
            } else {
                _state.update { it.copy(error = result.errorText()) }
            }
        }
    }

    fun openViewer(item: GalleryItem) {
        _viewer.value = item
    }

    fun closeViewer() {
        _viewer.value = null
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    // ── interne ────────────────────────────────────────────────────────────

    private fun loadFirstPage(refreshing: Boolean) {
        val token = ++generation
        _state.update {
            it.copy(loading = true, refreshing = refreshing, loadingMore = false, error = null)
        }
        viewModelScope.launch {
            val filters = _state.value.filters
            val result = withContext(io) { repo.list(filters, 1, pageSize) }
            if (token != generation) return@launch
            val page = result.valueOrNull()
            if (page != null) {
                _state.update {
                    it.copy(
                        items = page.items,
                        total = page.total,
                        totalAll = page.totalAll,
                        page = page.page,
                        limit = page.limit,
                        hasMore = page.hasMore,
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        error = null,
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        error = result.errorText(),
                    )
                }
            }
        }
    }

    private fun loadFilterOptions() {
        val status = _state.value.filters.status
        _state.update { it.copy(filterOptionsLoading = true) }
        viewModelScope.launch {
            val folders = withContext(io) { repo.folders(status) }
            val formats = withContext(io) { repo.formats(status) }
            val tags = withContext(io) { repo.tags(status) }
            _state.update { current ->
                current.copy(
                    folders = folders.valueOrNull() ?: current.folders,
                    formats = formats.valueOrNull() ?: current.formats,
                    tags = tags.valueOrNull() ?: current.tags,
                    filterOptionsLoading = false,
                )
            }
        }
    }

    /**
     * Applique la version serveur d'un média : mise à jour en place, ou retrait
     * de la liste s'il ne correspond plus à la vue courante (déplacé en
     * corbeille, restauré hors corbeille, ou sorti du filtre favori).
     */
    private fun applyUpdated(updated: GalleryItem) {
        _state.update { current ->
            val filters = current.filters
            val inStatusView = when (filters.status) {
                MediaStatus.COMPLETE -> !updated.trashed
                MediaStatus.TRASHED -> updated.trashed
                MediaStatus.ALL -> true
            }
            val favoriteFilter = filters.favorite
            val inFavoriteView = favoriteFilter == null || favoriteFilter == updated.favorite
            if (inStatusView && inFavoriteView) {
                current.copy(items = current.items.map { if (it.id == updated.id) updated else it })
            } else {
                val remaining = current.items.filterNot { it.id == updated.id }
                val removed = remaining.size != current.items.size
                current.copy(
                    items = remaining,
                    total = if (removed) maxOf(0, current.total - 1) else current.total,
                    totalAll = if (removed && filters.status != MediaStatus.ALL) {
                        maxOf(0, current.totalAll - 1)
                    } else {
                        current.totalAll
                    },
                )
            }
        }
        if (_viewer.value?.id == updated.id) _viewer.value = updated
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 60
    }
}
