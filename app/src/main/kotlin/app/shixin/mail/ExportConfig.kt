package app.shixin.mail

import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

internal enum class ExportContent { ORIGINAL, BILINGUAL, TRANSLATED }
internal enum class ExportQuality(val scale: Float) { STANDARD(2f), HD(3f) }
internal data class ExportConfig(
    val content: ExportContent = ExportContent.ORIGINAL,
    val quality: ExportQuality = ExportQuality.HD,
    val showLogo: Boolean = false,
    val scope: ExportScope = ExportScope.FULL,
    val selection: ExportSelection? = null,
)

internal object ExportMetrics {
    const val CSS_WIDTH = 400
    const val MAX_IMAGE_HEIGHT_PX = 10_000
    const val MAX_BITMAP_PIXELS = 8_000_000L
    const val MAX_IMAGES = 12
    const val BORDER_COLOR = 0xFFDCE3EB.toInt()
    const val CARD_RADIUS_1080 = 20f
    const val CARD_PADDING_1080 = 10f
    const val LOGO_HEIGHT_1080 = 18f

    fun outputWidth(cfg: ExportConfig): Int = round(CSS_WIDTH * cfg.quality.scale).toInt()
    fun paddingPx(outputWidth: Int): Int =
        (outputWidth * (CARD_PADDING_1080 / 1080f)).roundToInt().coerceAtLeast(2)
    fun radiusPx(outputWidth: Int): Int = (outputWidth * (CARD_RADIUS_1080 / 1080f)).roundToInt()
    fun logoHeightPx(outputWidth: Int): Int =
        (outputWidth * (LOGO_HEIGHT_1080 / 1080f)).roundToInt().coerceAtLeast(6)
    fun contentWidthPx(outputWidth: Int): Int = outputWidth - 2 * paddingPx(outputWidth)
    fun maxImageHeightPx(outputWidth: Int): Int =
        if (outputWidth <= 0) 0 else min(MAX_IMAGE_HEIGHT_PX.toLong(), MAX_BITMAP_PIXELS / outputWidth).toInt()
    fun borderWidthPx(outputWidth: Int): Float = max(1f, round(outputWidth / 1080f))
}
