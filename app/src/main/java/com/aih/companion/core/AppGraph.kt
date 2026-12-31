package com.aih.companion.core

import android.content.Context
import com.aih.companion.core.auth.AuthApi
import com.aih.companion.core.net.AppNet
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.SharedPrefsStore
import com.aih.companion.data.chat.ChatApi
import com.aih.companion.data.chat.ChatRepository
import com.aih.companion.data.gallery.GalleryApi
import com.aih.companion.data.gallery.GalleryRepository
import com.aih.companion.data.monitor.MonitorApi
import com.aih.companion.data.monitor.MonitorRepository
import com.aih.companion.feature.draw.DrawCanvasApi
import com.aih.companion.feature.draw.DrawPackProbe
import com.aih.companion.ui.AppThemeState

/**
 * Assemblage des dépendances (service locator minimal, sans DI framework).
 *
 * Les URL de base sont lues à chaque appel via [AppPrefs] : un changement dans
 * les Réglages prend effet immédiatement, sans reconstruire les objets.
 */
class AppGraph(context: Context) {

    val prefs: AppPrefs = AppPrefs(SharedPrefsStore.from(context.applicationContext))

    /** Thème d'habillage : lu par la racine (MaterialTheme) et par les Réglages. */
    val themeState: AppThemeState = AppThemeState(prefs)

    init {
        // La clé alimente l'intercepteur Bearer du client partagé.
        AppNet.setApiKey(prefs.read().apiKey)
    }

    fun authApi(): AuthApi = AuthApi(AppNet.normal) { prefs.read().baseUrl }

    fun galleryRepository(): GalleryRepository = GalleryApi(AppNet.normal) { prefs.read().baseUrl }

    /**
     * Dépôt du chat : appels courts sur le client « normal », streaming NDJSON
     * sur le client « stream » (readTimeout 0 : un tour peut durer des minutes).
     */
    fun chatRepository(): ChatRepository =
        ChatApi(AppNet.normal, { prefs.read().baseUrl }, AppNet.stream)

    /**
     * Dépôt du monitoring (P4) : instantané JSON et trame de prévisualisation en
     * octets, tous deux sur le client partagé (Bearer de l'app, aucun cache
     * client : la trame est `no-store`).
     */
    fun monitorRepository(): MonitorRepository =
        MonitorApi(AppNet.normal) { prefs.read().baseUrl }

    /**
     * Sonde du pack ComfyUI (onglet Dessin, mode direct sur le réseau local) :
     * `GET {adresse_saisie}/aih/draw-session/<jeton>` sur le client SANS Bearer
     * ([AppNet.pack]) — la clé de l'app ne sort jamais vers le pack.
     */
    fun drawProbe(): DrawPackProbe = DrawPackProbe(AppNet.pack)

    /**
     * Appels HTTP du dessin NATIF (onglet Dessin) :
     *  - client SANS Bearer ([AppNet.pack]) pour le pack et les routes de dessin
     *    publiques par jeton (la clé de l'app ne doit jamais partir vers le pack) ;
     *  - client PARTAGÉ ([AppNet.normal], Bearer de l'app) pour la SEULE route du
     *    relais qui exige l'authentification : `GET /api/comfy/draw-session/<jeton>`
     *    (elle dit quelle node est visée : cible + réglages).
     */
    fun drawCanvasApi(): DrawCanvasApi = DrawCanvasApi(AppNet.pack, AppNet.normal)
}
