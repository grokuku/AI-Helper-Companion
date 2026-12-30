package com.aih.companion.ui

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import com.aih.companion.core.net.AppNet

/**
 * ImageLoader Coil unique de l'application.
 *
 * Il s'appuie sur le client OkHttp PARTAGÉ ([AppNet.normal]) : c'est ce qui
 * permet aux vignettes (`/api/media/<id>/thumbnail`) d'être servies avec
 * l'en-tête `Authorization: Bearer` — sans lui, le serveur répond 401 et
 * aucune image ne s'affiche.
 *
 * Cache disque Coil borné (vignettes) : pas de Room, pas de base locale.
 */
object AppImageLoader {

    private const val DISK_CACHE_BYTES = 256L * 1024L * 1024L

    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: Context): ImageLoader {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val appContext = context.applicationContext
            val created = ImageLoader.Builder(appContext)
                .okHttpClient(AppNet.normal)
                .diskCache {
                    DiskCache.Builder()
                        .directory(appContext.cacheDir.resolve("aih_images"))
                        .maxSizeBytes(DISK_CACHE_BYTES)
                        .build()
                }
                .crossfade(true)
                .build()
            instance = created
            return created
        }
    }
}
