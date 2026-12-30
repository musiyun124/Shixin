package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderFirstPaintPolicyTest {
    private val keyA = ReaderBodyLoadKey(identity = 11L, sourceKey = "source-a", generation = "gen-1")
    private val keyB = ReaderBodyLoadKey(identity = 12L, sourceKey = "source-b", generation = "gen-1")

    @Test
    fun blankMarkupAloneStillNeedsDownloadAndCanRetry() {
        for (html in listOf(null, "", "  \r\n\t")) {
            val present = readerHasBodyContent(null, html)
            assertFalse(present)
            assertEquals(ReaderPostAction.SYNC, readerPostHydrateAction(present, false, true, true))
            assertTrue(readerBodyDecision(present, false, false, false, true).canRetry)
        }
        assertTrue(readerHasBodyContent(null, "<p>mail</p>"))
        assertTrue(readerHasBodyContent("", null))
        assertTrue(readerHasBodyContent("plain", " "))
    }

    @Test
    fun contentWinsOverDownloadingFailureAndPreview() {
        val decision = readerBodyDecision(
            hasContent = true,
            hasPreview = true,
            hydrating = true,
            downloading = true,
            failed = true,
        )
        assertEquals(ReaderBodyView.CONTENT, decision.view)
        assertFalse(decision.showPreview)
        assertFalse(decision.canRetry)
        assertFalse(decision.showStatus)
    }

    @Test
    fun missingContentDistinguishesDownloadingHydratingFailureAndWaiting() {
        val downloading = readerBodyDecision(
            hasContent = false,
            hasPreview = true,
            hydrating = true,
            downloading = true,
            failed = true,
        )
        assertEquals(ReaderBodyView.DOWNLOADING, downloading.view)
        assertTrue(downloading.showPreview)
        assertFalse(downloading.canRetry)
        assertTrue(downloading.showStatus)

        val hydrating = readerBodyDecision(
            hasContent = false,
            hasPreview = true,
            hydrating = true,
            downloading = false,
            failed = true,
        )
        assertEquals(ReaderBodyView.LOADING_LOCAL, hydrating.view)
        assertTrue(hydrating.showPreview)
        assertFalse(hydrating.canRetry)

        val failed = readerBodyDecision(
            hasContent = false,
            hasPreview = false,
            hydrating = false,
            downloading = false,
            failed = true,
        )
        assertEquals(ReaderBodyView.FAILED, failed.view)
        assertFalse(failed.showPreview)
        assertTrue(failed.canRetry)

        val waiting = readerBodyDecision(
            hasContent = false,
            hasPreview = true,
            hydrating = false,
            downloading = false,
            failed = false,
        )
        assertEquals(ReaderBodyView.WAITING, waiting.view)
        assertTrue(waiting.showPreview)
        assertFalse(waiting.canRetry)
        assertFalse(waiting.showStatus)
    }

    @Test
    fun localBodyRequiresMatchingIdentitySourceAndGeneration() {
        val local = ReaderLocalBody(
            identity = 11L,
            sourceKey = "source-a",
            generation = "gen-1",
            body = "plain",
            html = "<p>html</p>",
        )
        assertEquals(local, readerLocalBodyFor(local, 11L, "source-a", "gen-1"))
        assertNull(readerLocalBodyFor(local, 12L, "source-a", "gen-1"))
        assertNull(readerLocalBodyFor(local, 11L, "source-b", "gen-1"))
        assertNull(readerLocalBodyFor(local, 11L, "source-a", "gen-2"))
        assertNull(readerLocalBodyFor(local, 11L, null, "gen-1"))
        assertNull(readerLocalBodyFor(local, 11L, "source-a", null))
        assertNull(readerLocalBodyFor(local, 0L, "source-a", "gen-1"))
    }

    @Test
    fun loadKeyRejectsMissingIdentityOrSource() {
        assertEquals(keyA, readerBodyLoadKey(11L, "source-a", "gen-1"))
        assertNull(readerBodyLoadKey(0L, "source-a", "gen-1"))
        assertNull(readerBodyLoadKey(11L, null, "gen-1"))
        assertNull(readerBodyLoadKey(11L, "", "gen-1"))
        assertNull(readerBodyLoadKey(11L, "source-a", null))
    }

    @Test
    fun staleHydrateCompletionOrFailureCannotOverwriteNewKey() {
        val started = readerBeginHydrate(ReaderBodyLoadState(), keyA)
        assertEquals(keyA, started.hydrating)
        // Page switched before the old IO returned: finishing the stale key must be ignored.
        val switched = readerBeginHydrate(started, keyB)
        assertEquals(keyB, switched.hydrating)
        assertEquals(keyB, readerFinishHydrate(switched, keyA).hydrating)
        assertEquals(ReaderBodyLoadState(), readerFinishHydrate(switched, keyB))

        val failed = readerMarkFailed(switched, keyB)
        assertEquals(keyB, failed.failed)
        assertNull(failed.hydrating)
        assertEquals(keyB, readerMarkFailed(failed, keyA).failed)
        assertEquals(failed, readerClearFailed(failed, keyA))
        assertEquals(null, readerClearFailed(failed, keyB).failed)
        // A fresh hydrate clears the previous retry state for that key.
        assertEquals(null, readerBeginHydrate(failed, keyA).failed)
    }

    @Test
    fun warmBodyRequiresPublishedMatchingGeneration() {
        assertTrue(warmBodyAllowed(published = true, currentGeneration = "g1", expectedGeneration = "g1"))
        assertFalse(warmBodyAllowed(published = false, currentGeneration = "g1", expectedGeneration = "g1"))
        assertFalse(warmBodyAllowed(published = true, currentGeneration = "g2", expectedGeneration = "g1"))
        assertFalse(warmBodyAllowed(published = true, currentGeneration = null, expectedGeneration = "g1"))
        assertFalse(warmBodyAllowed(published = true, currentGeneration = "g1", expectedGeneration = null))
        assertFalse(warmBodyAllowed(published = true, currentGeneration = "g1", expectedGeneration = ""))
    }

    @Test
    fun warmSelectionKeepsSameUidInDifferentSlotsButDedupesIdentity() {
        val mails = listOf(
            InboxWarmMail(identity = 9L, slot = 0, uid = 9L, sourceKey = "s0", generation = "g1", hasBody = false),
            InboxWarmMail(identity = 9L, slot = 0, uid = 9L, sourceKey = "s0", generation = "g1", hasBody = false),
            InboxWarmMail(identity = (1L shl 32) or 9L, slot = 1, uid = 9L, sourceKey = "s1", generation = "g1", hasBody = false),
        )
        assertEquals(
            listOf(9L, (1L shl 32) or 9L),
            inboxWarmSelection(mails, limit = 5).map { it.identity },
        )
    }

    @Test
    fun warmSelectionIsBoundedDedupedAndSkipsLoadedOrInvalidRows() {
        val mails = listOf(
            InboxWarmMail(1L, 0, 1L, "s1", "g1", hasBody = false),
            InboxWarmMail(1L, 0, 1L, "s1", "g1", hasBody = false),
            InboxWarmMail(2L, 0, 2L, "s2", "g1", hasBody = true),
            InboxWarmMail(3L, 1, 3L, "s3", "g1", hasBody = false),
            InboxWarmMail(4L, 1, 4L, "s4", "g1", hasBody = false),
            InboxWarmMail(5L, 0, 5L, "", "g1", hasBody = false),
            InboxWarmMail(6L, 0, 6L, "s6", "", hasBody = false),
            InboxWarmMail(7L, 0, 0L, "s7", "g1", hasBody = false),
            InboxWarmMail(8L, 0, 8L, "s8", "g1", hasBody = false),
        )
        assertEquals(listOf(1L, 3L, 4L), inboxWarmSelection(mails).map { it.identity })
        assertEquals(listOf(1L, 3L), inboxWarmSelection(mails, limit = 2).map { it.identity })
        assertTrue(inboxWarmSelection(mails, limit = 0).isEmpty())
        assertTrue(inboxWarmSelection(mails, limit = -1).isEmpty())
        assertTrue(inboxWarmSelection(emptyList()).isEmpty())
    }

    @Test
    fun inboxWarmGateRequiresQuietGatedLocalInbox() {
        fun allowed(
            entryMain: Boolean = true,
            route: String? = "home",
            page: Int = 0,
            openIdentity: Long = 0L,
            remoteFilter: Boolean = false,
            query: String = "",
            ready: Boolean = true,
            busy: Boolean = false,
            preparing: Boolean = false,
            accountCount: Int = 1,
            scrolling: Boolean = false,
        ) = inboxWarmAllowed(
            entryMain, route, page, openIdentity, remoteFilter, query,
            ready, busy, preparing, accountCount, scrolling,
        )

        assertTrue(allowed())
        assertFalse(allowed(entryMain = false))
        assertFalse(allowed(route = "reader"))
        assertFalse(allowed(route = null))
        assertFalse(allowed(page = 1))
        assertFalse(allowed(openIdentity = 11L))
        assertFalse(allowed(remoteFilter = true))
        assertFalse(allowed(query = "x"))
        assertFalse(allowed(ready = false))
        assertFalse(allowed(busy = true))
        assertFalse(allowed(preparing = true))
        assertFalse(allowed(accountCount = 0))
        assertFalse(allowed(scrolling = true))
    }
}
