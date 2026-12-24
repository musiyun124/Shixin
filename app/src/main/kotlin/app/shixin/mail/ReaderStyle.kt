package app.shixin.mail

/**
 * Filter applied to the whole mail body in dark mode.
 *
 * Inverting + rotating the hue by 180 degrees maps light sender backgrounds (white, #f5f5f5)
 * to dark ones and dark sender text (#202124, #474747, rgba(0,0,0,.87)) to light text,
 * preserving each sender's contrast relationships. Images and embedded media receive the
 * same filter a second time so their original colors are restored.
 */
internal const val READER_DARK_FILTER = "invert(1) hue-rotate(180deg)"

/**
 * Injected base styles for the reader WebView.
 *
 * Both html and body are transparent with !important so the WebView never paints a white
 * sheet (or a white card edge) over the reader background, even when the sender's own
 * <style> declares a white body background. Base ink and link colors are the light-theme
 * values; in dark mode [READER_DARK_FILTER] inverts the rendered body (and restores media).
 */
internal fun readerMobileStyle(size: Int, dark: Boolean): String {
    val darkRules = if (dark) """
body{filter:$READER_DARK_FILTER}
img,picture,video,canvas,svg{filter:$READER_DARK_FILTER}
""" else ""
    return """
html{font-size:${size}px;-webkit-text-size-adjust:100%;background:transparent!important}
body{margin:0;color:#202124;background:transparent!important;overflow-wrap:anywhere;font:1rem/1.55 sans-serif}
img{max-width:100%;height:auto;vertical-align:middle}img:not([src]){display:none}
table{max-width:100%!important}
td,th{overflow-wrap:anywhere}
pre{white-space:pre-wrap}
a{color:#0868cb}
$darkRules"""
}
