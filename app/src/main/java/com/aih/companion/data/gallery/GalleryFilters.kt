package com.aih.companion.data.gallery

/** Tri de la galerie (`?sort=`). */
enum class GallerySort(val api: String, val label: String) {
    CREATED_DESC("created_at_desc", "Plus récents"),
    CREATED_ASC("created_at_asc", "Plus anciens"),
    NAME_ASC("name_asc", "Nom A→Z"),
    NAME_DESC("name_desc", "Nom Z→A"),
    SIZE_DESC("size_desc", "Plus lourds"),
    SIZE_ASC("size_asc", "Plus légers");

    companion object {
        fun fromApi(raw: String?): GallerySort =
            values().firstOrNull { it.api == raw } ?: CREATED_DESC
    }
}

/** Sémantique du filtre multi-tags : `any` = OU (défaut serveur), `all` = ET. */
enum class TagsMode(val api: String, val label: String) {
    ANY("any", "Au moins un"),
    ALL("all", "Tous");

    companion object {
        fun fromApi(raw: String?): TagsMode =
            values().firstOrNull { it.api == raw } ?: ANY
    }
}

/** Portée de la recherche `q`. */
enum class QueryScope(val api: String, val label: String) {
    FILENAME("filename", "Nom de fichier"),
    PROMPT("prompt", "Prompt"),
    WORKFLOW("workflow", "Workflow"),
    ALL("all", "Partout");

    companion object {
        fun fromApi(raw: String?): QueryScope =
            values().firstOrNull { it.api == raw } ?: FILENAME
    }
}

/** État (corbeille ou non) — même vocabulaire que le paramètre `?status=`. */
enum class MediaStatus(val api: String, val label: String) {
    COMPLETE("complete", "Actifs"),
    TRASHED("trashed", "Corbeille"),
    ALL("all", "Tous");

    companion object {
        fun fromApi(raw: String?): MediaStatus =
            values().firstOrNull { it.api == raw } ?: COMPLETE
    }
}

/**
 * Filtres de la galerie. Les valeurs par défaut valent « aucun filtre » : elles
 * ne sont donc pas envoyées au serveur (URL courte, comportement historique
 * préservé).
 */
data class GalleryFilters(
    val kind: String? = null,
    val subfolders: List<String> = emptyList(),
    val formats: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val tagsMode: TagsMode = TagsMode.ANY,
    val favorite: Boolean? = null,
    val query: String = "",
    val queryScope: QueryScope = QueryScope.FILENAME,
    val status: MediaStatus = MediaStatus.COMPLETE,
    val sort: GallerySort = GallerySort.CREATED_DESC,
    val hasWorkflow: Boolean? = null,
    val hasPrompt: Boolean? = null,
    val from: String = "",
    val to: String = "",
) {

    /** Nombre de filtres actifs (pastille du bouton « Filtres »). */
    val activeCount: Int
        get() = listOf(
            kind?.isNotBlank() == true,
            subfolders.isNotEmpty(),
            formats.isNotEmpty(),
            tags.isNotEmpty(),
            favorite != null,
            query.isNotBlank(),
            status != MediaStatus.COMPLETE,
            hasWorkflow != null,
            hasPrompt != null,
            from.isNotBlank(),
            to.isNotBlank(),
        ).count { it }

    /** Paramètres de requête, dans l'ordre du contrat serveur. */
    fun toQueryParams(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        kind?.takeIf { it.isNotBlank() }?.let { out.add("kind" to it) }
        subfolders.forEach { out.add("subfolders" to it) }
        formats.forEach { out.add("formats" to it) }
        tags.forEach { out.add("tags" to it) }
        if (tags.isNotEmpty() && tagsMode == TagsMode.ALL) out.add("tags_mode" to tagsMode.api)
        favorite?.let { out.add("favorite" to if (it) "1" else "0") }
        query.trim().takeIf { it.isNotEmpty() }?.let {
            out.add("q" to it)
            out.add("q_scope" to queryScope.api)
        }
        if (status != MediaStatus.COMPLETE) out.add("status" to status.api)
        if (sort != GallerySort.CREATED_DESC) out.add("sort" to sort.api)
        hasWorkflow?.let { out.add("has_workflow" to if (it) "1" else "0") }
        hasPrompt?.let { out.add("has_prompt" to if (it) "1" else "0") }
        from.takeIf { it.isNotBlank() }?.let { out.add("from" to it) }
        to.takeIf { it.isNotBlank() }?.let { out.add("to" to it) }
        return out
    }

    fun toggleFolder(subfolder: String): GalleryFilters =
        copy(subfolders = subfolders.toggled(subfolder))

    fun toggleFormat(ext: String): GalleryFilters =
        copy(formats = formats.toggled(ext))

    fun toggleTag(tag: String): GalleryFilters =
        copy(tags = tags.toggled(tag))

    fun withSort(sort: GallerySort): GalleryFilters = copy(sort = sort)

    fun withStatus(status: MediaStatus): GalleryFilters = copy(status = status)

    fun withFavorite(favorite: Boolean?): GalleryFilters = copy(favorite = favorite)

    fun withQuery(query: String): GalleryFilters = copy(query = query)

    /** Filtres « de contenu » (hors tri et statut) : remis à zéro par « Effacer ». */
    fun cleared(): GalleryFilters = GalleryFilters(sort = sort, status = status)
}

private fun List<String>.toggled(value: String): List<String> =
    if (contains(value)) filterNot { it == value } else this + value
