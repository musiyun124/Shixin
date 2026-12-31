package app.shixin.mail

/** Keep the last usable width through height-only layout changes and transient collapses. */
internal fun readerViewportWidthChanged(currentPx: Int, measuredPx: Int): Boolean =
    measuredPx > 0 && measuredPx != currentPx

/** Only fixed-layout mail needs to wait for a positive width before creating its first page. */
internal fun readerViewportMeta(designWidth: Int?, widthPx: Int, density: Float): String? {
    if (designWidth != null && designWidth > 0) {
        if (widthPx <= 0) return null
        if (designWidth > widthPx / density) return "width=$designWidth"
    }
    return "width=device-width,initial-scale=1"
}
