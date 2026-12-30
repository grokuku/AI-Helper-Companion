package com.aih.companion.core.auth

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.ApiRunner
import com.aih.companion.core.net.AppNet
import com.aih.companion.core.net.Http
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Test de connexion : `GET /api/health` (sans auth) puis `GET /api/auth/me`
 * (Bearer). Appels bloquants → à exécuter sur un dispatcher IO.
 */
class AuthApi(
    private val client: OkHttpClient,
    private val baseUrlProvider: () -> String,
) {

    constructor(client: OkHttpClient, baseUrl: String) : this(client, { baseUrl })

    private val baseUrl: String get() = Http.normalizeBase(baseUrlProvider())

    /** Route publique : aucune clé n'est envoyée (marqueur HEADER_NO_AUTH). */
    fun health(): ApiResult<HealthInfo> {
        val url = try {
            Http.buildUrl(baseUrl, "/api/health")
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure(e.message ?: "URL invalide")
        }
        val request = Request.Builder()
            .url(url)
            .header(AppNet.HEADER_NO_AUTH, "1")
            .get()
            .build()
        return ApiRunner.execute(client, request) { HealthInfo.parse(it) }
    }

    /** Route authentifiée : 401 si la clé est absente/refusée. */
    fun me(): ApiResult<AuthUser> {
        val url = try {
            Http.buildUrl(baseUrl, "/api/auth/me")
        } catch (e: IllegalArgumentException) {
            return ApiResult.Failure(e.message ?: "URL invalide")
        }
        val request = Request.Builder().url(url).get().build()
        return ApiRunner.execute(client, request) { AuthUser.parse(it) }
    }
}
