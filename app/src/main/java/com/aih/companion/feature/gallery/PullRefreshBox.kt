package com.aih.companion.feature.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * Pull-to-refresh minimal, écrit sur les API STABLES de Compose
 * (`Modifier.nestedScroll` + observation des pointeurs) : le socle est figé sur
 * Compose 1.5.0 / material3 1.1.2, où l'API `pulltorefresh` n'est pas encore
 * celle de `PullToRefreshBox`.
 *
 * Le tirage vers le bas au sommet de la liste arme l'indicateur ; le relâcher
 * au-delà du seuil déclenche [onRefresh].
 */
@Composable
fun PullRefreshBox(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val thresholdPx = with(LocalDensity.current) { Threshold.toPx() }
    val maxPullPx = thresholdPx * 1.6f
    var pullPx by remember { mutableStateOf(0f) }
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val currentRefreshing by rememberUpdatedState(refreshing)

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // L'utilisateur remonte : on rend d'abord le tirage accumulé.
            if (available.y < 0f && pullPx > 0f) {
                val consumed = minOf(-available.y, pullPx)
                pullPx -= consumed
                return Offset(0f, -consumed)
            }
            return Offset.Zero
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            // Liste déjà au sommet et doigt vers le bas : on accumule le tirage.
            if (available.y > 0f && !currentRefreshing) {
                pullPx = minOf(maxPullPx, pullPx + available.y * 0.5f)
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }
    }

    Box(
        modifier = modifier
            .nestedScroll(connection)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var wasPressed = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val pressed = event.changes.any { it.pressed }
                        if (pressed) {
                            wasPressed = true
                        } else if (wasPressed) {
                            wasPressed = false
                            val armed = pullPx >= thresholdPx && !currentRefreshing
                            pullPx = 0f
                            if (armed) currentOnRefresh()
                        }
                    }
                }
            },
    ) {
        content()

        if (refreshing || pullPx > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                if (refreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = if (pullPx >= thresholdPx) "Relâchez pour rafraîchir" else "Tirez pour rafraîchir",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

private val Threshold = 72.dp
