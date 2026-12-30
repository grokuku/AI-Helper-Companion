package com.aih.companion.feature.gallery

import java.util.Locale

/** Taille lisible (Ko/Mo/Go) — fonctions pures, testables en JVM. */
fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 o"
    if (bytes < 1024L) return "$bytes o"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f Ko", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f Mo", mb)
    return String.format(Locale.US, "%.2f Go", mb / 1024.0)
}

/** Durée lisible d'une vidéo / d'un audio (`duration_ms` du serveur). */
fun formatDuration(durationMs: Long?): String {
    if (durationMs == null || durationMs <= 0L) return ""
    val totalSeconds = durationMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
