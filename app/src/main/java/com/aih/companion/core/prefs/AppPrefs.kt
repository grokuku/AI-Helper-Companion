package com.aih.companion.core.prefs

import com.aih.companion.core.net.Http

/** Mode de transport vers ComfyUI (utilisé en P6 ; stocké dès P0). */
enum class TransportMode(val label: String) {
    PROXY("Proxy AI-Helper"),
    DIRECT("Direct ComfyUI"),
    AUTO("Auto");

    companion object {
        fun fromKey(raw: String?): TransportMode =
            values().firstOrNull { it.name == raw } ?: PROXY
    }
}

/** Instantané complet des préférences de l'application. */
data class AppSettings(
    val baseUrl: String = "",
    val apiKey: String = "",
    val comfyUrl: String = "",
    val transportMode: TransportMode = TransportMode.PROXY,
    val presetId: String = "",
    val lastTab: String = AppPrefs.DEFAULT_TAB,
    /**
     * Adresse du pack ComfyUI sur le réseau local (onglet Dessin, mode direct),
     * saisie par l'utilisateur (ex. `http://192.168.1.20:8188`). Vide = relais.
     */
    val drawDirectUrl: String = "",
    /** « Préférer le direct sur le réseau local » (défaut ON). */
    val preferDirect: Boolean = true,
) {
    /** Vrai quand l'app peut parler à AI-Helper (URL + clé renseignées). */
    val configured: Boolean get() = baseUrl.isNotBlank() && apiKey.isNotBlank()

    /** Le champ « URL ComfyUI » n'a de sens qu'en direct ou en auto. */
    val showComfyUrl: Boolean get() = transportMode != TransportMode.PROXY
}

/**
 * Préférences persistées (SharedPreferences « aih_prefs » en production).
 *
 * Aucune dépendance Android ici : tout passe par [KeyValueStore].
 */
class AppPrefs(private val store: KeyValueStore) {

    fun read(): AppSettings = AppSettings(
        baseUrl = Http.normalizeBase(store.getString(KEY_BASE_URL) ?: ""),
        apiKey = (store.getString(KEY_API_KEY) ?: "").trim(),
        comfyUrl = Http.normalizeBase(store.getString(KEY_COMFY_URL) ?: ""),
        transportMode = TransportMode.fromKey(store.getString(KEY_TRANSPORT)),
        presetId = (store.getString(KEY_PRESET_ID) ?: "").trim(),
        lastTab = store.getString(KEY_LAST_TAB) ?: DEFAULT_TAB,
        drawDirectUrl = (store.getString(KEY_DRAW_DIRECT_URL) ?: "").trim(),
        preferDirect = store.getString(KEY_PREFER_DIRECT) != "0",
    )

    fun write(settings: AppSettings) {
        store.putString(KEY_BASE_URL, Http.normalizeBase(settings.baseUrl))
        store.putString(KEY_API_KEY, settings.apiKey.trim())
        store.putString(KEY_COMFY_URL, Http.normalizeBase(settings.comfyUrl))
        store.putString(KEY_TRANSPORT, settings.transportMode.name)
        store.putString(KEY_PRESET_ID, settings.presetId.trim())
        store.putString(KEY_LAST_TAB, settings.lastTab)
        // L'adresse du pack est gardée TELLE QUE saisie (la normalisation est
        // faite à la résolution : taper un « / » ne doit pas être effacé sous
        // les doigts de l'utilisateur).
        setDrawDirectUrl(settings.drawDirectUrl)
        setPreferDirect(settings.preferDirect)
    }

    fun setLastTab(tabKey: String) {
        store.putString(KEY_LAST_TAB, tabKey)
    }

    /**
     * Modèle de chat retenu (identifiant de `GET /api/llm-models`, qui EST le
     * `preset_id` envoyé au flux de chat). Chaîne vide → clé retirée.
     */
    fun setPresetId(presetId: String) {
        val clean = presetId.trim()
        if (clean.isEmpty()) store.remove(KEY_PRESET_ID) else store.putString(KEY_PRESET_ID, clean)
    }

    /**
     * Dernier lien de page de dessin (node AIH Phone Canvas) ouvert depuis
     * l'onglet Dessin, vide si aucun. Le jeton est à usage unique et éphémère :
     * ce lien n'est qu'un raccourci de réouverture, il peut avoir expiré.
     */
    fun getLastDrawUrl(): String = (store.getString(KEY_LAST_DRAW_URL) ?: "").trim()

    fun setLastDrawUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) store.remove(KEY_LAST_DRAW_URL) else store.putString(KEY_LAST_DRAW_URL, clean)
    }

    /**
     * Adresse du pack ComfyUI sur le réseau local (onglet Dessin, mode direct).
     * Vide = aucune tentative directe : l'app utilise le relais (le QR).
     */
    fun getDrawDirectUrl(): String = (store.getString(KEY_DRAW_DIRECT_URL) ?: "").trim()

    fun setDrawDirectUrl(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) store.remove(KEY_DRAW_DIRECT_URL) else store.putString(KEY_DRAW_DIRECT_URL, clean)
    }

    /** « Préférer le direct sur le réseau local » (défaut ON). */
    fun getPreferDirect(): Boolean = store.getString(KEY_PREFER_DIRECT) != "0"

    fun setPreferDirect(enabled: Boolean) {
        store.putString(KEY_PREFER_DIRECT, if (enabled) "1" else "0")
    }

    /**
     * Échéance (ms) jusqu'à laquelle le direct est connu KO sur ce réseau :
     * après un échec de chargement en direct, la sonde n'est plus tentée
     * pendant 5 minutes (l'app va droit au relais). 0 = aucun échec mémorisé.
     */
    fun getDirectKoUntil(): Long =
        (store.getString(KEY_DIRECT_KO_UNTIL) ?: "").trim().toLongOrNull() ?: 0L

    fun setDirectKoUntil(untilMs: Long) {
        if (untilMs <= 0L) store.remove(KEY_DIRECT_KO_UNTIL) else store.putString(KEY_DIRECT_KO_UNTIL, untilMs.toString())
    }

    fun clear() {
        store.remove(KEY_BASE_URL)
        store.remove(KEY_API_KEY)
        store.remove(KEY_COMFY_URL)
        store.remove(KEY_TRANSPORT)
        store.remove(KEY_PRESET_ID)
        store.remove(KEY_LAST_TAB)
        store.remove(KEY_LAST_DRAW_URL)
        store.remove(KEY_DRAW_DIRECT_URL)
        store.remove(KEY_PREFER_DIRECT)
        store.remove(KEY_DIRECT_KO_UNTIL)
    }

    companion object {
        const val DEFAULT_TAB = "gallery"

        const val KEY_BASE_URL = "base_url"
        const val KEY_API_KEY = "api_key"
        const val KEY_COMFY_URL = "comfy_url"
        const val KEY_TRANSPORT = "transport_mode"
        const val KEY_PRESET_ID = "preset_id"
        const val KEY_LAST_TAB = "last_tab"
        const val KEY_LAST_DRAW_URL = "last_draw_url"
        const val KEY_DRAW_DIRECT_URL = "draw_direct_url"
        const val KEY_PREFER_DIRECT = "draw_prefer_direct"
        const val KEY_DIRECT_KO_UNTIL = "draw_direct_ko_until"
    }
}
