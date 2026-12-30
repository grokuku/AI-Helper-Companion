package com.aih.companion.core

import android.content.Context
import com.aih.companion.core.auth.AuthApi
import com.aih.companion.core.net.AppNet
import com.aih.companion.core.prefs.AppPrefs
import com.aih.companion.core.prefs.SharedPrefsStore
import com.aih.companion.data.gallery.GalleryApi
import com.aih.companion.data.gallery.GalleryRepository

/**
 * Assemblage des dépendances (service locator minimal, sans DI framework).
 *
 * Les URL de base sont lues à chaque appel via [AppPrefs] : un changement dans
 * les Réglages prend effet immédiatement, sans reconstruire les objets.
 */
class AppGraph(context: Context) {

    val prefs: AppPrefs = AppPrefs(SharedPrefsStore.from(context.applicationContext))

    init {
        // La clé alimente l'intercepteur Bearer du client partagé.
        AppNet.setApiKey(prefs.read().apiKey)
    }

    fun authApi(): AuthApi = AuthApi(AppNet.normal) { prefs.read().baseUrl }

    fun galleryRepository(): GalleryRepository = GalleryApi(AppNet.normal) { prefs.read().baseUrl }
}
