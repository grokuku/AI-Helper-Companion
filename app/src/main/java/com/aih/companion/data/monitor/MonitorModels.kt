package com.aih.companion.data.monitor

import com.aih.companion.core.net.Json
import org.json.JSONObject

/**
 * Instantané de monitoring du serveur (`GET /api/comfy/monitor`).
 *
 * Le corps JSON est celui du pack ComfyUI, relayé VERBATIM par AI-Helper :
 *
 * ```
 * { "queue": {"running_count", "pending_count", "running": [...], "pending": [...]},
 *   "system": {"vram_total", "vram_free", "ram_total", "ram_free",
 *              "cpu_percent", "memory_percent"},
 *   "gpu": {"util_percent", "vram_used"} | null,
 *   "preview": {"ts", "node_id", "mime", "stale"} | null,
 *   "last_runs": [{"prompt_id", "status", "completed", "images": [...]}] }
 * ```
 *
 * TOUS les champs sont nullables (pas de nvidia ⇒ `gpu` null, aucun rendu en
 * cours ⇒ `preview` null) : le parsing ne lève jamais, il retombe sur des
 * valeurs neutres — l'écran affiche « n/d » plutôt que de planter.
 */
data class MonitorSnapshot(
    val queue: QueueStats = QueueStats(),
    val system: SystemStats = SystemStats(),
    val gpu: GpuStats? = null,
    val preview: PreviewInfo? = null,
    val lastRuns: List<LastRun> = emptyList(),
) {
    companion object {

        fun parse(raw: String): MonitorSnapshot = parse(Json.parseObject(raw))

        fun parse(obj: JSONObject): MonitorSnapshot = MonitorSnapshot(
            queue = QueueStats.parse(Json.optObject(obj, "queue")),
            system = SystemStats.parse(Json.optObject(obj, "system")),
            gpu = Json.optObject(obj, "gpu")?.let { GpuStats.parse(it) },
            preview = Json.optObject(obj, "preview")?.let { PreviewInfo.parse(it) },
            lastRuns = Json.objects(Json.optArray(obj, "last_runs")).map { LastRun.parse(it) },
        )
    }
}

/** File d'exécution ComfyUI. */
data class QueueStats(
    val runningCount: Int = 0,
    val pendingCount: Int = 0,
    val running: List<QueueEntry> = emptyList(),
    val pending: List<QueueEntry> = emptyList(),
) {
    /** Un rendu est en cours ou en attente. */
    val busy: Boolean get() = runningCount > 0 || pendingCount > 0

    companion object {

        fun parse(obj: JSONObject?): QueueStats {
            if (obj == null) return QueueStats()
            val running = Json.objects(Json.optArray(obj, "running")).map { QueueEntry.parse(it) }
            val pending = Json.objects(Json.optArray(obj, "pending")).map { QueueEntry.parse(it) }
            // Les compteurs font foi ; à défaut (clé absente) on retombe sur la
            // taille des listes pour ne pas afficher « 0 » à tort.
            return QueueStats(
                runningCount = Json.intOrNull(obj, "running_count") ?: running.size,
                pendingCount = Json.intOrNull(obj, "pending_count") ?: pending.size,
                running = running,
                pending = pending,
            )
        }
    }
}

/** Une entrée de la file (`number` peut manquer selon la version de ComfyUI). */
data class QueueEntry(
    val number: Int? = null,
    val promptId: String = "",
) {
    companion object {

        fun parse(obj: JSONObject): QueueEntry = QueueEntry(
            number = Json.intOrNull(obj, "number"),
            promptId = Json.str(obj, "prompt_id"),
        )
    }
}

/** Mémoire et charge de la machine hôte (octets pour les tailles). */
data class SystemStats(
    val vramTotal: Long? = null,
    val vramFree: Long? = null,
    val ramTotal: Long? = null,
    val ramFree: Long? = null,
    val cpuPercent: Double? = null,
    val memoryPercent: Double? = null,
) {
    companion object {

        fun parse(obj: JSONObject?): SystemStats {
            if (obj == null) return SystemStats()
            return SystemStats(
                vramTotal = Json.longOrNull(obj, "vram_total"),
                vramFree = Json.longOrNull(obj, "vram_free"),
                ramTotal = Json.longOrNull(obj, "ram_total"),
                ramFree = Json.longOrNull(obj, "ram_free"),
                cpuPercent = Json.doubleOrNull(obj, "cpu_percent"),
                memoryPercent = Json.doubleOrNull(obj, "memory_percent"),
            )
        }
    }
}

/** Sonde GPU (pynvml) : `null` côté serveur quand nvidia est absent. */
data class GpuStats(
    val utilPercent: Int? = null,
    val vramUsed: Long? = null,
) {
    /** Vrai quand la sonde GPU n'a rien pu lire (tout est null). */
    val empty: Boolean get() = utilPercent == null && vramUsed == null

    companion object {

        fun parse(obj: JSONObject): GpuStats = GpuStats(
            utilPercent = Json.intOrNull(obj, "util_percent"),
            vramUsed = Json.longOrNull(obj, "vram_used"),
        )
    }
}

/** Descripteur de la dernière trame de prévisualisation (octets sur `/preview`). */
data class PreviewInfo(
    val ts: Double = 0.0,
    val nodeId: String? = null,
    val mime: String = "",
    val stale: Boolean = false,
) {
    /** Clé de version : change dès qu'une nouvelle trame arrive. */
    val key: String get() = "$ts|${nodeId.orEmpty()}"

    companion object {

        fun parse(obj: JSONObject): PreviewInfo = PreviewInfo(
            ts = Json.doubleOrNull(obj, "ts") ?: 0.0,
            nodeId = Json.strOrNull(obj, "node_id")?.takeIf { it.isNotBlank() },
            mime = Json.str(obj, "mime"),
            stale = Json.bool(obj, "stale"),
        )
    }
}

/** Dernière exécution terminée (`/history` côté ComfyUI). */
data class LastRun(
    val promptId: String = "",
    val status: String = "unknown",
    val completed: Boolean = false,
    val images: List<RunImage> = emptyList(),
) {
    /** Identifiant court (8 premiers caractères) pour l'affichage. */
    val shortId: String get() = if (promptId.length <= 8) promptId else promptId.take(8)

    companion object {

        fun parse(obj: JSONObject): LastRun = LastRun(
            promptId = Json.str(obj, "prompt_id"),
            status = Json.str(obj, "status", "unknown").ifBlank { "unknown" },
            completed = Json.bool(obj, "completed"),
            images = Json.objects(Json.optArray(obj, "images")).map { RunImage.parse(it) },
        )
    }
}

/** Référence d'une image produite par un rendu (aucun endpoint de vignette). */
data class RunImage(
    val filename: String = "",
    val subfolder: String = "",
    val type: String = "output",
    val nodeId: String? = null,
) {
    /** Chemin logique `subfolder/filename`. */
    val label: String get() = if (subfolder.isBlank()) filename else "$subfolder/$filename"

    companion object {

        fun parse(obj: JSONObject): RunImage = RunImage(
            filename = Json.str(obj, "filename"),
            subfolder = Json.str(obj, "subfolder"),
            type = Json.str(obj, "type", "output").ifBlank { "output" },
            nodeId = Json.strOrNull(obj, "node_id")?.takeIf { it.isNotBlank() },
        )
    }
}
