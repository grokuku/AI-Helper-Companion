package com.aih.companion.core.prefs

/**
 * Abstraction minimale de stockage clé/valeur.
 *
 * Le reste du code (AppPrefs, view models, repositories) ne dépend que de cette
 * interface : les tests JVM utilisent [InMemoryKeyValueStore], l'application
 * utilise [SharedPrefsStore].
 */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/** Implémentation mémoire, sans aucune dépendance Android (tests JVM). */
class InMemoryKeyValueStore(initial: Map<String, String> = emptyMap()) : KeyValueStore {

    private val data = initial.toMutableMap()

    override fun getString(key: String): String? = data[key]

    override fun putString(key: String, value: String) {
        data[key] = value
    }

    override fun remove(key: String) {
        data.remove(key)
    }

    /** Copie de l'état courant (diagnostic / assertions de test). */
    fun snapshot(): Map<String, String> = data.toMap()
}
