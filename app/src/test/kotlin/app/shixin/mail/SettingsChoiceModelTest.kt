package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsChoiceModelTest {
    @Test
    fun pageLimitKeepsEveryValidIntegerIncludingBoundaries() {
        assertEquals(1, settingsPageLimitSelection(1))
        assertEquals(25, settingsPageLimitSelection(25))
        assertEquals(99, settingsPageLimitSelection(99))
        assertEquals(100, settingsPageLimitSelection(100))
    }

    @Test
    fun pageLimitFallsBackToDefaultWithoutMutatingInput() {
        assertEquals(50, settingsPageLimitSelection(0))
        assertEquals(50, settingsPageLimitSelection(101))
        assertEquals(50, settingsPageLimitSelection(-1))
        assertEquals(50, settingsPageLimitSelection(Int.MIN_VALUE))
        assertEquals(50, settingsPageLimitSelection(Int.MAX_VALUE))
    }

    @Test
    fun pageLimitOptionsExposeAllOneHundredValuesInOrder() {
        val options = settingsPageLimitOptions
        assertEquals(100, options.size)
        assertEquals((1..100).toList(), options.map { it.value })
        assertEquals("1 封", options.first().label)
        assertEquals("25 封", options[24].label)
        assertEquals("100 封", options.last().label)
    }

    @Test
    fun remoteImageOptionsPreserveOrderAndIntegerSemantics() {
        val options = REMOTE_IMAGE_OPTIONS
        assertEquals(listOf(0, 1, 2, 3), options.map { it.value })
        assertEquals(
            listOf("每封手动加载", "仅 WLAN 自动加载", "始终自动加载", "不加载"),
            options.map { it.label },
        )
    }

    @Test
    fun remoteImageKeepsValidValuesAndFallsBackToAutomatic() {
        assertEquals(0, remoteImageSelection(0))
        assertEquals(1, remoteImageSelection(1))
        assertEquals(2, remoteImageSelection(2))
        assertEquals(3, remoteImageSelection(3))
        assertEquals(2, remoteImageSelection(-1))
        assertEquals(2, remoteImageSelection(4))
        assertEquals(2, remoteImageSelection(Int.MIN_VALUE))
        assertEquals(2, remoteImageSelection(Int.MAX_VALUE))
        assertEquals("始终自动加载", remoteImageLabel(4))
        assertEquals("不加载", remoteImageLabel(3))
    }

    @Test
    fun pageLimitRangeCoversOnlySupportedValues() {
        assertTrue(1 in SETTINGS_PAGE_LIMIT_RANGE)
        assertTrue(100 in SETTINGS_PAGE_LIMIT_RANGE)
        assertTrue(0 !in SETTINGS_PAGE_LIMIT_RANGE)
        assertTrue(101 !in SETTINGS_PAGE_LIMIT_RANGE)
    }
}
