package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLayerPolicyTest {
    @Test fun viewCallbackRequiresAliveLiveRendererAndMatchingView() {
        assertTrue(readerViewCallbackValid(alive = true, rendererGone = false, viewMatches = true))
        assertFalse(readerViewCallbackValid(alive = false, rendererGone = false, viewMatches = true))
        assertFalse(readerViewCallbackValid(alive = true, rendererGone = true, viewMatches = true))
        assertFalse(readerViewCallbackValid(alive = true, rendererGone = false, viewMatches = false))
    }

    @Test fun layerCallbackAlsoRequiresMembership() {
        assertTrue(readerLayerCallbackValid(alive = true, member = true, rendererGone = false, viewMatches = true))
        assertFalse(readerLayerCallbackValid(alive = true, member = false, rendererGone = false, viewMatches = true))
        assertFalse(readerLayerCallbackValid(alive = false, member = true, rendererGone = false, viewMatches = true))
        assertFalse(readerLayerCallbackValid(alive = true, member = true, rendererGone = true, viewMatches = true))
        assertFalse(readerLayerCallbackValid(alive = true, member = true, rendererGone = false, viewMatches = false))
    }

    @Test fun alreadyRevealedVisibleLayerNeedsNoRecovery() {
        assertEquals(
            ReaderLayerRecovery.NONE,
            readerLayerRecovery(hasVisibleRevealed = true, hasVisibleReady = true, hasReady = true),
        )
    }

    @Test fun oldVisibleReadyLayerIsRevealedAfterPendingRemoval() {
        assertEquals(
            ReaderLayerRecovery.REVEAL_VISIBLE,
            readerLayerRecovery(hasVisibleRevealed = false, hasVisibleReady = true, hasReady = true),
        )
    }

    @Test fun readyPendingLayerPromotedWhenNoVisibleLayerCanShow() {
        assertEquals(
            ReaderLayerRecovery.PROMOTE_READY,
            readerLayerRecovery(hasVisibleRevealed = false, hasVisibleReady = false, hasReady = true),
        )
    }

    @Test fun noReadyLayerStaysHiddenUntilItsEffectFinishes() {
        assertEquals(
            ReaderLayerRecovery.NONE,
            readerLayerRecovery(hasVisibleRevealed = false, hasVisibleReady = false, hasReady = false),
        )
    }
}
