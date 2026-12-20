package app.shixin.mail

/** Terminal translation states are the only ones allowed to swap the full reader page. */
internal fun googleResultTerminal(result: GoogleResult?): Boolean =
    result == null || result.complete || result.failure != null ||
        (result.total > 0 && result.completed >= result.total)

/**
 * Full-page fallback commit predicate. While a plan is active only terminal results may replace
 * the whole reader HTML; incremental in-place updates use [readerIncrementalCommit] instead.
 * Clearing the plan always restores the original body (the caller skips reloading when unchanged).
 */
internal fun readerTranslationCommit(plan: GooglePlan?, result: GoogleResult?): Boolean =
    plan == null || googleResultTerminal(result)

/** Incremental DOM updates may apply every completed chunk, including non-terminal results. */
internal fun readerIncrementalCommit(plan: GooglePlan?, result: GoogleResult?): Boolean =
    plan != null

/** A computed HTML/edits may commit only if the result it was built from is still latest. */
internal fun readerResultCurrent(computed: GoogleResult?, latest: GoogleResult?): Boolean =
    computed == latest

/** Avoid reloading the WebView when the target HTML equals what is already displayed. */
internal fun readerContentChanged(current: String, next: String): Boolean = current != next

internal const val READER_MIN_HEIGHT_DP = 80
internal const val READER_HEIGHT_BUFFER_DP = 2

/** CSS content height and layout viewport width returned by the WebView height script. */
internal data class ReaderCssSize(val height: Double, val width: Double)

/**
 * Converts a CSS-pixel content height into dp using the CSS viewport width ratio.
 *
 * Android WebView with `width=device-width,initial-scale=1` maps 1 CSS px to roughly 1 dp
 * (physical px = CSS px * density), so density must not be divided out again. When the page
 * uses a fixed viewport (for example `width=600` on a 360dp-wide view), the layout viewport
 * width is 600 CSS px and the page is scaled to fit, giving heightDp = h * viewWidthDp / w.
 *
 * Non-positive or non-finite inputs return [minDp]. [bufferDp] is added before clamping to
 * [minDp]..[maxDp] so the last line is not clipped.
 */
internal fun readerHeightDp(
    cssHeight: Double,
    cssViewportWidth: Double,
    viewWidthDp: Double,
    minDp: Int,
    maxDp: Int,
    bufferDp: Int = 0
): Int {
    val safeMin = minDp.coerceAtLeast(1)
    val safeMax = maxDp.coerceAtLeast(safeMin)
    if (!cssHeight.isFinite() || cssHeight <= 0.0) return safeMin
    if (!cssViewportWidth.isFinite() || cssViewportWidth <= 0.0) return safeMin
    if (!viewWidthDp.isFinite() || viewWidthDp <= 0.0) return safeMin
    val scaled = cssHeight * viewWidthDp / cssViewportWidth
    if (scaled.isNaN() || scaled <= 0.0) return safeMin
    val buffered = if (scaled.isFinite()) scaled + bufferDp.coerceAtLeast(0).toDouble() else scaled
    val clamped = buffered.coerceIn(safeMin.toDouble(), safeMax.toDouble())
    return kotlin.math.ceil(clamped).toInt().coerceIn(safeMin, safeMax)
}

/**
 * Parses the `{"h": CSS height, "w": CSS viewport width}` payload returned by the WebView
 * height script. Handles both a raw JSON object and the JSON-string-encoded form produced by
 * `JSON.stringify` through `evaluateJavascript`. Missing fields, null/NaN/Infinity, negative
 * height, or non-positive viewport width return null.
 */
internal fun parseReaderCssSize(raw: String?): ReaderCssSize? {
    var text = raw?.trim() ?: return null
    if (text.isEmpty() || text == "null" || text == "undefined") return null
    if (text.startsWith("\"")) {
        text = unquoteJsonString(text)?.trim() ?: return null
        if (text.isEmpty() || text == "null" || text == "undefined") return null
    }
    if (!text.startsWith("{") || !text.endsWith("}")) return null
    val height = jsonNumberField(text, "h") ?: return null
    val width = jsonNumberField(text, "w") ?: return null
    if (!height.isFinite() || !width.isFinite() || height < 0.0 || width <= 0.0) return null
    return ReaderCssSize(height, width)
}

private fun unquoteJsonString(text: String): String? {
    if (text.length < 2 || text.first() != '"' || text.last() != '"') return null
    val out = StringBuilder(text.length - 2)
    var i = 1
    val end = text.length - 1
    while (i < end) {
        val c = text[i]
        if (c == '\\' && i + 1 < end) {
            i++
            when (val escaped = text[i]) {
                '"' -> out.append('"')
                '\\' -> out.append('\\')
                '/' -> out.append('/')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    if (i + 4 < end) {
                        val code = text.substring(i + 1, i + 5).toIntOrNull(16)
                        if (code != null) {
                            out.append(code.toChar())
                            i += 4
                        } else out.append(escaped)
                    } else out.append(escaped)
                }
                else -> out.append(escaped)
            }
        } else out.append(c)
        i++
    }
    return out.toString()
}

private fun jsonNumberField(json: String, name: String): Double? {
    val key = "\"$name\""
    var index = json.indexOf(key)
    if (index < 0) return null
    index += key.length
    while (index < json.length && json[index].isWhitespace()) index++
    if (index >= json.length || json[index] != ':') return null
    index++
    while (index < json.length && json[index].isWhitespace()) index++
    if (index >= json.length) return null
    val start = index
    if (json[index] == '"') {
        index++
        while (index < json.length && json[index] != '"') {
            if (json[index] == '\\' && index + 1 < json.length) index++
            index++
        }
        if (index >= json.length) return null
        val value = json.substring(start + 1, index).toDoubleOrNull() ?: return null
        return if (value.isFinite() && value >= 0.0) value else null
    }
    while (index < json.length && json[index] != ',' && json[index] != '}' && !json[index].isWhitespace()) {
        index++
    }
    val text = json.substring(start, index).trim()
    if (text.isEmpty() || text == "null") return null
    val value = text.toDoubleOrNull() ?: return null
    return if (value.isFinite() && value >= 0.0) value else null
}
