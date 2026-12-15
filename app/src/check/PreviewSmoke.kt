package app.shixin.mail

import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.*

private class Sample(val w: Int, val h: Int) : Measurable {
    var at: IntOffset? = null
    override val parentData: Any? = null
    override fun minIntrinsicWidth(height: Int) = w
    override fun maxIntrinsicWidth(height: Int) = w
    override fun minIntrinsicHeight(width: Int) = h
    override fun maxIntrinsicHeight(width: Int) = h
    override fun measure(constraints: Constraints): Placeable = object : Placeable() {
        init { measuredSize = IntSize(w,h) }
        override fun get(alignmentLine: AlignmentLine) = AlignmentLine.Unspecified
        override fun placeAt(position: IntOffset, zIndex: Float, layerBlock: (GraphicsLayerScope.() -> Unit)?) {
            check(at == null)
            at = position
        }
    }
}

private object PreviewScope : MeasureScope {
    override val density = 3f
    override val fontScale = 1f
    override val layoutDirection = LayoutDirection.Ltr
}

// Use actual Android text metrics as input to the production Compose measure policy.
fun main() {
    var wrapped = false
    for (width in listOf(988, 684, 480)) for (scale in listOf(1f, 1.4f)) {
        // Synthetic line metrics, including a narrower English wrap and system font scale.
        val heights = BodySize.entries.map { size ->
            val lines = if (width == 988) 2 else 3
            val px = (size.sp * 4.1f * scale * lines * 3).toInt()
            if (lines > 2) wrapped = true
            px
        }
        val expected = heights.max()
        for (size in BodySize.entries + BodySize.entries.reversed()) {
            val samples = heights.map { Sample(width, it) }
            val result = with(previewMeasurePolicy(size)) {
                PreviewScope.measure(samples, Constraints.fixedWidth(width))
            }
            check(result.width == width && result.height == expected)
            result.placeChildren()
            val shown = samples.single { it.at != null }
            check(shown === samples[size.ordinal] && shown.at == IntOffset(0,(expected-shown.h)/2))
        }
        println("width=$width scale=$scale measured=$heights fixed=$expected")
    }
    check(wrapped)
    println("ART preview height, single selection, wrap and centering OK")
}
