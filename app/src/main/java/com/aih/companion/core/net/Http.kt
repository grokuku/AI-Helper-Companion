package com.aih.companion.core.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Construction d'URL (fonctions pures, testables en JVM).
 *
 * Le serveur renvoie des chemins RELATIFS (`/api/media/…`) : c'est ici qu'on
 * les préfixe avec l'URL de base configurée par l'utilisateur.
 */
object Http {

    /** Retire espaces et « / » final (l'utilisateur tape souvent une URL avec /). */
    fun normalizeBase(raw: String): String = raw.trim().trimEnd('/')

    /**
     * Assemble `baseUrl + path` et ajoute les paramètres de requête.
     *
     * @param path chemin absolu (`/api/media`) ou URL complète.
     * @param query couples clé/valeur ; une valeur vide produit `?clé=` (racine
     *              de dossier, par ex.).
     * @throws IllegalArgumentException si l'URL obtenue est invalide.
     */
    fun buildUrl(
        baseUrl: String,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
    ): String {
        val base = normalizeBase(baseUrl)
        val full = if (isAbsolute(path)) path else base + if (path.startsWith("/")) path else "/$path"
        val parsed = full.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("URL invalide : $full")
        if (query.isEmpty()) return parsed.toString()
        val builder = parsed.newBuilder()
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    /** Préfixe `baseUrl` à un chemin relatif ; laisse une URL absolue inchangée. */
    fun absolute(baseUrl: String, pathOrUrl: String): String {
        if (pathOrUrl.isBlank()) return ""
        if (isAbsolute(pathOrUrl)) return pathOrUrl
        val base = normalizeBase(baseUrl)
        if (base.isEmpty()) return pathOrUrl
        return base + if (pathOrUrl.startsWith("/")) pathOrUrl else "/$pathOrUrl"
    }

    fun isAbsolute(url: String): Boolean =
        url.startsWith("http://") || url.startsWith("https://")
}
