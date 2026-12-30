package com.aih.companion.core.prefs

import android.content.Context
import android.content.SharedPreferences

/** [KeyValueStore] adossé aux SharedPreferences Android (fichier « aih_prefs »). */
class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    companion object {
        const val PREFS_NAME = "aih_prefs"

        fun from(context: Context): SharedPrefsStore {
            val app = context.applicationContext
            return SharedPrefsStore(app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        }
    }
}
