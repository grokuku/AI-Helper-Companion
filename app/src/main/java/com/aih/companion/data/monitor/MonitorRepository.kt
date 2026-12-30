package com.aih.companion.data.monitor

import com.aih.companion.core.net.ApiResult

/**
 * Accès au monitoring du serveur (instantané + trame de prévisualisation).
 *
 * Interface pure (aucune dépendance Android) : l'implémentation HTTP est
 * [MonitorApi], les tests de view model utilisent un faux dépôt en mémoire.
 * Les appels sont BLOQUANTS → à exécuter sur un dispatcher IO.
 */
interface MonitorRepository {

    /** `GET /api/comfy/monitor` (Bearer) → instantané complet. */
    fun snapshot(): ApiResult<MonitorSnapshot>

    /**
     * `GET /api/comfy/monitor/preview` (Bearer) → octets de la dernière trame.
     *
     * 404 = aucune trame en cours (pas une panne) : l'appelant distingue ce cas
     * par le code HTTP.
     */
    fun preview(): ApiResult<ByteArray>
}
