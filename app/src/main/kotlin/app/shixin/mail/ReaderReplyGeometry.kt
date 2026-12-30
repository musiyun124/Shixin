package app.shixin.mail

import kotlin.math.roundToInt

private const val ReaderReplyHalfFraction = .56f

/**
 * [availableHeightPx] is the current bounded height AFTER the host's single
 * system-bars/cutout/IME inset union. [imeBottomPx] is only a visibility signal:
 * it must never be subtracted from an already inset viewport a second time.
 *
 * There is deliberately no independently animated detent fraction. During every
 * nonzero IME animation frame the panel fills the actual available viewport;
 * when IME reaches zero it returns to half height. Starting directly at the
 * half detent also avoids measuring the fixed header in a synthetic zero-height
 * entrance frame. An actually empty viewport can of course still be zero.
 */
internal fun readerReplySheetHeight(availableHeightPx: Int, imeBottomPx: Int): Int {
    val available = availableHeightPx.coerceAtLeast(0)
    if (available == 0 || imeBottomPx > 0) return available
    return (available * ReaderReplyHalfFraction).roundToInt().coerceIn(1, available)
}
