package com.aih.companion.core.auth

import com.aih.companion.core.net.Json

/**
 * Réponse de `GET /api/health` (route publique, sans authentification).
 *
 * Le serveur renvoie aussi un bloc `features` (capacités) : ignoré en P0, il
 * sera lu quand le chat et le streaming arriveront.
 */
data class HealthInfo(
    val ok: Boolean,
    val service: String,
    val build: String,
    val git: String?,
) {
    companion object {
        fun parse(raw: String): HealthInfo {
            val obj = Json.parseObject(raw)
            return HealthInfo(
                ok = Json.bool(obj, "ok", false),
                service = Json.str(obj, "service"),
                build = Json.str(obj, "build"),
                git = Json.strOrNull(obj, "git"),
            )
        }
    }
}

/** Réponse de `GET /api/auth/me` (Bearer) — l'utilisateur propriétaire de la clé. */
data class AuthUser(
    val id: Int,
    val username: String,
    val displayName: String,
    val avatar: String,
    val role: String,
    val avatarUrl: String,
) {
    /** Nom à afficher : display_name sinon username. */
    val label: String get() = displayName.ifBlank { username }

    companion object {
        fun parse(raw: String): AuthUser {
            val obj = Json.parseObject(raw)
            return AuthUser(
                id = Json.int(obj, "id"),
                username = Json.str(obj, "username"),
                displayName = Json.str(obj, "display_name"),
                avatar = Json.str(obj, "avatar"),
                role = Json.str(obj, "role"),
                avatarUrl = Json.str(obj, "avatar_url"),
            )
        }
    }
}
