package com.aih.companion.core.net

import org.json.JSONArray
import org.json.JSONObject

/**
 * Petits utilitaires de lecture JSON (org.json).
 *
 * Tolérants par principe : une clé absente, `null` ou d'un type inattendu
 * retombe sur la valeur par défaut au lieu de lever une exception — le serveur
 * fait autorité mais un champ optionnel ne doit jamais casser l'écran.
 */
object Json {

    fun parseObject(raw: String): JSONObject = JSONObject(raw)

    fun optObject(obj: JSONObject?, key: String): JSONObject? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return obj.optJSONObject(key)
    }

    fun optArray(obj: JSONObject?, key: String): JSONArray? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return obj.optJSONArray(key)
    }

    fun str(obj: JSONObject, key: String, def: String = ""): String {
        if (!obj.has(key) || obj.isNull(key)) return def
        return obj.optString(key, def)
    }

    fun strOrNull(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        // `optString(key, null)` compile mais déclenche un warning de type
        // (le 2ᵉ paramètre est non-nul dans le contrat JSONObject) : la clé
        // existe déjà, le défaut n'est jamais retourné.
        return obj.optString(key, "")
    }

    fun int(obj: JSONObject, key: String, def: Int = 0): Int {
        if (!obj.has(key) || obj.isNull(key)) return def
        return when (val value = obj.opt(key)) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull() ?: def
            else -> def
        }
    }

    fun long(obj: JSONObject, key: String, def: Long = 0L): Long {
        if (!obj.has(key) || obj.isNull(key)) return def
        return when (val value = obj.opt(key)) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull() ?: def
            else -> def
        }
    }

    fun intOrNull(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        }
    }

    fun doubleOrNull(obj: JSONObject, key: String): Double? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        }
    }

    fun longOrNull(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    }

    fun bool(obj: JSONObject, key: String, def: Boolean = false): Boolean {
        if (!obj.has(key) || obj.isNull(key)) return def
        return when (val value = obj.opt(key)) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> value == "1" || value.equals("true", ignoreCase = true)
            else -> def
        }
    }

    fun boolOrNull(obj: JSONObject, key: String): Boolean? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> value == "1" || value.equals("true", ignoreCase = true)
            else -> null
        }
    }

    /** Liste de chaînes ; les éléments `null` sont ignorés. */
    fun strings(obj: JSONObject, key: String): List<String> {
        val array = optArray(obj, key) ?: return emptyList()
        val out = ArrayList<String>(array.length())
        for (index in 0 until array.length()) {
            val value = array.opt(index)
            if (value != null && value != JSONObject.NULL) out.add(value.toString())
        }
        return out
    }

    /** Liste d'objets JSON d'un tableau (les éléments non-objet sont ignorés). */
    fun objects(array: JSONArray?): List<JSONObject> {
        if (array == null) return emptyList()
        val out = ArrayList<JSONObject>(array.length())
        for (index in 0 until array.length()) {
            val value = array.optJSONObject(index)
            if (value != null) out.add(value)
        }
        return out
    }
}
