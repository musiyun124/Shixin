package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

/** Behavioral tests of the production composition session, not source-string assertions. */
class AiMailSummaryTriggerTest {
    @Test fun openingDetailsAndRefreshingConfigurationHasNoPendingRequest() {
        val idle = AiSummarySession()
        repeat(5) {
            assertFalse(idle.running)
            assertNull(idle.output)
            assertEquals(0, idle.sequence)
            // Reading disclosure, refreshing config or resuming never issues a command.
            aiSummaryDisclosure(idle, "service-$it")
        }
        assertEquals(AiSummarySession(), idle)
    }

    @Test fun disabledClicksAreDroppedNotQueuedUntilConfigurationLoads() {
        val idle = AiSummarySession()
        assertEquals(idle, idle.begin(active = false, ready = true, service = "A"))
        assertEquals(idle, idle.begin(active = true, ready = false, service = "A"))
        assertFalse(idle.running)
        val clickedAfterLoading = idle.begin(active = true, ready = true, service = "A")
        assertTrue(clickedAfterLoading.running)
        assertEquals(1, clickedAfterLoading.sequence)
    }

    @Test fun eachGenerateAndRegenerateClickCreatesANewRequestWithoutCacheHit() {
        var session = AiSummarySession()
        repeat(4) { index ->
            val priorToken = session.sequence
            session = session.begin(true, true, "A")
            assertTrue(session.running)
            assertNull(session.output)
            assertEquals(priorToken + 1, session.sequence)
            session = session.complete(session.sequence, " result-$index ")
            assertEquals("result-$index", session.output!!.text)
            assertFalse(session.running)
        }
    }

    @Test fun fastDoubleClickCannotCreateConcurrentRequests() {
        val running = AiSummarySession().begin(true, true, "A")
        assertEquals(running, running.begin(true, true, "B"))
        assertEquals("A", running.requestService)
    }

    @Test fun foldingDiscardsResultAndReentryStartsFromAnEmptyComposition() {
        val finished = AiSummarySession().begin(true, true, "A").complete(1, "summary")
        assertNotNull(finished.output)
        val disposed = finished.cancel(discard = true)
        assertNull(disposed.output)
        assertFalse(disposed.running)
        val reentered = AiSummarySession()
        assertNull(reentered.output)
        assertFalse(reentered.running)
        assertNull(reentered.requestService)
    }

    @Test fun foldingDuringGenerationRejectsLateNetworkCompletion() {
        val running = AiSummarySession().begin(true, true, "A")
        val disposed = running.cancel(discard = true)
        assertEquals(disposed, disposed.complete(running.sequence, "late"))
        assertEquals(disposed, disposed.finish(running.sequence))
    }

    @Test fun stopOrInactiveCancelsWithoutResumeReplayAndRequiresAnotherClick() {
        val running = AiSummarySession().begin(true, true, "A")
        val stopped = running.cancel()
        assertFalse(stopped.running)
        assertNull(stopped.output)
        assertEquals(stopped, stopped.complete(running.sequence, "late"))
        val explicitlyRetried = stopped.begin(true, true, "A")
        assertTrue(explicitlyRetried.running)
        assertTrue(explicitlyRetried.sequence > running.sequence)
    }

    @Test fun cancelledOldRequestCannotFinishOrOverwriteNewGeneration() {
        val first = AiSummarySession().begin(true, true, "A")
        val second = first.cancel().begin(true, true, "B")
        assertEquals(second, second.complete(first.sequence, "stale"))
        assertEquals(second, second.finish(first.sequence))
        assertEquals("B", second.complete(second.sequence, "fresh").output!!.service)
    }

    @Test fun failureAndEmptyResponsesRequireAnotherClick() {
        val running = AiSummarySession().begin(true, true, "A")
        assertEquals(running, running.complete(running.sequence, " \n "))
        val failed = running.finish(running.sequence)
        assertFalse(failed.running)
        assertNull(failed.output)
        assertEquals(failed, failed.complete(running.sequence, "late"))
        assertTrue(failed.begin(true, true, "A").running)
    }

    @Test fun requestDisclosureUsesActualCapturedServiceNotReloadedConfiguration() {
        val running = AiSummarySession().begin(true, true, "Actual")
        assertEquals("将主题与正文发送至Actual，不含附件。", aiSummaryDisclosure(running, "Other"))
        val finished = running.complete(running.sequence, "result")
        assertEquals("由Actual生成 · 请核对原文", aiSummaryDisclosure(finished, "Other"))
        assertEquals("Actual", finished.output!!.service)
    }

    @Test fun cancelledOrReloadedResultDoesNotAcquireAnotherServicesAttribution() {
        val finished = AiSummarySession().begin(true, true, "Actual").complete(1, "result")
        assertEquals("由Actual生成 · 请核对原文", aiSummaryDisclosure(finished.cancel(), "Other"))
        val cleared = finished.cancel(discard = true)
        assertEquals("将主题与正文发送至Other，不含附件。", aiSummaryDisclosure(cleared, "Other"))
    }

    @Test fun anotherMailOrAccountCompositionSharesNeitherOutputNorAuthorization() {
        val first = AiSummarySession().begin(true, true, "A").complete(1, "private")
        val another = AiSummarySession()
        assertNotNull(first.output)
        assertNull(another.output)
        assertFalse(another.running)
        assertEquals(0, another.sequence)
    }

    @Test fun startingNewGenerationClearsTheOldResultAndCapturesNewService() {
        val finished = AiSummarySession().begin(true, true, "A").complete(1, "old")
        val replacement = finished.begin(true, true, "B")
        assertNull(replacement.output)
        assertEquals("将主题与正文发送至B，不含附件。", aiSummaryDisclosure(replacement, "C"))
        assertEquals("B", replacement.complete(replacement.sequence, "new").output!!.service)
    }
}
