package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PageLimitModelTest {
    @Test
    fun presetsAreSmallOrderedValidAndIncludeTheUnchangedDefault() {
        assertEquals(listOf(10, 25, 50, 100), SETTINGS_PAGE_LIMIT_PRESETS)
        assertEquals(SETTINGS_PAGE_LIMIT_PRESETS.size, SETTINGS_PAGE_LIMIT_PRESETS.distinct().size)
        SETTINGS_PAGE_LIMIT_PRESETS.forEach { assertEquals(it, parseSettingsPageLimitInput(it.toString())) }
        assertEquals(50, SETTINGS_PAGE_LIMIT_DEFAULT)
    }

    @Test
    fun everySupportedIntegerCanBeEnteredNotJustPresets() {
        (1..100).forEach { count -> assertEquals(count, parseSettingsPageLimitInput(count.toString())) }
        assertEquals(1, parseSettingsPageLimitInput("001"))
        assertEquals(10, parseSettingsPageLimitInput("010"))
    }

    @Test
    fun parserRejectsTheEntireInvalidInputInsteadOfFilteringOrTruncating() {
        listOf(
            "", "0", "000", "101", "999", "-1", "+1", "1.0", "2,5", "25封",
            " 25", "25 ", "2\n5", "2\t5", "１", "٢", "2147483648",
            "9999999999999999999999999999999999999999", "1000", "0001",
        ).forEach { input -> assertNull("Must reject <$input>", parseSettingsPageLimitInput(input)) }
    }

    @Test
    fun invalidDraftCanBeClearedAndEditedWithoutSavingOrCoercion() {
        val invalid = PageLimitDraft.open(50).edit("101")
        assertEquals("101", invalid.input)
        assertNull(invalid.value)
        assertNotNull(invalid.error)
        assertNull(invalid.confirm(enabled = true, visible = true))
        val empty = invalid.edit("")
        assertEquals("", empty.input)
        assertNull(empty.confirm(enabled = true, visible = true))
        val valid = empty.edit("37")
        assertEquals(37, valid.value)
        assertNull(valid.error)
    }

    @Test
    fun presetOrCustomEditRemainsDraftUntilExplicitConfirmation() {
        val initial = PageLimitDraft.open(50)
        val edited = initial.edit("25").edit("37")
        assertEquals("50", initial.input)
        assertEquals("37", edited.input)
        val result = requireNotNull(edited.confirm(enabled = true, visible = true))
        assertEquals(37, result.value)
        assertFalse(result.closedDraft.active)
        assertNull(result.closedDraft.confirm(enabled = true, visible = true))
    }

    @Test
    fun cancellationDisabledAndExitCannotProduceAValueToSave() {
        val draft = PageLimitDraft.open(50).edit("17")
        assertNull(draft.confirm(enabled = false, visible = true))
        assertNull(draft.confirm(enabled = true, visible = false))
        assertNull(draft.confirm(enabled = false, visible = false))
        val cancelled = draft.close()
        assertNull(cancelled.confirm(enabled = true, visible = true))
        assertEquals(cancelled, cancelled.edit("99"))
    }

    /** Same captured-opening strategy used by PageLimitSheet; guards run in production methods. */
    private class SheetCallbacks {
        val openings = PageLimitOpenings()
        var visible = false
        var enabled = true
        val saved = mutableListOf<Int>()
        var closeCount = 0
        var afterClose: () -> Unit = {}

        class Callbacks(
            val opening: PageLimitOpening,
            val edit: (String) -> Unit,
            val dismiss: () -> Unit,
            val accept: () -> Unit,
        )

        fun compose(selection: Int): Callbacks {
            val opening = openings.replace(selection, visible)
            val close = {
                assertFalse(opening.draft.active)
                visible = false
                closeCount++
                afterClose()
            }
            return Callbacks(
                opening,
                { input -> opening.edit(input, enabled, visible); Unit },
                { opening.dismiss(visible, close) },
                { opening.accept(enabled, visible, close) { saved += it } },
            )
        }
    }

    @Test
    fun consumedOpeningCallbacksCannotCloseSubmitOrEditReopenedSheet() {
        val sheet = SheetCallbacks()
        sheet.visible = true
        val a = sheet.compose(50)
        a.edit("17")
        a.dismiss()
        assertFalse(sheet.visible)
        sheet.visible = true
        val b = sheet.compose(99)
        a.dismiss()
        a.accept()
        a.edit("88")
        assertEquals("17", a.opening.draft.input)
        assertEquals("99", b.opening.draft.input)
        assertEquals(true, sheet.visible)
        assertEquals(1, sheet.closeCount)
        assertEquals(emptyList<Int>(), sheet.saved)
        b.accept()
        assertEquals(listOf(99), sheet.saved)
        assertFalse(sheet.visible)
    }

    @Test
    fun hiddenStageStartsInactiveAndItsCallbacksStayInertAfterReopen() {
        val sheet = SheetCallbacks()
        val hidden = sheet.compose(50)
        assertFalse(hidden.opening.draft.active)
        sheet.visible = true
        val reopened = sheet.compose(25)
        hidden.edit("77")
        hidden.accept()
        hidden.dismiss()
        assertEquals("50", hidden.opening.draft.input)
        assertEquals("25", reopened.opening.draft.input)
        assertEquals(true, sheet.visible)
        assertEquals(0, sheet.closeCount)
        assertEquals(emptyList<Int>(), sheet.saved)
    }

    @Test
    fun externalHideRetiresOpeningWithoutDependingOnDismissOrAHiddenStageCallback() {
        val sheet = SheetCallbacks()
        sheet.visible = true
        val old = sheet.compose(50)
        old.edit("17")
        sheet.visible = false
        sheet.compose(50)
        assertFalse(old.opening.draft.active)
        sheet.visible = true
        val current = sheet.compose(37)
        old.accept()
        old.edit("88")
        old.dismiss()
        assertEquals(true, sheet.visible)
        assertEquals("37", current.opening.draft.input)
        assertEquals(emptyList<Int>(), sheet.saved)
    }

    @Test
    fun confirmationConsumesOnceBeforeCloseAndReentrantExternalCallbacks() {
        val sheet = SheetCallbacks()
        sheet.visible = true
        val a = sheet.compose(50)
        a.edit("37")
        lateinit var b: SheetCallbacks.Callbacks
        sheet.afterClose = {
            a.accept()
            a.dismiss()
            a.edit("88")
            sheet.visible = true
            b = sheet.compose(25)
        }
        a.accept()
        a.accept()
        a.dismiss()
        assertEquals(listOf(37), sheet.saved)
        assertEquals(1, sheet.closeCount)
        assertEquals("37", a.opening.draft.input)
        assertEquals("25", b.opening.draft.input)
        assertEquals(true, sheet.visible)
    }

    @Test
    fun invalidHiddenAndDisabledCallbacksNeverSaveAndDisableCanStillCancel() {
        val sheet = SheetCallbacks()
        sheet.visible = true
        val callbacks = sheet.compose(50)
        callbacks.edit("")
        callbacks.accept()
        assertEquals(true, sheet.visible)
        callbacks.edit("17")
        sheet.visible = false
        callbacks.edit("88")
        callbacks.accept()
        callbacks.dismiss()
        assertEquals(0, sheet.closeCount)
        sheet.visible = true
        sheet.enabled = false
        callbacks.edit("88")
        callbacks.accept()
        assertEquals("17", callbacks.opening.draft.input)
        assertEquals(emptyList<Int>(), sheet.saved)
        callbacks.dismiss()
        assertFalse(sheet.visible)
        sheet.enabled = true
        sheet.visible = true
        callbacks.accept()
        assertEquals(emptyList<Int>(), sheet.saved)
    }

    @Test
    fun currentEnabledAndSelectionAreReadOnlyAtTheirRespectiveBoundaries() {
        val sheet = SheetCallbacks()
        sheet.visible = true
        val first = sheet.compose(50)
        first.edit("17")
        // The owner is only replaced on a visibility transition, not selection recomposition.
        assertEquals("17", first.opening.draft.input)
        first.dismiss()
        sheet.visible = true
        val latest = sheet.compose(99)
        assertEquals("99", latest.opening.draft.input)
        sheet.enabled = false
        latest.accept()
        assertEquals(emptyList<Int>(), sheet.saved)
        sheet.enabled = true
        latest.accept()
        assertEquals(listOf(99), sheet.saved)
        latest.accept()
        assertEquals(listOf(99), sheet.saved)
    }

    @Test
    fun cancellationBeforeAnySelectionChangeNeverSaves() {
        val sheet = SheetCallbacks()
        sheet.visible = true
        val callbacks = sheet.compose(50)
        callbacks.dismiss()
        callbacks.accept()
        assertEquals(emptyList<Int>(), sheet.saved)
        assertEquals(1, sheet.closeCount)
        assertFalse(sheet.visible)
    }

    @Test
    fun eachNewOpeningUsesLatestSelectionAndNeverCancelledInput() {
        val cancelled = PageLimitDraft.open(50).edit("17").close()
        assertEquals("17", cancelled.input)
        assertEquals("99", PageLimitDraft.open(99).input)
        assertEquals("50", PageLimitDraft.open(0).input)
        assertEquals("50", PageLimitDraft.open(Int.MAX_VALUE).input)
    }
}
