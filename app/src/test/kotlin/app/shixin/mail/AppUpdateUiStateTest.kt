package app.shixin.mail

import java.io.File
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateUiStateTest {
    @Test
    fun oldTokenProgressAndCallbacksAreIgnoredAfterNewJobBegins() {
        val task = UpdateTask()
        val first = task.begin()
        assertTrue(task.current(first))
        assertTrue(task.acceptsDownloadProgress(first, downloading = true))

        val second = task.begin()
        assertNotEquals(first, second)
        assertFalse(task.current(first))
        assertFalse(task.acceptsDownloadProgress(first, downloading = true))
        assertTrue(task.current(second))
    }

    @Test
    fun cancelInvalidatesTokenAndNextJobStillStarts() {
        val task = UpdateTask()
        val first = task.begin()
        task.cancel()
        assertFalse(task.current(first))
        assertFalse(task.acceptsDownloadProgress(first, downloading = true))

        val next = task.begin()
        assertTrue(task.current(next))
        assertNotEquals(first, next)
    }

    @Test
    fun progressIsIgnoredOutsideDownloadingPhase() {
        val task = UpdateTask()
        val token = task.begin()
        assertFalse(task.acceptsDownloadProgress(token, downloading = false))
    }

    @Test
    fun oldJobFinishDoesNotClearNewJob() {
        val task = UpdateTask()
        val oldToken = task.begin()
        val oldJob = Job()
        task.job = oldJob

        val newToken = task.begin()
        assertTrue(oldJob.isCancelled)
        val newJob = Job()
        task.job = newJob

        task.finish(oldToken)
        assertSame(newJob, task.job)
        task.finish(newToken)
        assertNull(task.job)
    }

    @Test
    fun downloadLeaseCleansOnlyUnverifiedFile() {
        val lease = UpdateDownloadLease()
        assertNull(lease.pendingCleanup())

        val file = File("shixin-180-test.apk")
        lease.attach(file)
        assertTrue(lease.pendingCleanup() === file)

        lease.markVerified()
        assertNull(lease.pendingCleanup())
        assertSame(file, lease.file)
    }

    @Test
    fun permissionClickShowsInstallInsteadOfLaunchingWhenAlreadyAllowed() {
        assertEquals(
            UpdatePermissionAction.SHOW_INSTALL,
            updatePermissionAction(canInstall = true),
        )
        assertEquals(
            UpdatePermissionAction.OPEN_SETTINGS,
            updatePermissionAction(canInstall = false),
        )
    }
}
