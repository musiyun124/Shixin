package app.shixin.mail

/**
 * Pure validity rule shared by WebView callbacks and delayed layer work. A callback may touch
 * its WebView only while its layer is alive, the renderer has not died, and the callback still
 * belongs to the layer's current WebView.
 */
internal fun readerViewCallbackValid(
    alive: Boolean,
    rendererGone: Boolean,
    viewMatches: Boolean,
    destroyed: Boolean = false,
): Boolean = alive && !destroyed && !rendererGone && viewMatches

/** Full layer callback rule: the layer must also still be a member of the active layer list. */
internal fun readerLayerCallbackValid(
    alive: Boolean,
    member: Boolean,
    rendererGone: Boolean,
    viewMatches: Boolean,
    destroyed: Boolean = false,
): Boolean = member && readerViewCallbackValid(alive, rendererGone, viewMatches, destroyed)

/**
 * Snapshot only outgoing layers. Losing focus can synchronously run Android focus search, so
 * block re-entry before clearing, recheck ownership, and finish before publishing removal.
 */
internal inline fun <L, V : Any> retireReaderLayers(
    layers: MutableList<L>,
    outgoing: (L) -> Boolean,
    liveView: (L) -> V?,
    blockFocus: (V) -> Unit,
    hasFocus: (V) -> Boolean,
    clearFocus: (V) -> Unit,
    invalidate: (L) -> Unit,
): Boolean {
    val removed = layers.filter(outgoing)
    if (removed.isEmpty()) return false
    for (layer in removed) {
        val view = liveView(layer)
        if (view != null) {
            blockFocus(view) // setFocusable(false) may itself clear focus.
            if (liveView(layer) === view && hasFocus(view)) clearFocus(view)
        }
        invalidate(layer)
    }
    return layers.removeAll(removed)
}

internal enum class ReaderLayerRecovery {
    NONE,
    REVEAL_VISIBLE,
    PROMOTE_READY,
}

/**
 * Chooses how to recover visible content after a layer removal. In particular, an old visible
 * layer whose reveal was skipped while a pending layer existed must be revealed directly once
 * that pending layer is gone; otherwise its alpha stays at zero forever.
 */
internal fun readerLayerRecovery(
    hasVisibleRevealed: Boolean,
    hasVisibleReady: Boolean,
    hasReady: Boolean,
): ReaderLayerRecovery = when {
    hasVisibleRevealed -> ReaderLayerRecovery.NONE
    hasVisibleReady -> ReaderLayerRecovery.REVEAL_VISIBLE
    hasReady -> ReaderLayerRecovery.PROMOTE_READY
    else -> ReaderLayerRecovery.NONE
}
