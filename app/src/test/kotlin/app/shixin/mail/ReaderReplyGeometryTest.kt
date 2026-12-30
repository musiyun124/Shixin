package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderReplyGeometryTest {
    // Heights here are the constraints AFTER Compose windowInsetsPadding's
    // systemBars/cutout/IME union, not raw window heights. These tests exercise
    // the actual production detent policy, not a replacement inset algorithm.
    @Test fun closedPortraitStartsAtHalfWithoutAZeroHeightEntranceFrame() {
        assertEquals(560, readerReplySheetHeight(1000, 0))
        assertEquals(448, readerReplySheetHeight(800, 0))
        repeat(3) { assertEquals(560, readerReplySheetHeight(1000, 0)) }
    }

    @Test fun dockedImeFillsTheEntireAvailablePortraitViewport() {
        // A 1200px window, 40px top safe area and 480px IME yields 680px.
        // The policy must NOT subtract another 480 or multiply by .56.
        assertEquals(680, readerReplySheetHeight(680, 480))
        assertEquals(680, readerReplySheetHeight(680, 1))
    }

    @Test fun navigationAndImeOverlapAreNotDeductedAgain() {
        // 1200px window, 40px top and 32px navigation => 1128px when closed.
        assertEquals(632, readerReplySheetHeight(1128, 0))
        // The inset owner uses max(nav=32, IME=480), NOT nav+IME.
        assertEquals(680, readerReplySheetHeight(680, 480))
        // First animation pixels may be smaller than the navigation inset.
        // The union leaves the same 1128px, but the panel is already full.
        assertEquals(1128, readerReplySheetHeight(1128, 1))
        assertEquals(1128, readerReplySheetHeight(1128, 32))
    }

    @Test fun landscapeWithTallImeDoesNotSubtractImeFromSmallConstraints() {
        // IME can be taller than the already-safe viewport in landscape.
        assertEquals(176, readerReplySheetHeight(176, 384))
        assertEquals(42, readerReplySheetHeight(42, 500))
        assertEquals(269, readerReplySheetHeight(480, 0))
    }

    @Test fun everyOpeningAndClosingImeFrameFillsAvailableHeight() {
        // Both directions, including animation interruption: no independent
        // progress state may lag behind the sole inset owner's constraints.
        val frames = listOf(1 to 1128, 80 to 1080, 240 to 920, 480 to 680,
            240 to 920, 400 to 760, 80 to 1080, 1 to 1128)
        for ((imeBottom, available) in frames) {
            assertEquals(available, readerReplySheetHeight(available, imeBottom))
        }
        assertEquals(632, readerReplySheetHeight(1128, 0))
    }

    @Test fun orientationOrWindowResizeDoesNotReuseAnOldWindowHeight() {
        assertEquals(680, readerReplySheetHeight(680, 480))
        assertEquals(176, readerReplySheetHeight(176, 384))
        assertEquals(540, readerReplySheetHeight(540, 384))
        assertEquals(269, readerReplySheetHeight(480, 0))
        assertEquals(632, readerReplySheetHeight(1128, 0))
    }

    @Test fun emptyAndVerySmallSafeViewportsStayWithinConstraints() {
        for (available in 0..64) {
            for (ime in listOf(0, 1, 32, 480)) {
                val height = readerReplySheetHeight(available, ime)
                assertTrue(height in 0..available)
                if (available > 0) assertTrue(height > 0)
                if (ime > 0) assertEquals(available, height)
            }
        }
        assertEquals(0, readerReplySheetHeight(-1, 480))
        assertEquals(0, readerReplySheetHeight(-1, 0))
        assertEquals(1, readerReplySheetHeight(1, 0))
    }

    @Test fun largeAvailableHeightRemainsBoundedWithoutIntegerOverflow() {
        assertEquals(Int.MAX_VALUE, readerReplySheetHeight(Int.MAX_VALUE, 1))
        val half = readerReplySheetHeight(Int.MAX_VALUE, 0)
        assertTrue(half in 1 until Int.MAX_VALUE)
    }
}
