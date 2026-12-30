package com.aih.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

/** Tests JVM purs (aucune dépendance Android) de l'horodatage /api/preview/recent. */
class PreviewTimestampTest {

    @Test
    fun vide_donne_zero() {
        assertEquals(0L, parsePreviewTimestamp(""))
    }

    @Test
    fun illisible_donne_zero() {
        assertEquals(0L, parsePreviewTimestamp("pas-une-date"))
    }

    @Test
    fun date_iso_est_parsee() {
        val raw = "2026-12-30T11:49:00"
        val ts = parsePreviewTimestamp(raw)
        assertTrue("timestamp attendu > 0", ts > 0L)

        // Re-sérialisation avec le même format : on retrouve la même date.
        val back = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(java.util.Date(ts))
        assertEquals(raw, back)
    }

    @Test
    fun date_iso_avec_millisecondes_reste_lisible() {
        // SimpleDateFormat est permissif : le suffixe est ignoré, la date reste extraite.
        val ts = parsePreviewTimestamp("2026-12-30T11:49:00.123")
        assertTrue(ts > 0L)
    }
}
