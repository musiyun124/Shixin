package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderViewportTest {
    private val responsive = "width=device-width,initial-scale=1"

    @Test
    fun responsiveMailRendersBeforeFirstMeasurement() {
        assertEquals(responsive, readerViewportMeta(null, 0, 3f))
        assertEquals(responsive, readerViewportMeta(null, 1080, 3f))
        assertEquals(responsive, readerViewportMeta(0, 0, 3f))
    }

    @Test
    fun desktopMailWaitsForWidthThenFitsANarrowReader() {
        assertNull(readerViewportMeta(600, 0, 3f))
        assertEquals("width=600", readerViewportMeta(600, 1080, 3f))
    }

    @Test
    fun heightChangesAndTransientZeroDoNotInvalidateTheLastWidth() {
        assertTrue(readerViewportWidthChanged(0, 1080))
        assertFalse(readerViewportWidthChanged(1080, 1080))
        assertFalse(readerViewportWidthChanged(1080, 0))
        assertTrue(readerViewportWidthChanged(1080, 720))
    }

    @Test
    fun splittingAndRestoringTheWindowUsesTheActualReaderWidth() {
        assertEquals(responsive, readerViewportMeta(600, 1600, 2f))
        assertEquals("width=600", readerViewportMeta(600, 800, 2f))
        assertEquals(responsive, readerViewportMeta(600, 1600, 2f))
    }

    @Test
    fun densityChangesAloneCanChangeTheViewport() {
        assertEquals(responsive, readerViewportMeta(600, 1440, 2f))
        assertEquals("width=600", readerViewportMeta(600, 1440, 3f))
    }

    @Test
    fun exactFitAtFractionalDensityStaysResponsiveWithoutRounding() {
        assertEquals("width=600", readerViewportMeta(600, 1574, 2.625f))
        assertEquals(responsive, readerViewportMeta(600, 1575, 2.625f))
        assertEquals(responsive, readerViewportMeta(600, 1576, 2.625f))
    }
}
