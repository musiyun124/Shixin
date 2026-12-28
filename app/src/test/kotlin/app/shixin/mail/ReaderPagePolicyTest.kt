package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPagePolicyTest {
    private val a = 11L
    private val b = 12L
    private val c = 13L

    @Test fun dragKeepsSettledPageFullAndAdjacentLightweight() {
        // While dragging from page 1 toward page 2, settledPage/open stay on page 1.
        assertEquals(ReaderPageRole.FULL, readerPageRole("reader", b, b, settledPage = 1, page = 1, listSize = 3))
        assertEquals(ReaderPageRole.PLACEHOLDER, readerPageRole("reader", b, c, settledPage = 1, page = 2, listSize = 3))
        assertEquals(ReaderPageRole.PLACEHOLDER, readerPageRole("reader", b, a, settledPage = 1, page = 0, listSize = 3))
        assertTrue(googleReaderPageActive("reader", 1, 1))
        assertFalse(googleReaderPageActive("reader", 1, 2))
        // Drag jitter does not drop the settled mail's translation id.
        assertEquals(listOf(c), googleTranslatingIdsToClear("reader", "google", b, listOf(b, c)))
        // Settling on another mail drops the old page's id only after open/settled move.
        assertEquals(listOf(b), googleTranslatingIdsToClear("reader", "google", c, listOf(b, c)))
    }

    @Test fun nonReaderRouteOrMismatchedOpenNeverRendersFull() {
        assertEquals(ReaderPageRole.SKIP, readerPageRole("preview", b, b, settledPage = 1, page = 1, listSize = 3))
        assertEquals(ReaderPageRole.SKIP, readerPageRole(null, b, b, settledPage = 1, page = 1, listSize = 3))
        // Settled page whose identity does not match open (old event) is only a placeholder.
        assertEquals(ReaderPageRole.PLACEHOLDER, readerPageRole("reader", b, c, settledPage = 1, page = 1, listSize = 3))
        assertEquals(ReaderPageRole.SKIP, readerPageRole("reader", 0L, a, settledPage = 0, page = 0, listSize = 3))
        val plan = readerPageSettlePlan("preview", openIdentity = b, settledPage = 1, listSize = 3, settledIdentity = b, bodyLoaded = false)
        assertNull(plan.settleIdentity)
        assertNull(plan.hydrateIdentity)
        assertFalse(readerSourceStillValid("preview", b, 1, 3, b, "imap:box", "1", b, "imap:box", "1"))
    }

    @Test fun refreshReorderOrPrependAbortsStaleHydrateAndMarkRead() {
        val original = listOf(a, b, c)
        assertTrue(readerSourceStillValid("reader", b, 1, original.size, b, "imap:box", "1", b, "imap:box", "1"))
        // List prepended/reordered while hydrate IO is in flight: page 1 no longer maps to b.
        val prepended = listOf(c, a, b)
        assertFalse(readerSourceStillValid("reader", b, 1, prepended.size, prepended[1], "imap:box", "1", b, "imap:box", "1"))
        // Same uid from another account/source has a different identity and cannot validate.
        val uid = 7L
        val slot0 = uid
        val slot1 = uid or (1L shl 32)
        assertFalse(readerSourceStillValid("reader", slot1, 0, 1, slot0, "imap:box", "1", slot0, "imap:box", "1"))
        // Open switched mid-hydrate also aborts.
        assertFalse(readerSourceStillValid("reader", c, 1, original.size, b, "imap:box", "1", b, "imap:box", "1"))
    }

    @Test fun emptyListAndOutOfRangeSettleAreIgnored() {
        assertEquals(ReaderPageRole.SKIP, readerPageRole("reader", a, a, settledPage = 0, page = 0, listSize = 0))
        val empty = readerPageSettlePlan("reader", openIdentity = a, settledPage = 0, listSize = 0, settledIdentity = 0L, bodyLoaded = false)
        assertNull(empty.settleIdentity)
        assertNull(empty.hydrateIdentity)
        val outOfRange = readerPageSettlePlan("reader", openIdentity = a, settledPage = 5, listSize = 2, settledIdentity = a, bodyLoaded = false)
        assertNull(outOfRange.settleIdentity)
        assertFalse(readerSourceStillValid("reader", a, 0, 0, a, "imap:box", "1", a, "imap:box", "1"))
    }

    @Test fun settlePlanHydratesOnlySettledTargetWhenBodyMissing() {
        val need = readerPageSettlePlan("reader", openIdentity = a, settledPage = 1, listSize = 2, settledIdentity = b, bodyLoaded = false)
        assertEquals(b, need.settleIdentity)
        assertEquals(b, need.hydrateIdentity)
        val loaded = readerPageSettlePlan("reader", openIdentity = b, settledPage = 1, listSize = 2, settledIdentity = b, bodyLoaded = true)
        assertEquals(b, loaded.settleIdentity)
        assertNull(loaded.hydrateIdentity)
        assertEquals(ReaderPageRole.PLACEHOLDER, readerPageRole("reader", a, b, settledPage = 0, page = 1, listSize = 2))
    }

    @Test fun postHydrateActionsAvoidRepeatedMarking() {
        assertEquals(ReaderPostAction.SYNC, readerPostHydrateAction(bodyPresent = false, needsLayout = false, unread = true, autoRead = true))
        assertEquals(ReaderPostAction.SYNC, readerPostHydrateAction(bodyPresent = true, needsLayout = true, unread = false, autoRead = true))
        assertEquals(ReaderPostAction.MARK_READ, readerPostHydrateAction(bodyPresent = true, needsLayout = false, unread = true, autoRead = true))
        assertEquals(ReaderPostAction.NONE, readerPostHydrateAction(bodyPresent = true, needsLayout = false, unread = false, autoRead = true))
        assertEquals(ReaderPostAction.NONE, readerPostHydrateAction(bodyPresent = true, needsLayout = false, unread = true, autoRead = false))
    }

    @Test fun placeholderSummaryIsBoundedAndPrefersPreview() {
        assertEquals("hello world", readerPlaceholderSummary("hello \n  world", "ignored"))
        assertEquals("", readerPlaceholderSummary(null, null))
        val long = "x".repeat(300)
        val summary = readerPlaceholderSummary(null, long, maxChars = 20)
        assertEquals(21, summary.length)
        assertTrue(summary.endsWith("…"))
        assertTrue(summary.length <= READER_PLACEHOLDER_SUMMARY_MAX)
    }

    @Test fun sameUidSourceOrGenerationChangeInvalidatesHydrate() {
        val uid = 7L
        val oldSource = "imap:a"
        val newSource = "imap:b"
        assertTrue(readerSourceStillValid("reader", uid, 0, 1, uid, oldSource, "3", uid, oldSource, "3"))
        // Same UID but source changed must abort stale hydrate.
        assertFalse(readerSourceStillValid("reader", uid, 0, 1, uid, newSource, "3", uid, oldSource, "3"))
        // Account generation bumped mid-IO also aborts.
        assertFalse(readerSourceStillValid("reader", uid, 0, 1, uid, oldSource, "4", uid, oldSource, "3"))
        // Missing source or account generation must not validate.
        assertFalse(readerSourceStillValid("reader", uid, 0, 1, uid, null, "3", uid, oldSource, "3"))
        assertFalse(readerSourceStillValid("reader", uid, 0, 1, uid, oldSource, null, uid, oldSource, "3"))
        assertFalse(readerSourceStillValid("reader", uid, 0, 1, uid, oldSource, "3", uid, null, "3"))
        assertFalse(readerSourceStillValid("reader", uid, 0, 1, uid, oldSource, "3", uid, oldSource, null))
        // Route/open/settled/list bounds still guard.
        assertFalse(readerSourceStillValid("preview", uid, 0, 1, uid, oldSource, "3", uid, oldSource, "3"))
        assertFalse(readerSourceStillValid("reader", 0L, 0, 1, uid, oldSource, "3", uid, oldSource, "3"))
        assertFalse(readerSourceStillValid("reader", uid, 1, 1, uid, oldSource, "3", uid, oldSource, "3"))
        val plan = readerPageSettlePlan("reader", uid, 0, 1, uid, bodyLoaded = false)
        assertEquals(uid, plan.settleIdentity)
        assertEquals(uid, plan.hydrateIdentity)
        assertNull(readerPageSettlePlan("reader", uid, 0, 1, 0L, bodyLoaded = false).settleIdentity)
    }
}
