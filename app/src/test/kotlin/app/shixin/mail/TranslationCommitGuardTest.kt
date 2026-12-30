package app.shixin.mail

import java.util.concurrent.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import org.junit.Assert.*
import org.junit.Test

class TranslationCommitGuardTest {
    private var generation = 3L
    private var revision = 8L
    private val requestJob = Job()
    private var writes = 0

    private fun commit(
        verify: () -> Unit = { check(revision == 8L) { "configuration changed" } },
        write: () -> Unit = { writes++ },
    ) = commitTranslationIfCurrent(3L, { generation }, { requestJob.ensureActive() }, verify, write)

    @Test fun normalRequestVerifiesBeforeWritingExactlyOnce() {
        var verified = false
        commit(verify = { verified = true }, write = {
            assertTrue(verified)
            writes++
        })
        assertEquals(1, writes)
    }

    @Test fun accountDeletionRejectsOldGenerationWithoutResurrectingOwnerData() {
        // Account removal increments the shared generation before deleting all owner rows.
        generation++
        writes = 0
        assertThrows(IllegalStateException::class.java) { commit() }
        assertEquals(0, writes)
    }

    @Test fun cancelledRequestNeverWritesEvenWithOtherwiseCurrentConfiguration() {
        requestJob.cancel()
        assertThrows(CancellationException::class.java) { commit() }
        assertEquals(0, writes)
    }

    @Test fun changedConfigurationNeverWritesWithAnUnchangedAccountGeneration() {
        revision++
        assertThrows(IllegalStateException::class.java) { commit() }
        assertEquals(0, writes)
    }

    @Test fun cancellationDuringReentrantVerificationIsCheckedAgainBeforeWrite() {
        assertThrows(CancellationException::class.java) {
            commit(verify = { requestJob.cancel() })
        }
        assertEquals(0, writes)
    }

    @Test fun removalDuringReentrantVerificationIsCheckedAgainBeforeWrite() {
        assertThrows(IllegalStateException::class.java) {
            commit(verify = { generation++ })
        }
        assertEquals(0, writes)
    }

    @Test fun failedCommitPropagatesAndCannotBecomeCachedSuccess() {
        var success = false
        assertThrows(IllegalStateException::class.java) {
            commit(write = { error("storage unavailable") })
            success = true
        }
        assertFalse(success)
        assertEquals(0, writes)
    }
}
