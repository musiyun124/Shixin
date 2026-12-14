package app.shixin.mail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp

// A normal scroll (distance == 0) never subscribes the list to header or scroll offsets.
// Keep the gesture gate synchronous in the nested scroll chain in MainActivity.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InboxRefresh(state: PullToRefreshState, refreshing: Boolean, canPull: () -> Boolean) {
    val visible by remember(state, refreshing, canPull) {
        derivedStateOf { state.distanceFraction > .05f && (refreshing || canPull()) }
    }
    if (!visible) return

    // The fraction changes continuously. Only the gap needs to be measured, and
    // the indicator has its own drawing layer. Keep the idle list free of a spinner.
    Box(Modifier.fillMaxWidth().layout { measurable, constraints ->
        val height = (52.dp * state.distanceFraction.coerceIn(0f, 1.6f)).roundToPx()
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        val child = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(child.width, child.height) { child.placeRelative(0, 0) }
    }, contentAlignment = Alignment.Center) {
        val ring = Modifier.size(21.dp).graphicsLayer { alpha = state.distanceFraction.coerceIn(0f, 1f) }
        val tint = colors.accentOnSurface
        if (refreshing) {
            CircularProgressIndicator(modifier = ring, color = tint, strokeWidth = 2.dp, trackColor = Color.Transparent)
        } else {
            CircularProgressIndicator(progress = { state.distanceFraction.coerceIn(0f, 1f) },
                modifier = ring, color = tint, strokeWidth = 2.dp, trackColor = Color.Transparent)
        }
    }
}
