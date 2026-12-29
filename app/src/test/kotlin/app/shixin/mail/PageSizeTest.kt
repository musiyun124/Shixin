package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class PageSizeTest {
    @Test
    fun originalRustCases() {
        assertEquals(50, pageSize(0))
        assertEquals(100, pageSize(100))
        assertEquals(50, pageSize(101))
        assertEquals(32, pageSize(32))
    }

    @Test
    fun boundariesKeepExactValuesWithoutClamping() {
        assertEquals(1, pageSize(1))
        assertEquals(2, pageSize(2))
        assertEquals(99, pageSize(99))
        assertEquals(100, pageSize(100))
        assertEquals(50, pageSize(0))
        assertEquals(50, pageSize(101))
    }

    @Test
    fun negativeAndIntegerExtremesFallBackToDefault() {
        assertEquals(50, pageSize(-1))
        assertEquals(50, pageSize(-100))
        assertEquals(50, pageSize(Int.MIN_VALUE))
        assertEquals(50, pageSize(Int.MAX_VALUE))
    }
}
