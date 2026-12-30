package com.aih.companion.core.net

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Clients HTTP partagés de l'application.
 *
 * - un seul client « normal » (connect 15 s / read 30 s) : API, vignettes Coil,
 *   téléchargements ;
 * - un client « stream » dérivé (readTimeout 0) pour le NDJSON du chat (P2) ;
 * - l'intercepteur Bearer lit la clé AU MOMENT DE LA REQUÊTE : changer la clé
 *   dans les Réglages ne demande aucune reconstruction du client (donc aucune
 *   reconstruction du ImageLoader Coil qui s'appuie dessus).
 */
object AppNet {

    /**
     * En-tête marqueur : une requête qui le porte ne reçoit PAS l'en-tête
     * Authorization (et le marqueur est retiré avant l'envoi). Sert à
     * `/api/health`, qui doit rester appelable sans authentification.
     */
    const val HEADER_NO_AUTH = "X-AIH-No-Auth"

    const val CONNECT_TIMEOUT_S = 15L
    const val READ_TIMEOUT_S = 30L

    @Volatile
    private var apiKey: String = ""

    fun setApiKey(value: String) {
        apiKey = value.trim()
    }

    /** Intercepteur Bearer ; la clé est lue à chaque requête. */
    fun bearerInterceptor(keyProvider: () -> String): Interceptor = Interceptor { chain ->
        val original = chain.request()
        if (original.header(HEADER_NO_AUTH) != null) {
            chain.proceed(original.newBuilder().removeHeader(HEADER_NO_AUTH).build())
        } else {
            val key = keyProvider().trim()
            val request = if (key.isEmpty()) {
                original
            } else {
                original.newBuilder().header("Authorization", "Bearer $key").build()
            }
            chain.proceed(request)
        }
    }

    /** Client partagé (API + images). Jamais de log de la clé. */
    val normal: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(bearerInterceptor { apiKey })
            .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
            .writeTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Client de streaming (chat NDJSON, P2) : aucun read timeout, il partage
     * le pool de connexions de [normal].
     */
    val stream: OkHttpClient by lazy {
        normal.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * Client de SONDAGE du pack ComfyUI (mode direct de l'onglet Dessin).
     *
     * Aucun intercepteur Bearer : la clé de l'app ne sort JAMAIS vers un autre
     * serveur qu'AI-Helper. Aucune redirection suivie : un portail de connexion
     * qui redirige vers sa page de login n'est pas « le pack répond ». Les
     * délais courts (≈1,2 s) sont posés PAR REQUÊTE par le sondage lui-même.
     */
    val pack: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
    }

    /** Client isolé pour les tests JVM (aucun état statique partagé). */
    fun testClient(key: String = ""): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(bearerInterceptor { key })
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
}
