package com.aih.companion.feature.gallery

import com.aih.companion.core.net.ApiResult
import com.aih.companion.data.gallery.FolderCount
import com.aih.companion.data.gallery.FormatCount
import com.aih.companion.data.gallery.GalleryFilters
import com.aih.companion.data.gallery.GalleryItem
import com.aih.companion.data.gallery.GalleryPage
import com.aih.companion.data.gallery.GalleryRepository
import com.aih.companion.data.gallery.GallerySort
import com.aih.companion.data.gallery.MediaStatus
import com.aih.companion.data.gallery.TagCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Pagination, filtres et états de la galerie, avec un dépôt factice. */
@OptIn(ExperimentalCoroutinesApi::class)
class GalleryViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(repo: GalleryRepository, pageSize: Int = 2) =
        GalleryViewModel(repo = repo, pageSize = pageSize, io = Dispatchers.Unconfined)

    private fun await(vm: GalleryViewModel, predicate: (GalleryUiState) -> Boolean): GalleryUiState =
        runBlocking { withTimeout(3_000L) { vm.state.first(predicate) } }

    // ── pagination ─────────────────────────────────────────────────────────

    @Test
    fun premier_chargement_remplit_la_grille() {
        val repo = FakeRepo(List(5) { item(it + 1) })
        val vm = viewModel(repo)

        vm.start()
        val state = await(vm) { it.items.size == 2 }

        assertEquals(listOf(1, 2), state.items.map { it.id })
        assertEquals(5, state.total)
        assertEquals(5, state.totalAll)
        assertEquals(1, state.page)
        assertTrue("2 items sur 5 ⇒ il reste des pages", state.hasMore)
        assertFalse(state.loading)
        assertNull(state.error)
        assertEquals(listOf(1), repo.listCalls.map { it.second })
    }

    @Test
    fun start_est_idempotent() {
        val repo = FakeRepo(List(4) { item(it + 1) })
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.items.size == 2 }
        vm.start()
        assertEquals("un seul appel de première page", 1, repo.listCalls.size)
    }

    @Test
    fun defilement_infini_charge_les_pages_suivantes() {
        val repo = FakeRepo(List(5) { item(it + 1) })
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.items.size == 2 }

        vm.loadMore()
        var state = await(vm) { it.items.size == 4 }
        assertEquals(2, state.page)
        assertTrue(state.hasMore)
        assertFalse(state.loadingMore)

        vm.loadMore()
        state = await(vm) { it.items.size == 5 }
        assertEquals(3, state.page)
        assertFalse("5 items chargés sur 5 ⇒ plus de suite", state.hasMore)

        vm.loadMore()
        assertEquals("plus aucune requête quand hasMore est faux", 3, repo.listCalls.size)
    }

    @Test
    fun la_pagination_ne_double_pas_les_items_deja_connus() {
        val repo = FakeRepo(listOf(item(1), item(2), item(2), item(3)))
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.items.size == 2 }

        vm.loadMore()
        val state = await(vm) { it.page == 2 }
        assertEquals(listOf(1, 2, 3), state.items.map { it.id })
    }

    @Test
    fun load_more_sans_premier_chargement_ne_fait_rien() {
        val repo = FakeRepo(List(5) { item(it + 1) })
        val vm = viewModel(repo)
        vm.loadMore()
        assertTrue("aucune page en cache ⇒ aucun appel", repo.listCalls.isEmpty())
    }

    // ── filtres ────────────────────────────────────────────────────────────

    @Test
    fun appliquer_un_filtre_relance_la_premiere_page() {
        val repo = FakeRepo(List(5) { item(it + 1) })
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.items.size == 2 }

        vm.applyFilters(GalleryFilters(favorite = true))
        val state = await(vm) { it.filters.favorite == true && it.page == 1 }

        assertEquals(1, state.page)
        assertEquals(true, repo.listCalls.last().first.favorite)
        assertEquals("retour à la page 1", 1, repo.listCalls.last().second)
    }

    @Test
    fun appliquer_les_memes_filtres_ne_relance_pas_de_requete() {
        val repo = FakeRepo(List(3) { item(it + 1) })
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.items.size == 2 }
        val callsBefore = repo.listCalls.size

        vm.applyFilters(GalleryFilters())
        assertEquals(callsBefore, repo.listCalls.size)
    }

    @Test
    fun le_tri_passe_par_les_filtres() {
        val repo = FakeRepo(List(3) { item(it + 1) })
        val vm = viewModel(repo)

        vm.setSort(GallerySort.NAME_ASC)
        await(vm) { it.filters.sort.api == "name_asc" }
        assertEquals("name_asc", repo.listCalls.last().first.sort.api)
    }

    @Test
    fun effacer_les_filtres_remet_la_vue_sans_filtre() {
        val repo = FakeRepo(List(3) { item(it + 1) })
        val vm = viewModel(repo)
        vm.applyFilters(GalleryFilters(subfolders = listOf("a"), favorite = true))
        await(vm) { it.filters.favorite == true }

        vm.clearFilters()
        val state = await(vm) { it.filters.favorite == null && it.filters.subfolders.isEmpty() }
        assertEquals(0, state.filters.activeCount)
    }

    @Test
    fun passer_en_corbeille_recharge_les_options_de_filtres() {
        val repo = FakeRepo(List(3) { item(it + 1) })
        val vm = viewModel(repo)
        vm.start()
        await(vm) { !it.filterOptionsLoading }

        vm.setStatus(MediaStatus.TRASHED)
        await(vm) { it.filters.status == MediaStatus.TRASHED }
        assertTrue("les compteurs de dossiers suivent le statut", repo.folderStatuses.contains(MediaStatus.TRASHED))
    }

    @Test
    fun les_options_de_filtres_alimentent_l_ecran() {
        val repo = FakeRepo(List(3) { item(it + 1) })
        val vm = viewModel(repo)
        vm.start()
        val state = await(vm) { it.folders.isNotEmpty() && it.formats.isNotEmpty() && it.tags.isNotEmpty() }

        assertEquals("landscape", state.folders[0].subfolder)
        assertEquals(".png", state.formats[0].ext)
        assertEquals("ciel", state.tags[0].tag)
    }

    // ── actions ────────────────────────────────────────────────────────────

    @Test
    fun basculer_le_favori_met_a_jour_la_grille() {
        val repo = FakeRepo(listOf(item(1), item(2)))
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.items.size == 2 }

        vm.toggleFavorite(vm.state.value.items[0])
        val state = await(vm) { state -> state.items.any { it.id == 1 && it.favorite } }

        assertTrue(state.items.first { it.id == 1 }.favorite)
        assertEquals(listOf(1 to true), repo.favoriteCalls)
    }

    @Test
    fun retirer_un_favori_dans_la_vue_favoris_sort_l_item() {
        val repo = FakeRepo(listOf(item(1, favorite = true), item(2, favorite = true)))
        val vm = viewModel(repo)
        vm.applyFilters(GalleryFilters(favorite = true))
        await(vm) { it.items.size == 2 }

        vm.toggleFavorite(vm.state.value.items[0])
        val state = await(vm) { s -> s.items.none { it.id == 1 } }

        assertEquals(listOf(2), state.items.map { it.id })
        assertEquals(1, state.total)
    }

    @Test
    fun la_corbeille_retire_l_item_de_la_vue_active() {
        val repo = FakeRepo(listOf(item(1), item(2)))
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.items.size == 2 }

        vm.trash(vm.state.value.items[0])
        val state = await(vm) { s -> s.items.none { it.id == 1 } }

        assertEquals(listOf(2), state.items.map { it.id })
        assertEquals(1, state.total)
        assertEquals(1, state.totalAll)
        assertEquals(listOf(1), repo.trashCalls)
    }

    @Test
    fun restaurer_depuis_la_corbeille_retire_l_item_de_la_vue() {
        val repo = FakeRepo(listOf(item(1, trashed = true), item(2, trashed = true)))
        val vm = viewModel(repo)
        vm.setStatus(MediaStatus.TRASHED)
        await(vm) { it.items.size == 2 }

        vm.restore(vm.state.value.items[0])
        val state = await(vm) { s -> s.items.none { it.id == 1 } }

        assertEquals(listOf(2), state.items.map { it.id })
        assertEquals(listOf(1), repo.restoreCalls)
    }

    @Test
    fun la_visionneuse_suit_l_item_selectionne() {
        val repo = FakeRepo(listOf(item(1), item(2)))
        val vm = viewModel(repo)
        vm.start()
        val state = await(vm) { it.items.size == 2 }

        vm.openViewer(state.items[1])
        assertEquals(2, vm.viewer.value?.id)

        // Un favori basculé depuis la visionneuse met aussi l'aperçu à jour.
        vm.toggleFavorite(state.items[1])
        runBlocking { withTimeout(3_000L) { vm.viewer.first { it?.favorite == true } } }
        assertEquals(true, vm.viewer.value?.favorite)

        vm.closeViewer()
        assertNull(vm.viewer.value)
    }

    @Test
    fun le_retour_android_ferme_la_visionneuse_ouverte() {
        val repo = FakeRepo(listOf(item(1), item(2)))
        val vm = viewModel(repo)
        vm.start()
        val state = await(vm) { it.items.size == 2 }

        vm.openViewer(state.items[0])
        val target = galleryBackTarget(viewerOpen = vm.viewer.value != null, infoDialogOpen = false)
        assertEquals(GalleryBackTarget.CLOSE_VIEWER, target)
        if (target == GalleryBackTarget.CLOSE_VIEWER) vm.closeViewer()

        assertNull("le retour referme la visionneuse, l'application reste ouverte", vm.viewer.value)
        assertEquals("la grille n'est pas rechargée par le retour", 2, vm.state.value.items.size)
    }

    // ── erreurs ────────────────────────────────────────────────────────────

    @Test
    fun erreur_http_est_exposee_dans_l_etat() {
        val repo = FakeRepo(List(2) { item(it + 1) })
        repo.listFailure = ApiResult.HttpError(401, "Non connecté")
        val vm = viewModel(repo)

        vm.start()
        val state = await(vm) { it.error != null }

        assertEquals("Clé API refusée (401)", state.error)
        assertTrue(state.items.isEmpty())
        assertFalse(state.loading)
    }

    @Test
    fun erreur_reseau_est_exposee_dans_l_etat() {
        val repo = FakeRepo(List(2) { item(it + 1) })
        repo.listFailure = ApiResult.Failure("Connexion impossible : timeout")
        val vm = viewModel(repo)

        vm.start()
        val state = await(vm) { it.error != null }

        assertNotNull(state.error)
        assertEquals("Connexion impossible : timeout", state.error)
    }

    @Test
    fun l_erreur_se_masque_a_la_demande() {
        val repo = FakeRepo(List(2) { item(it + 1) })
        repo.listFailure = ApiResult.Failure("boom")
        val vm = viewModel(repo)
        vm.start()
        await(vm) { it.error != null }

        vm.dismissError()
        assertNull(vm.state.value.error)
    }

    // ── faux dépôt ─────────────────────────────────────────────────────────

    private class FakeRepo(
        private val items: List<GalleryItem>,
        private val pageLimit: Int = 2,
    ) : GalleryRepository {

        val listCalls = ArrayList<Pair<GalleryFilters, Int>>()
        val favoriteCalls = ArrayList<Pair<Int, Boolean>>()
        val trashCalls = ArrayList<Int>()
        val restoreCalls = ArrayList<Int>()
        val folderStatuses = ArrayList<MediaStatus>()

        var listFailure: ApiResult<GalleryPage>? = null

        override fun list(filters: GalleryFilters, page: Int, limit: Int): ApiResult<GalleryPage> {
            listCalls.add(filters to page)
            listFailure?.let { return it }
            val from = (page - 1) * pageLimit
            val slice = items.drop(from).take(pageLimit)
            val hasMore = slice.isNotEmpty() && page * pageLimit < items.size
            return ApiResult.Ok(
                GalleryPage(
                    items = slice,
                    total = items.size,
                    totalAll = items.size,
                    page = page,
                    limit = pageLimit,
                    hasMore = hasMore,
                )
            )
        }

        override fun folders(status: MediaStatus): ApiResult<List<FolderCount>> {
            folderStatuses.add(status)
            return ApiResult.Ok(listOf(FolderCount("landscape", 3)))
        }

        override fun formats(status: MediaStatus): ApiResult<List<FormatCount>> =
            ApiResult.Ok(listOf(FormatCount(".png", 9)))

        override fun tags(status: MediaStatus): ApiResult<List<TagCount>> =
            ApiResult.Ok(listOf(TagCount("ciel", 4)))

        override fun setFavorite(id: Int, favorite: Boolean): ApiResult<GalleryItem> {
            favoriteCalls.add(id to favorite)
            val current = items.firstOrNull { it.id == id } ?: return ApiResult.Failure("média inconnu")
            return ApiResult.Ok(current.copy(favorite = favorite))
        }

        override fun trash(id: Int): ApiResult<GalleryItem> {
            trashCalls.add(id)
            val current = items.firstOrNull { it.id == id } ?: return ApiResult.Failure("média inconnu")
            return ApiResult.Ok(current.copy(trashed = true, status = "trashed"))
        }

        override fun restore(id: Int): ApiResult<GalleryItem> {
            restoreCalls.add(id)
            val current = items.firstOrNull { it.id == id } ?: return ApiResult.Failure("média inconnu")
            return ApiResult.Ok(current.copy(trashed = false, status = "complete"))
        }

        override fun downloadToFile(id: Int, dest: File): ApiResult<File> = ApiResult.Ok(dest)

        override fun createAlbum(title: String, ids: List<Int>): ApiResult<Int> = ApiResult.Ok(1)
    }

    private companion object {
        fun item(id: Int, favorite: Boolean = false, trashed: Boolean = false) = GalleryItem(
            id = id,
            filename = "img$id.png",
            subfolder = "",
            ext = ".png",
            size = 1024L * id,
            url = "/api/media/$id/download",
            thumb = "/api/media/$id/thumbnail",
            thumbRev = 0,
            thumbAvailable = true,
            createdAt = "2026-12-30T10:00:00",
            kind = "image",
            durationMs = null,
            favorite = favorite,
            tags = emptyList(),
            hasPrompt = false,
            hasWorkflow = false,
            hasEdits = false,
            hasEdition = false,
            status = if (trashed) "trashed" else "complete",
            trashed = trashed,
        )
    }
}
