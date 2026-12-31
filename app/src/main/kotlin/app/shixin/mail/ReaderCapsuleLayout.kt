package app.shixin.mail

/** All dimensions are in dp. The same middle cell anchors both states of the capsule. */
internal data class ReaderCapsuleLayout(
    val side: Float,
    val label: Float,
    val arrow: Float,
    val font: Float,
) {
    val middle get() = label + arrow
    val width get() = middle + 2 * side
}

internal fun readerCapsuleLayout(widthDp: Float, fontDp: Float, language: String): ReaderCapsuleLayout {
    val available = widthDp.coerceAtLeast(0f)
    // All supported labels are full-width CJK. Reserve 12dp per label plus a 36dp arrow,
    // then let all three labels grow together up to the user's preferred size.
    val glyphs = 4 + language.length
    val compactFont = (available - 72f) / glyphs
    val font = minOf(compactFont, fontDp).coerceIn(12f, 20f)
    // Spend up to 40dp of surplus on the two sides (16 each), label (4) and arrow (4).
    val room = ((available - glyphs * font - 72f) / 40f).coerceIn(0f, 1f)
    val side = 2 * font + 12f + 16f * room
    val label = language.length * font + 12f + 4f * room
    val arrow = 36f + 4f * room
    // Very small split windows: keep all four actions rather than clipping the last one.
    val scale = minOf(1f, available / (2 * side + label + arrow))
    return ReaderCapsuleLayout(side * scale, label * scale, arrow * scale, (font * scale).coerceAtLeast(10f))
}
