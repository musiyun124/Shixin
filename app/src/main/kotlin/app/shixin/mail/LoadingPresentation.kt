package app.shixin.mail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Short work stays visually quiet. Re-key the state synchronously, not inside the effect:
 * a new request (or loading=false) must never reuse the previous request's visible frame.
 * A cancelled effect can only hold its old state object and cannot reveal a later request.
 */
@Composable
internal fun rememberDelayedLoading(
    loading: Boolean,
    key: Any? = Unit,
    delayMillis: Long = 200L
): Boolean {
    val elapsed = remember(loading, key, delayMillis) { mutableStateOf(false) }
    LaunchedEffect(loading, key, delayMillis) {
        if (loading) {
            delay(delayMillis.coerceAtLeast(0L))
            ensureActive()
            elapsed.value = true
        }
    }
    return loading && elapsed.value
}
