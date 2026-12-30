package app.shixin.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageLimitLayoutPolicyTest {
    @Test
    fun fixedHeaderBoundaryIsInclusiveAndOnlyLowHeightFallsBack() {
        assertTrue(pageLimitScrollHeader(159.99f, 360f, 1f))
        assertFalse(pageLimitScrollHeader(160f, 360f, 1f))
        assertFalse(pageLimitScrollHeader(700f, 360f, 1f))
    }

    @Test
    fun tinyLandscapeImeViewportsScrollTheWholeContent() {
        for (height in 0..159) {
            assertTrue(pageLimitScrollHeader(height.toFloat(), 720f, 1f))
        }
    }

    @Test
    fun largeFontReservesMoreRoomBeforeFixingTheHeader() {
        assertTrue(pageLimitScrollHeader(239.99f, 360f, 1.5f))
        assertFalse(pageLimitScrollHeader(240f, 360f, 1.5f))
        assertTrue(pageLimitScrollHeader(319.99f, 360f, 2f))
        assertFalse(pageLimitScrollHeader(320f, 360f, 2f))
    }

    @Test
    fun narrowActionSlotsAccountForWrappingAndCombineWithTextScale() {
        assertTrue(pageLimitScrollHeader(213f, 240f, 1f))
        assertFalse(pageLimitScrollHeader(214f, 240f, 1f))
        assertTrue(pageLimitScrollHeader(319f, 240f, 1.5f))
        assertFalse(pageLimitScrollHeader(320f, 240f, 1.5f))
    }

    @Test
    fun smallTextOrExtraWideWindowDoesNotShrinkTheMinimumBodyReserve() {
        assertTrue(pageLimitScrollHeader(159f, 1200f, .5f))
        assertFalse(pageLimitScrollHeader(160f, 1200f, .5f))
    }

    @Test
    fun invalidOrEmptyConstraintsFailTowardOneWholeContentScroller() {
        for (height in listOf(-1f, 0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertTrue(pageLimitScrollHeader(height, 360f, 1f))
        }
        for (width in listOf(-1f, 0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertTrue(pageLimitScrollHeader(700f, width, 1f))
        }
    }

    @Test
    fun malformedFontScaleUsesConservativeBaselineRatherThanNanComparison() {
        for (scale in listOf(-1f, 0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertTrue(pageLimitScrollHeader(159f, 360f, scale))
            assertFalse(pageLimitScrollHeader(160f, 360f, scale))
        }
    }

    @Test
    fun largerFontsOrNarrowerWindowsCannotReturnToFixedAtTheSameHeight() {
        for (height in 1..500) {
            val h = height.toFloat()
            if (pageLimitScrollHeader(h, 360f, 1f)) {
                assertTrue(pageLimitScrollHeader(h, 360f, 2f))
                assertTrue(pageLimitScrollHeader(h, 240f, 1f))
            }
            if (pageLimitScrollHeader(h, 240f, 1.5f)) {
                assertTrue(pageLimitScrollHeader(h, 180f, 2f))
            }
        }
    }
}
