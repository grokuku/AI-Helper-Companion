package com.aih.companion.core.prefs

import com.aih.companion.core.net.Http

/**
 * Mode de transport — SEUL sélecteur effectif du chemin réseau (API et dessin).
 *
 *  - [PROXY] : relais AI-Helper seulement (le pack n'est jamais contacté) ;
 *  - [AUTO] : sonde le pack puis repli sur le relais AI-Helper ;
 *  - [DIRECT] : pack seulement (aucun repli : erreur franche s'il est injoignable).
 */
enum class TransportMode(val label: String) {
    PROXY("Proxy AI-Helper"),
    DIRECT("Direct ComfyUI"),
    AUTO("Auto");

    companion object {
        /** Mode par défaut quand rien n'a jamais été enregistré : [AUTO]. */
        val DEFAULT: TransportMode = AUTO

        fun fromKey(raw: String?): TransportMode =
            values().firstOrNull { it.name == raw } ?: DEFAULT
    }
}

/** Instantané complet des préférences de l'application. */
data class AppSettings(
    val baseUrl: String = "",
    val apiKey: String = "",
    /**
     * Adresse du pack ComfyUI — RÉGLAGE UNIQUE, utilisé par l'onglet Dessin
     * (mode direct/auto) : ex. `http://10.10.0.5:9001`. Vide = aucune tentative
     * directe.
     */
    val comfyUrl: String = "",
    val transportMode: TransportMode = TransportMode.PROXY,
    val presetId: String = "",
    val lastTab: String = AppPrefs.DEFAULT_TAB,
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
        comfyUrl = readComfyUrl(),
        transportMode = readTransportMode(),
        presetId = (store.getString(KEY_PRESET_ID) ?: "").trim(),
        lastTab = store.getString(KEY_LAST_TAB) ?: DEFAULT_TAB,
    )

    /**
     * Adresse du pack ComfyUI (réglage unique).
     *
     * MIGRATION : les versions antérieures avaient DEUX adresses (celle du bloc
     * Serveur/Transport et un doublon « Adresse de mon ComfyUI sur le réseau
     * local » dans la section Dessin, clé [KEY_DRAW_DIRECT_URL]). Si la nouvelle
     * est vide, l'ancienne est reprise (et la clé ancienne retirée) — sinon
     * l'adresse qu'avait saisie l'utilisateur serait perdue.
     */
    private fun readComfyUrl(): String {
        val current = Http.normalizeBase(store.getString(KEY_COMFY_URL) ?: "")
        if (current.isNotEmpty()) return current
        val legacy = Http.normalizeBase(store.getString(KEY_DRAW_DIRECT_URL) ?: "")
        if (legacy.isEmpty()) return ""
        store.putString(KEY_COMFY_URL, legacy)
        store.remove(KEY_DRAW_DIRECT_URL)
        return legacy
    }

    fun write(settings: AppSettings) {
        store.putString(KEY_BASE_URL, Http.normalizeBase(settings.baseUrl))
        store.putString(KEY_API_KEY, settings.apiKey.trim())
        store.putString(KEY_COMFY_URL, Http.normalizeBase(settings.comfyUrl))
        store.putString(KEY_TRANSPORT, settings.transportMode.name)
        store.putString(KEY_PRESET_ID, settings.presetId.trim())
        store.putString(KEY_LAST_TAB, settings.lastTab)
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
     * Adresse du pack ComfyUI (réglage unique, lu par l'onglet Dessin). Gardée
     * TELLE QUE saisie (la normalisation est faite à la résolution : taper un
     * « / » ne doit pas être effacé sous les doigts de l'utilisateur).
     */
    fun getComfyUrl(): String = (store.getString(KEY_COMFY_URL) ?: "").trim()

    fun setComfyUrl(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) store.remove(KEY_COMFY_URL) else store.putString(KEY_COMFY_URL, clean)
    }

    /** Mode de transport effectif (voir [TransportMode]). */
    fun getTransportMode(): TransportMode = readTransportMode()

    /**
     * Enregistre le mode de transport. Le mode EXPLICITE fait désormais foi : la
     * clé de l'ancienne case « Préférer le direct » est retirée (elle n'est plus
     * qu'une source de migration).
     */
    fun setTransportMode(mode: TransportMode) {
        store.putString(KEY_TRANSPORT, mode.name)
        store.remove(KEY_PREFER_DIRECT)
    }

    /**
     * Mode de transport enregistré, sinon converti depuis l'ANCIENNE case
     * « Préférer le direct sur le réseau local » (installation antérieure au
     * sélecteur) : cochée → [TransportMode.AUTO] (sonde puis relais), décochée →
     * [TransportMode.PROXY] (relais seulement). Un mode explicitement choisi
     * fait toujours foi.
     */
    private fun readTransportMode(): TransportMode {
        val raw = store.getString(KEY_TRANSPORT)
        if (!raw.isNullOrBlank()) return TransportMode.fromKey(raw)
        return if (store.getString(KEY_PREFER_DIRECT) == "0") {
            TransportMode.PROXY
        } else {
            TransportMode.DEFAULT
        }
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

        /**
         * ANCIEN doublon « Adresse de mon ComfyUI sur le réseau local » (section
         * Dessin) : plus lu que pour la migration vers [KEY_COMFY_URL]
         * (voir [readComfyUrl]).
         */
        const val KEY_DRAW_DIRECT_URL = "draw_direct_url"

        /**
         * ANCIENNE case « Préférer le direct sur le réseau local » : plus lue que
         * pour la migration vers [KEY_TRANSPORT] (voir [readTransportMode]).
         */
        const val KEY_PREFER_DIRECT = "draw_prefer_direct"
        const val KEY_DIRECT_KO_UNTIL = "draw_direct_ko_until"
    }
}
