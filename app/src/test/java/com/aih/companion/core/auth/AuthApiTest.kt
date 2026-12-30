package com.aih.companion.core.auth

import com.aih.companion.core.net.ApiResult
import com.aih.companion.core.net.AppNet
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Test de connexion : `/api/health` (sans auth) et `/api/auth/me` (Bearer). */
class AuthApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: AuthApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = AuthApi(AppNet.testClient("aih_test_key"), baseUrl())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    @Test
    fun health_200_sans_en_tete_authorization() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {"ok": true, "service": "ai-helper-backend", "build": "2026.12",
                     "git": "abc1234", "features": {"download_streaming": true}}
                    """.trimIndent()
                )
        )

        val result = api.health()
        assertTrue("health doit réussir", result.isOk)

        val health = result.valueOrNull()
        assertNotNull(health)
        assertTrue(health!!.ok)
        assertEquals("ai-helper-backend", health.service)
        assertEquals("2026.12", health.build)
        assertEquals("abc1234", health.git)

        val request = server.takeRequest()
        assertEquals("/api/health", request.path)
        assertNull("health ne doit pas porter de Bearer", request.getHeader("Authorization"))
        assertNull("le marqueur interne doit être retiré", request.getHeader(AppNet.HEADER_NO_AUTH))
    }

    @Test
    fun me_200_porte_le_bearer_et_renvoie_l_utilisateur() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {"id": 7, "username": "alice", "display_name": "Alice", "avatar": "abc",
                     "role": "admin", "avatar_url": "https://cdn.example/7/abc.png"}
                    """.trimIndent()
                )
        )

        val result = api.me()
        assertTrue("me doit réussir", result.isOk)

        val user = result.valueOrNull()
        assertNotNull(user)
        assertEquals(7, user!!.id)
        assertEquals("alice", user.username)
        assertEquals("Alice", user.displayName)
        assertEquals("Alice", user.label)
        assertEquals("admin", user.role)
        assertEquals("https://cdn.example/7/abc.png", user.avatarUrl)

        val request = server.takeRequest()
        assertEquals("/api/auth/me", request.path)
        assertEquals("Bearer aih_test_key", request.getHeader("Authorization"))
    }

    @Test
    fun me_401_est_une_erreur_http_non_autorisee() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error": "Non connecté"}"""))

        val result = api.me()
        assertTrue("401 ⇒ HttpError", result is ApiResult.HttpError)
        assertTrue("401 ⇒ non autorisé", result.isUnauthorized)
        assertEquals(401, (result as? ApiResult.HttpError)?.code ?: -1)
        assertEquals("Non connecté", (result as? ApiResult.HttpError)?.message)
    }

    @Test
    fun health_500_est_une_erreur_http() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error": "boom"}"""))

        val result = api.health()
        val error = result as? ApiResult.HttpError
        assertNotNull(error)
        assertEquals(500, error?.code ?: -1)
        assertEquals("boom", error?.message)
    }

    @Test
    fun corps_illisible_devient_un_failure_sans_crash() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("pas du json"))

        val result = api.health()
        assertTrue("corps illisible ⇒ Failure", result is ApiResult.Failure)
    }

    @Test
    fun url_invalide_devient_un_failure() {
        val broken = AuthApi(AppNet.testClient("k"), "pas-une-url")
        val result = broken.health()
        assertTrue("URL invalide ⇒ Failure", result is ApiResult.Failure)
    }
}
