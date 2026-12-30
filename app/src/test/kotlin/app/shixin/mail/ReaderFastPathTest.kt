package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderFastPathTest {
    private val preview = RenderedMail("<p>preview</p>", 0, null)
    private val local = RenderedMail("<p>local</p>", 1, null)
    private val remote = RenderedMail("<p>remote</p>", 0, 320)

    @Test
    fun displayedRenderPrefersRemoteThenLocalThenSafePreview() {
        assertEquals(remote, readerDisplayedRender(true, remote, local, preview))
        assertEquals(local, readerDisplayedRender(true, null, local, preview))
        assertEquals(preview, readerDisplayedRender(true, null, null, preview))
        assertEquals(local, readerDisplayedRender(false, null, local, preview))
        assertEquals(preview, readerDisplayedRender(false, remote, null, preview))
        assertNull(readerDisplayedRender(false, null, null, null))
        assertNull(readerDisplayedRender(true, null, null, null))
    }

    @Test
    fun remoteImagePolicyAndManualAction() {
        assertTrue(readerRemoteImagesAllowed(2, onWifi = false))
        assertTrue(readerRemoteImagesAllowed(2, onWifi = true))
        assertTrue(readerRemoteImagesAllowed(1, onWifi = true))
        assertFalse(readerRemoteImagesAllowed(1, onWifi = false))
        assertFalse(readerRemoteImagesAllowed(3, onWifi = true))
        assertFalse(readerRemoteImagesAllowed(0, onWifi = true))

        assertTrue(readerManualImageActionAllowed(2, remote = false, hasRemoteImages = true))
        assertTrue(readerManualImageActionAllowed(1, remote = false, hasRemoteImages = true))
        assertFalse(readerManualImageActionAllowed(3, remote = false, hasRemoteImages = true))
        assertFalse(readerManualImageActionAllowed(2, remote = true, hasRemoteImages = true))
        assertFalse(readerManualImageActionAllowed(2, remote = false, hasRemoteImages = false))

        assertTrue(readerBlockedImagesNoteVisible(3, remote = false, hasRemoteImages = true, renderedHasContent = false))
        assertFalse(readerBlockedImagesNoteVisible(3, remote = false, hasRemoteImages = true, renderedHasContent = true))
        assertFalse(readerBlockedImagesNoteVisible(3, remote = false, hasRemoteImages = false, renderedHasContent = false))
        assertFalse(readerBlockedImagesNoteVisible(2, remote = false, hasRemoteImages = true, renderedHasContent = false))
        assertFalse(readerBlockedImagesNoteVisible(3, remote = true, hasRemoteImages = true, renderedHasContent = false))
    }

    @Test
    fun remoteRenderOnlyNeededWhenRemoteSlotsExist() {
        assertTrue(readerNeedsRemoteRender(remote = true, hasRemoteImages = true))
        assertFalse(readerNeedsRemoteRender(remote = true, hasRemoteImages = false))
        assertFalse(readerNeedsRemoteRender(remote = false, hasRemoteImages = true))
        assertFalse(readerNeedsRemoteRender(remote = false, hasRemoteImages = false))

        assertTrue(readerHasRemoteImages("<img data-sx=\"https://example.org/a.png\">"))
        assertTrue(readerHasRemoteImages("<div data-sx='https://example.org/a.png'></div>"))
        assertTrue(readerHasRemoteImages("<div data-sx=\"HTTPS://example.org/a.png\"></div>"))
        assertFalse(readerHasRemoteImages("<img data-sx=\"data:image/png;base64,AAAA\">"))
        assertFalse(readerHasRemoteImages("<p>https://example.org/a.png</p>"))
        assertFalse(readerHasRemoteImages("<p>plain</p>"))
    }

    @Test
    fun previewRequiresCurrentSanitizedMarkup() {
        val sanitized = MAIL_HTML_VERSION + "<p>Hello</p>"
        val preview = readerSafePreview(sanitized)
        assertEquals(RenderedMail(sanitized, 0, null), preview)
        assertNull(readerSafePreview("<!--sx5--><p>legacy</p>"))
        assertNull(readerSafePreview("<p>raw</p>"))
        assertNull(readerSafePreview(""))
        assertNull(readerSafePreview("   "))
        assertNull(readerSafePreview(null))
    }

    @Test
    fun visibleContentIgnoresBlockedRemoteImagesAndEmptyMarkup() {
        assertTrue(readerRenderHasVisibleContent("<p>Hello</p>"))
        assertTrue(readerRenderHasVisibleContent("<img src=\"data:image/png;base64,AAAA\">"))
        assertTrue(readerRenderHasVisibleContent("<div style=\"background-image:url('data:image/png;base64,AAAA')\"></div>"))
        assertTrue(readerRenderHasVisibleContent("<table background=\"data:image/png;base64,AAAA\"><tr><td></td></tr></table>"))
        assertTrue(readerRenderHasVisibleContent("<hr>"))

        assertFalse(readerRenderHasVisibleContent(null))
        assertFalse(readerRenderHasVisibleContent(""))
        assertFalse(readerRenderHasVisibleContent("   "))
        assertFalse(readerRenderHasVisibleContent(MAIL_HTML_VERSION))
        assertFalse(readerRenderHasVisibleContent("<style>.a{color:red}</style><script>x()</script>"))
        assertFalse(readerRenderHasVisibleContent("<img src=\"https://example.org/a.png\">"))
        assertFalse(readerRenderHasVisibleContent("<div data-sx=\"https://example.org/a.png\"></div>"))
        assertFalse(readerRenderHasVisibleContent("<div style=\"background-image:url('https://example.org/a.png')\"></div>"))
        assertFalse(readerRenderHasVisibleContent("<div background=\"https://example.org/a.png\"></div>"))
    }

    @Test
    fun imageOnlyPagesHaveExactlyOneOutcomeInsteadOfEmptyBody() {
        val html = parseBody("<img src='https://example.org/image.png'>", true).html.orEmpty()
        assertTrue(readerHasRemoteImages(html))
        assertFalse(readerRenderHasVisibleContent(html))
        assertEquals(ReaderMissingPage.MANUAL, readerMissingPage(0, false, true, false))
        assertEquals(ReaderMissingPage.MANUAL, readerMissingPage(1, false, true, false))
        assertEquals(ReaderMissingPage.BLOCKED, readerMissingPage(3, false, true, false))
        assertEquals(ReaderMissingPage.IMAGE_FAILED, readerMissingPage(0, true, true, false))
        assertEquals(ReaderMissingPage.IMAGE_FAILED, readerMissingPage(2, true, true, true))
        assertEquals(ReaderMissingPage.EMPTY, readerMissingPage(3, false, false, false))
        assertEquals(ReaderMissingPage.FAILED, readerMissingPage(2, true, false, true))
    }

    @Test
    fun simpleStampedPagesDoNotNeedAnIntermediateLayout() {
        assertFalse(readerRequiresLocalLayout(MAIL_HTML_VERSION + "<p>Hello</p>"))
        assertFalse(readerRequiresLocalLayout(MAIL_HTML_VERSION + "<img data-sx='https://example.org/a'>"))
        assertTrue(readerRequiresLocalLayout("<p>legacy</p>"))
        assertTrue(readerRequiresLocalLayout(MAIL_HTML_VERSION + "<table width='640'></table>"))
        assertTrue(readerRequiresLocalLayout(MAIL_HTML_VERSION + "<div style='WIDTH:600px'></div>"))
        assertTrue(readerRequiresLocalLayout(MAIL_HTML_VERSION + "<img data-sx=\"data:image/png;base64,AAAA\">"))
    }

    @Test
    fun fastHeightRevealUsesMeasuredHeightAndZeroHeightFallback() {
        assertTrue(readerValidHeightPx(1))
        assertTrue(readerValidHeightPx(1200))
        assertFalse(readerValidHeightPx(0))
        assertFalse(readerValidHeightPx(-10))

        // A positive measured height reveals immediately without waiting for a stability streak.
        assertEquals(0, readerRevealFallbackDp(600, 900, 3f, 80, 1000))
        // Only a zero-height WRAP_CONTENT page uses the content-height fallback.
        assertEquals(302, readerRevealFallbackDp(0, 900, 3f, 80, 1000))
        assertEquals(80, readerRevealFallbackDp(0, 30, 3f, 80, 1000))
        assertEquals(1000, readerRevealFallbackDp(0, 6000, 3f, 80, 1000))
        assertEquals(0, readerRevealFallbackDp(0, 0, 3f, 80, 1000))
        assertEquals(0, readerRevealFallbackDp(0, 900, 0f, 80, 1000))
        assertEquals(0, readerRevealFallbackDp(0, 900, Float.NaN, 80, 1000))
    }

    @Test
    fun failedUpgradeRestoresTheTranslatedDomAndItsResetRevisionOnlyOnce() {
        val original = ReaderBaseVariant(local, 15, "device", false)
        original.touched = true
        original.applied = true
        val edit = original.nextRevision()
        val upgrade = ReaderBaseVariant(remote, 15, "wide", false)
        assertFalse(upgrade.touched)
        val restored = requireNotNull(readerUpgradeRollback(upgrade, original))
        assertTrue(restored === original)
        assertEquals(local, restored.render)
        assertTrue(restored.matches(15, "device", false, 0))
        assertTrue(restored.touched && restored.applied)
        assertTrue(restored.nextRevision() > edit)
        assertFalse(restored.matches(15, "wide", false, 0))
        assertFalse(restored.matches(15, "device", false, 1))
        assertNull(readerUpgradeRollback(ReaderBaseVariant(local, 15, "device", false), restored))
        assertNull(readerUpgradeRollback(upgrade, null))
    }

    @Test
    fun zeroHeightTimeoutDiscardsRatherThanReplacingTheReadableLayer() {
        val deadline = READER_REVEAL_ZERO_WAIT_MS
        val fallback = readerRevealFallbackDp(0, 0, 3f, 80, 1000)
        assertEquals(ReaderHeightAction.WAIT, readerHeightAction(0, fallback, deadline - 1))
        assertEquals(ReaderHeightAction.DISCARD, readerHeightAction(0, fallback, deadline))
        assertEquals(ReaderHeightAction.DISCARD, readerHeightAction(0, fallback, deadline + 1))
        assertEquals(ReaderHeightAction.REVEAL, readerHeightAction(1, 0, 0))
        assertEquals(ReaderHeightAction.REVEAL, readerHeightAction(0, 80, deadline))
    }

    @Test
    fun delayedRevealAndHintStatesAreBounded() {
        assertTrue(READER_REVEAL_ZERO_POLL_MS in 1L..READER_REVEAL_ZERO_WAIT_MS)
        assertTrue(READER_HEIGHT_MONITOR_POLL_MS in 1L..READER_HEIGHT_MONITOR_MS)
        assertTrue(READER_LAYER_READY_TIMEOUT_MS > READER_HEIGHT_MONITOR_MS)

        assertFalse(readerHeightWaitExpired(0, READER_REVEAL_ZERO_WAIT_MS))
        assertFalse(readerHeightWaitExpired(READER_REVEAL_ZERO_WAIT_MS - 1, READER_REVEAL_ZERO_WAIT_MS))
        assertTrue(readerHeightWaitExpired(READER_REVEAL_ZERO_WAIT_MS, READER_REVEAL_ZERO_WAIT_MS))
        assertTrue(readerHeightWaitExpired(READER_REVEAL_ZERO_WAIT_MS + 1, READER_REVEAL_ZERO_WAIT_MS))

        assertFalse(readerHeightMonitorExpired(0))
        assertFalse(readerHeightMonitorExpired(READER_HEIGHT_MONITOR_MS - 1))
        assertTrue(readerHeightMonitorExpired(READER_HEIGHT_MONITOR_MS))
        assertTrue(readerHeightMonitorExpired(500, maxMs = 500))
        assertFalse(readerHeightMonitorExpired(499, maxMs = 500))

        assertTrue(readerSlowLoadHintActive(hasVisibleContent = false, pending = true, fromCache = false))
        assertFalse(readerSlowLoadHintActive(hasVisibleContent = true, pending = true, fromCache = false))
        assertFalse(readerSlowLoadHintActive(hasVisibleContent = false, pending = false, fromCache = false))
        assertFalse(readerSlowLoadHintActive(hasVisibleContent = false, pending = true, fromCache = true))

        assertFalse(readerLoadingVisible(0))
        assertFalse(readerLoadingVisible(READER_LOADING_HINT_DELAY_MS - 1))
        assertTrue(readerLoadingVisible(READER_LOADING_HINT_DELAY_MS))
        assertTrue(readerLoadingVisible(READER_LOADING_HINT_DELAY_MS + 1))
        assertFalse(readerLoadingVisible(99, delayMs = 100))
        assertTrue(readerLoadingVisible(100, delayMs = 100))
        assertTrue(readerLoadingVisible(0, delayMs = 0))

        assertTrue(readerPendingHintActive(pending = true, fromCache = false))
        assertFalse(readerPendingHintActive(pending = true, fromCache = true))
        assertFalse(readerPendingHintActive(pending = false, fromCache = false))
    }
}
