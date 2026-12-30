package com.aih.companion.feature.monitor

import com.aih.companion.data.monitor.MonitorSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Valeur affichée quand le serveur ne fournit pas la mesure. */
const val NOT_AVAILABLE = "n/d"

/**
 * Calculs d'affichage du monitoring : jauges (pourcentages BORNÉS 0..100,
 * division par zéro et champs nullables gérés) et mise en forme des tailles.
 * Fonctions pures, testées en JVM.
 */
object MonitorMetrics {

    /** Pourcentage d'un couple (utilisé, total) ; null si incomplet ou total nul. */
    fun percent(used: Long?, total: Long?): Int? {
        if (used == null || total == null || total <= 0L) return null
        val raw = (used.toDouble() / total.toDouble()) * 100.0
        return clampPercent(raw)
    }

    /** Fraction 0..1 pour une jauge ; null si non calculable. */
    fun fraction(used: Long?, total: Long?): Float? {
        if (used == null || total == null || total <= 0L) return null
        return (used.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    /** Pourcentage déjà fourni par le serveur (0..100), borné et arrondi. */
    fun percentOf(value: Double?): Int? = value?.let { clampPercent(it) }

    /** Idem pour un entier (sonde GPU). */
    fun percentOf(value: Int?): Int? = value?.let { it.coerceIn(0, 100) }

    fun clampPercent(value: Double): Int = value.roundToInt().coerceIn(0, 100)

    /** Mémoire vidéo totale (octets) d'après l'instantané. */
    fun vramTotal(snapshot: MonitorSnapshot): Long? = snapshot.system.vramTotal

    /**
     * Mémoire vidéo utilisée : la sonde nvidia (`gpu.vram_used`) est la plus
     * fiable quand elle existe, sinon on la déduit de `vram_total - vram_free`.
     */
    fun vramUsed(snapshot: MonitorSnapshot): Long? {
        snapshot.gpu?.vramUsed?.let { return it }
        val total = snapshot.system.vramTotal
        val free = snapshot.system.vramFree
        if (total == null || free == null) return null
        return (total - free).coerceAtLeast(0L)
    }

    /** RAM utilisée (octets) : `ram_total - ram_free`. */
    fun ramUsed(snapshot: MonitorSnapshot): Long? {
        val total = snapshot.system.ramTotal
        val free = snapshot.system.ramFree
        if (total == null || free == null) return null
        return (total - free).coerceAtLeast(0L)
    }

    /** Pourcentage RAM : `memory_percent` si fourni, sinon calculé. */
    fun ramPercent(snapshot: MonitorSnapshot): Int? =
        percentOf(snapshot.system.memoryPercent) ?: percent(ramUsed(snapshot), snapshot.system.ramTotal)

    /** Pourcentage VRAM (jauge) : calculé sur les octets, sinon déduit de la RAM totale. */
    fun vramPercent(snapshot: MonitorSnapshot): Int? =
        percent(vramUsed(snapshot), vramTotal(snapshot))

    /** Taille lisible en unités binaires (« 6,2 Go ») ou « n/d ». */
    fun bytesText(value: Long?): String {
        if (value == null || value < 0L) return NOT_AVAILABLE
        if (value < KIB) return "$value o"
        // `index` désigne l'unité d'APRÈS la division : -1 avant la première
        // (les octets sont traités ci-dessus), 0 = « Ko », etc.
        var scaled = value.toDouble()
        var index = -1
        while (scaled >= KIB && index < UNITS.lastIndex) {
            scaled /= KIB.toDouble()
            index++
        }
        val tenths = (scaled * 10.0).roundToInt()
        return "${tenths / 10},${tenths % 10} ${UNITS[index]}"
    }

    /** « 52 % » ou « n/d ». */
    fun percentText(percent: Int?): String = if (percent == null) NOT_AVAILABLE else "$percent %"

    /** Heure du dernier succès (« 14:03:22 ») ou « n/d ». */
    fun clockText(epochMs: Long?, zone: TimeZone = TimeZone.getDefault()): String {
        if (epochMs == null || epochMs <= 0L) return NOT_AVAILABLE
        val format = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
        format.timeZone = zone
        return format.format(Date(epochMs))
    }

    /** Ancienneté lisible du dernier succès (« il y a 4 s »). */
    fun ageText(epochMs: Long?, now: Long): String {
        if (epochMs == null || epochMs <= 0L) return NOT_AVAILABLE
        val seconds = ((now - epochMs) / 1000L).coerceAtLeast(0L)
        return when {
            seconds < 2L -> "à l'instant"
            seconds < 60L -> "il y a $seconds s"
            seconds < 3600L -> "il y a ${seconds / 60L} min"
            else -> "il y a ${seconds / 3600L} h"
        }
    }

    /** Libellé du statut d'un rendu passé. */
    fun runStatusText(status: String, completed: Boolean): String = when {
        status.equals("success", ignoreCase = true) -> "réussi"
        status.equals("error", ignoreCase = true) -> "échec"
        status.equals("interrupted", ignoreCase = true) -> "interrompu"
        status.equals("unknown", ignoreCase = true) && completed -> "terminé"
        status.isBlank() -> if (completed) "terminé" else "statut inconnu"
        else -> status
    }

    private const val KIB = 1024L
    private val UNITS = listOf("Ko", "Mo", "Go", "To")
}
