package com.aih.companion.core.net

import okio.Buffer
import okio.BufferedSource
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Découpe d'un flux d'octets NDJSON en lignes (séparateur `\n`).
 *
 * Cœur PUR (aucune dépendance Android, aucun réseau) : c'est la pièce testable
 * du lecteur NDJSON. Un chunk peut s'arrêter n'importe où (au milieu d'une ligne,
 * voire au milieu d'un caractère UTF-8 multi-octets) : les octets sont accumulés
 * et la ligne n'est décodée qu'une fois complète (un `\n` — 0x0A — ne peut pas
 * apparaître dans une séquence UTF-8 multi-octets, le découpage est donc sûr).
 */
class NdjsonLineSplitter {

    private val current = ByteArrayOutputStream()

    /**
     * Ajoute [chunk] et retourne les lignes TERMINÉES par un `\n` qu'il contient
     * (le reliquat éventuel reste en attente du prochain chunk).
     */
    fun feed(chunk: ByteArray): List<String> {
        val lines = ArrayList<String>()
        for (byte in chunk) {
            if (byte == NL) {
                lines.add(take())
            } else {
                current.write(byte.toInt())
            }
        }
        return lines
    }

    /**
     * Dernière ligne, non terminée par `\n` (fin de flux) ; `null` si le
     * reliquat est vide. Remet le splitter à zéro.
     */
    fun flush(): String? = if (current.size() == 0) null else take()

    private fun take(): String {
        val line = String(current.toByteArray(), Charsets.UTF_8)
        current.reset()
        return line
    }

    private companion object {
        const val NL = 0x0A.toByte()
    }
}

/**
 * Lecture NDJSON (« newline-delimited JSON ») : une ligne = un objet JSON.
 *
 * Le serveur AI-Helper répond en `application/x-ndjson` sur
 * `/api/keywords/llm-process/stream` : `start`, puis des `delta`, des
 * `keepalive`, et enfin `done` ou `error`.
 *
 * Tolérance assumée : une ligne vide, un `\r` final ou une ligne illisible sont
 * IGNORÉS (le flux ne casse pas pour autant) ; c'est l'appelant qui décide quoi
 * faire d'un `status` inconnu.
 */
object Ndjson {

    /** Objet JSON d'une ligne ; `null` si la ligne est vide ou illisible. */
    fun parseLine(raw: String): JSONObject? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lit [source] jusqu'à la fin du flux et appelle [onObject] pour chaque ligne
     * JSON exploitable, AU FIL DE L'EAU (chaque ligne est livrée dès réception).
     *
     * BLOQUANT : à appeler depuis un dispatcher IO (ou depuis un `flow { }` sur
     * lequel on a appliqué `flowOn(io)`). [onObject] est `suspend` pour pouvoir
     * émettre directement dans un `flow { }`.
     */
    suspend fun read(source: BufferedSource, onObject: suspend (JSONObject) -> Unit) {
        val splitter = NdjsonLineSplitter()
        val buffer = Buffer()
        while (true) {
            val read = source.read(buffer, CHUNK_BYTES)
            if (read <= 0L) break
            for (line in splitter.feed(buffer.readByteArray())) {
                parseLine(line)?.let { onObject(it) }
            }
        }
        splitter.flush()?.let { line -> parseLine(line)?.let { onObject(it) } }
    }

    private const val CHUNK_BYTES = 8_192L
}
