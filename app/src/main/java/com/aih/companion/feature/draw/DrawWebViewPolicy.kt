package com.aih.companion.feature.draw

import java.net.URI
import java.net.URISyntaxException

/**
 * Règles PURES de la WebView de l'onglet Dessin (aucune dépendance Android :
 * testables en JVM).
 *
 * La WebView d'Android échoue souvent en SILENCE, surtout sur les vieux
 * appareils (minSdk 24) :
 *
 *  - `onPageFinished` est appelé pour `about:blank` (document initial) — le
 *    prendre pour la page fait passer l'écran en « prêt » et retire le voile de
 *    chargement alors que rien n'est encore rendu ;
 *  - `WebResourceRequest.isForMainFrame` est parfois `false` pour la page
 *    principale (erreur après redirection) : un filtre trop strict sur ce seul
 *    drapeau avale l'erreur et laisse l'écran vide sans message ;
 *  - un échec TLS (`onReceivedSslError`) annule le chargement sans prévenir.
 *
 * Ces fonctions fixent ce qui doit être considéré comme « la page » et comme
 * un évènement qui la concerne.
 */
object DrawWebViewPolicy {

    /**
     * Vrai si [url] désigne une PAGE http(s) — jamais `about:blank`, `data:`,
     * `chrome-error:`, `javascript:` ni une chaîne vide.
     */
    fun isPageUrl(url: String?): Boolean {
        val text = url?.trim().orEmpty()
        if (text.isEmpty()) return false
        val scheme = try {
            URI(text).scheme?.lowercase().orEmpty()
        } catch (e: URISyntaxException) {
            return false
        }
        return scheme == "http" || scheme == "https"
    }

    /**
     * Vrai si un évènement de la WebView concerne la PAGE en cours.
     *
     * Le drapeau [reportedMainFrame] fait foi quand il vaut `true` ; s'il vaut
     * `false`, on compare l'URL de la requête à celle de la page (schéma, hôte
     * et chemin, sans la requête) pour ne pas perdre l'erreur de la page
     * principale.
     */
    fun isMainFrameEvent(reportedMainFrame: Boolean, requestUrl: String?, pageUrl: String): Boolean {
        if (reportedMainFrame) return true
        return samePage(requestUrl, pageUrl)
    }

    /** Vrai si [a] et [b] désignent le MÊME document (schéma + hôte + chemin). */
    fun samePage(a: String?, b: String?): Boolean {
        val left = documentKey(a) ?: return false
        val right = documentKey(b) ?: return false
        return left == right
    }

    /** Clé de document : `schéma://hôte[:port]/chemin` (requête et fragment ignorés). */
    private fun documentKey(url: String?): String? {
        val text = url?.trim().orEmpty()
        if (text.isEmpty()) return null
        return try {
            val uri = URI(text)
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val port = if (uri.port == -1) "" else ":" + uri.port
            val path = uri.rawPath.orEmpty().ifEmpty { "/" }
            "$scheme://$host$port$path"
        } catch (e: URISyntaxException) {
            null
        }
    }
}
