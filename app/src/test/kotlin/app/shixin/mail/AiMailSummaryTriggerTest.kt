package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

/** Behavioral tests of the production click gate; no source-text matching or real uploads. */
class AiMailSummaryTriggerTest {
    private fun decision(
        trigger: AiSummaryTrigger,
        active: Boolean = true,
        loading: Boolean = false,
        configured: Boolean = true,
        cached: Boolean = false,
    ): AiSummaryDecision = aiSummaryDecision(trigger, active, loading, configured, cached)

    @Test fun openingMailWithoutClickNeverStartsForAnyEnvironment() {
        for (active in listOf(false, true)) for (loading in listOf(false, true)) {
            for (configured in listOf(false, true)) for (cached in listOf(false, true)) {
                assertEquals(AiSummaryDecision.NONE,
                    decision(AiSummaryTrigger(), active, loading, configured, cached))
            }
        }
    }

    @Test fun clickWaitsForBothConfigurationAndCacheReadThenStartsOnce() {
        val click = AiSummaryTrigger().issue()
        repeat(3) {
            assertEquals(AiSummaryDecision.WAIT, decision(click, loading = true, configured = false))
            assertEquals(AiSummaryDecision.WAIT, decision(click, loading = true, cached = true))
        }
        assertEquals(AiSummaryDecision.START, decision(click))
        val consumed = click.consume()
        repeat(3) { assertEquals(AiSummaryDecision.NONE, decision(consumed)) }
    }

    @Test fun validCacheConsumesClickWithoutUploadAndEvictionDoesNotStartIt() {
        val click = AiSummaryTrigger().issue()
        assertEquals(AiSummaryDecision.CONSUME, decision(click, cached = true))
        val consumed = click.consume()
        assertEquals(AiSummaryDecision.NONE, decision(consumed, cached = true))
        assertEquals(AiSummaryDecision.NONE, decision(consumed, cached = false))
    }

    @Test fun explicitRegenerateBypassesCacheOnlyForThatClick() {
        val refresh = AiSummaryTrigger().issue(regenerate = true)
        assertEquals(AiSummaryDecision.START, decision(refresh, cached = true))
        val consumed = refresh.consume()
        assertEquals(AiSummaryDecision.NONE, decision(consumed, cached = true))
        val reopen = consumed.issue()
        assertFalse(reopen.regenerate)
        assertEquals(AiSummaryDecision.CONSUME, decision(reopen, cached = true))
    }

    @Test fun cancelDuringLoadingConsumesPendingClickWithoutRestartOnResume() {
        val state = ReaderAiState()
        state.requestSummary()
        assertEquals(AiSummaryDecision.WAIT, decision(state.summaryTrigger, loading = true))
        state.consumeSummary() // cancellation, stop, or pager-card disposal
        assertTrue(state.summaryRequested) // visibility alone is not authorization
        assertEquals(AiSummaryDecision.NONE, decision(state.summaryTrigger))
        assertEquals(AiSummaryDecision.NONE, decision(state.summaryTrigger, active = false))
        assertEquals(AiSummaryDecision.NONE, decision(state.summaryTrigger, loading = true))
    }

    @Test fun inactiveBeforeLoadingCompletesDropsClickRatherThanDeferringUpload() {
        val click = AiSummaryTrigger().issue()
        assertEquals(AiSummaryDecision.CONSUME,
            decision(click, active = false, loading = true, configured = false))
        assertEquals(AiSummaryDecision.NONE, decision(click.consume(), active = true))
    }

    @Test fun configurationMissingConsumesAndAddingConfigurationCannotReplayClick() {
        val click = AiSummaryTrigger().issue()
        assertEquals(AiSummaryDecision.CONSUME, decision(click, configured = false))
        assertEquals(AiSummaryDecision.NONE, decision(click.consume(), configured = true))
    }

    @Test fun refreshesAfterRequestCannotAuthorizeAnotherUpload() {
        val used = AiSummaryTrigger().issue().consume()
        // Configuration reload/resume, active toggles, and cache clear/generation changes
        // are environment changes only; they never issue a new command.
        for (active in listOf(false, true)) for (loading in listOf(false, true)) {
            for (configured in listOf(false, true)) for (cached in listOf(false, true)) {
                assertEquals(AiSummaryDecision.NONE,
                    decision(used, active, loading, configured, cached))
            }
        }
    }

    @Test fun closeConsumesAndReopenNeedsAnExplicitNewClick() {
        val state = ReaderAiState()
        state.requestSummary()
        val first = state.summaryTrigger.issued
        state.closeSummary()
        assertFalse(state.summaryRequested)
        assertEquals(AiSummaryDecision.NONE, decision(state.summaryTrigger))
        state.requestSummary()
        assertTrue(state.summaryRequested)
        assertEquals(first + 1L, state.summaryTrigger.issued)
        assertEquals(AiSummaryDecision.START, decision(state.summaryTrigger))
    }

    @Test fun switchingMailOrAccountDoesNotTransferAuthorization() {
        val firstMail = ReaderAiState()
        firstMail.requestSummary()
        firstMail.consumeSummary() // old page disposed; may still be visible when revisited
        val otherMail = ReaderAiState()
        val replacementAccountGeneration = ReaderAiState()
        assertEquals(AiSummaryDecision.NONE, decision(otherMail.summaryTrigger))
        assertEquals(AiSummaryDecision.NONE, decision(replacementAccountGeneration.summaryTrigger))
        assertEquals(AiSummaryDecision.NONE, decision(firstMail.summaryTrigger))
    }

    @Test fun failedOrCanceledRunRequiresNewRetryClick() {
        val state = ReaderAiState()
        state.requestSummary()
        assertEquals(AiSummaryDecision.START, decision(state.summaryTrigger))
        state.consumeSummary() // consumed before coroutine launch, regardless of its outcome
        assertEquals(AiSummaryDecision.NONE, decision(state.summaryTrigger))
        state.requestSummary(regenerate = true)
        assertEquals(AiSummaryDecision.START, decision(state.summaryTrigger, cached = true))
        state.consumeSummary()
        assertEquals(AiSummaryDecision.NONE, decision(state.summaryTrigger))
    }

    @Test fun consumingIsIdempotentAndNeverCreatesClick() {
        val idle = AiSummaryTrigger()
        assertEquals(idle, idle.consume())
        val used = idle.issue().consume()
        assertEquals(used, used.consume())
        assertEquals(used.issued, used.consumed)
    }
}
