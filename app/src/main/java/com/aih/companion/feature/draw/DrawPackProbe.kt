package com.aih.companion.feature.draw

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Sonde du pack ComfyUI en mode DIRECT (`GET {base}/aih/draw-session/<jeton>`).
 *
 * Trois règles non négociables :
 *
 *  1. **route NEUTRE** : seul [DrawResolver.sessionProbeUrl] construit l'URL
 *     (`/aih/draw-session/<jeton>`) — la page `/aih/draw/<jeton>` n'est JAMAIS
 *     sondée (elle appellerait `mark_connected()` et ferait disparaître le QR) ;
 *  2. **aucune clé de l'app** n'est envoyée au pack : le client reçu doit être
 *     [com.aih.companion.core.net.AppNet.pack] (pas d'intercepteur Bearer) ;
 *  3. **délai court** (~1,2 s) porté par l'appel : au-delà, le pack est
 *     considéré comme injoignable et l'app part sur le relais.
 *
 * Les redirections ne sont pas suivies : un portail de connexion qui redirige
 * vers sa page de login n'est PAS « le pack est joignable » (le statut renvoyé
 * serait 302, donc différent de 200).
 */
class DrawPackProbe(private val client: OkHttpClient) {

    /**
     * Sonde [url] et renvoie le code HTTP, ou `null` si le pack n'a pas répondu
     * (timeout, réseau coupé, TLS refusé, URL invalide…).
     */
    fun probe(url: String, timeoutMs: Long = DrawResolver.PROBE_TIMEOUT_MS): Int? {
        val budget = timeoutMs.coerceAtLeast(1L)
        return try {
            val derived = client.newBuilder()
                .callTimeout(budget, TimeUnit.MILLISECONDS)
                .connectTimeout(budget, TimeUnit.MILLISECONDS)
                .readTimeout(budget, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val request = Request.Builder().url(url).get().build()
            derived.newCall(request).execute().use { response -> response.code }
        } catch (e: Exception) {
            // Injoignable, timeout, URL refusée par OkHttp… : pas de mode direct.
            null
        }
    }
}
