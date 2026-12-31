package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderCapsuleLayoutTest {
    @Test fun narrowTitleFitsEveryLanguageEvenAtLargeFontScale() {
        for (language in TRANSLATION_LANGUAGES) {
            val layout = readerCapsuleLayout(184f, 30f, language)
            assertTrue(layout.width <= 184.01f)
            assertTrue(layout.side >= 40f)
            assertTrue(layout.middle > layout.side)
            assertTrue(layout.arrow in 36f..40f)
            assertTrue(layout.font >= 14f)
            assertTrue(layout.label >= layout.font * language.length + 8f)
        }
    }

    @Test fun roomyTitleStopsGrowingAndShortNamesStayCompact() {
        val normal = readerCapsuleLayout(240f, 15f, "简体中文")
        assertEquals(normal, readerCapsuleLayout(720f, 15f, "简体中文"))
        assertEquals(15f, normal.font, .01f)
        assertTrue(readerCapsuleLayout(720f, 15f, "英语").middle < normal.middle)
        assertTrue(readerCapsuleLayout(720f, 30f, "简体中文").font > normal.font)
    }

    @Test fun splitWindowPreservesFourNonemptyTargetsWithinTheSlot() {
        for (width in listOf(88f, 120f, 153.5f, 168f)) {
            val layout = readerCapsuleLayout(width, 15f, "西班牙语")
            assertEquals(width, layout.width, .01f)
            assertTrue(layout.side > 0f && layout.label > 0f && layout.arrow > 0f)
        }
    }
}
