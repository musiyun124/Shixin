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

    @Test fun destroyedViewIsNeverLiveEvenIfStillReferenced() {
        assertFalse(readerViewCallbackValid(alive = true, rendererGone = false, viewMatches = true, destroyed = true))
        assertFalse(readerLayerCallbackValid(alive = true, member = true, rendererGone = false, viewMatches = true, destroyed = true))
    }

    @Test fun focusedLayerIsBlockedAndClearedBeforeInvalidationAndRemoval() {
        val old = Any()
        val keep = Any()
        val layers = mutableListOf(old, keep)
        val events = mutableListOf<String>()
        assertTrue(retireReaderLayers(
            layers, outgoing = { it !== keep },
            liveView = { assertTrue(it === old); it },
            blockFocus = { events += "block" },
            hasFocus = { events += "check"; true },
            clearFocus = { assertTrue(it === old); events += "clear" },
            invalidate = { assertTrue(it === old && it in layers); events += "invalidate" },
        ))
        assertEquals(listOf("block", "check", "clear", "invalidate"), events)
        assertEquals(listOf(keep), layers)
    }

    @Test fun pendingCancellationDoesNotClearExternalFocusOrTouchDeadRenderer() {
        val pending = Any()
        val dead = Any()
        val layers = mutableListOf(pending, dead)
        val blocked = mutableListOf<Any>()
        retireReaderLayers(
            layers, outgoing = { true }, liveView = { if (it === dead) null else it },
            blockFocus = { blocked += it }, hasFocus = { false },
            clearFocus = { error("No retiring view has focus") }, invalidate = {},
        )
        assertEquals(listOf(pending), blocked)
        assertTrue(layers.isEmpty())
    }

    @Test fun synchronousFocusLossCannotTouchStaleViewOrRemoveLaterArrival() {
        val old = Any()
        val incoming = Any()
        val layers = mutableListOf(old)
        var current = old
        retireReaderLayers(
            layers, outgoing = { true }, liveView = { current },
            blockFocus = { current = incoming; layers += incoming },
            hasFocus = { error("View changed during focus search") },
            clearFocus = { error("Do not clear the new owner's focus") },
            invalidate = { assertTrue(it === old) },
        )
        assertEquals(listOf(incoming), layers)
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
