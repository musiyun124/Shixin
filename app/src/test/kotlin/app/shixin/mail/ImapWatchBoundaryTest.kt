package app.shixin.mail

import com.sun.mail.iap.ProtocolException
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import com.sun.mail.imap.protocol.IMAPProtocol
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.Properties
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.mail.MessagingException
import javax.mail.Session
import javax.mail.URLName
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImapWatchBoundaryTest {
    private class Script {
        private val lines = ArrayList<String>()
        private val pendingCounts = ArrayDeque<Int>()
        private var tag = 0

        fun step(vararg replies: String, completion: String = "OK done") {
            lines += replies
            lines += "A${tag++} $completion"
        }

        fun baseline(validity: Long = 7L, uidNext: Long = 11L, count: Int = 1) {
            step("* FLAGS (\\Seen)", "* $count EXISTS", "* OK [UIDVALIDITY $validity] valid",
                "* OK [UIDNEXT $uidNext] next")
        }

        fun boundary(
            uid: Long,
            count: Int = 1,
            noopReplies: List<String> = emptyList(),
            noopCompletion: String = "OK done",
            fetchReplies: List<String>? = null,
            fetchCompletion: String? = "OK done"
        ) {
            pendingCounts.addLast(count)
            step(*noopReplies.toTypedArray(), completion = noopCompletion) // NOOP dispatch.
            if (count == 0) return
            val replies = fetchReplies ?: listOf("* 1 FETCH (UID $uid)")
            if (fetchCompletion == null) lines += replies
            else step(*replies.toTypedArray(), completion = fetchCompletion)
        }

        fun nextCount(): Int = pendingCounts.removeFirst()

        fun bytes() = lines.joinToString("\r\n", postfix = "\r\n").byteInputStream(Charsets.US_ASCII)
    }

    // Fail any command that tries to send STATUS on the selected folder.
    private class StatusRejectingPrintStream(buffer: ByteArrayOutputStream) : PrintStream(buffer) {
        private val line = StringBuilder()

        private fun accept(byte: Int) {
            val ch = byte.toChar()
            if (ch == '\r' || ch == '\n') {
                val _ = line.setLength(0)
            } else {
                val _ = line.append(ch)
                if (line.toString().uppercase().contains("STATUS"))
                    throw AssertionError("STATUS is forbidden on a selected folder")
            }
        }

        override fun write(b: Int) {
            accept(b)
            super.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            for (i in off until off + len) accept(b[i].toInt())
            super.write(b, off, len)
        }
    }

    // The real 1.6.8 protocol encoder/parser, no socket, credentials, or live mailbox.
    private class Connection(script: Script, validity: Long = 7L) {
        private val output = ByteArrayOutputStream()
        val protocol = IMAPProtocol(script.bytes(), StatusRejectingPrintStream(output),
            Properties().apply { this["mail.imap.reusetagprefix"] = "true" }, false)
        val folder = SelectedFolder(protocol, validity, script::nextCount)

        fun commands() = output.toString("US-ASCII").lineSequence()
            .filter { it.isNotEmpty() }.map { it.substringAfter(' ') }.toList()
    }

    // Exercise the actual production IMAPFolder.doCommand wrapper too; only the
    // selected-transport acquisition is replaced with an in-memory connection.
    private class SelectedFolder(
        private val selectedProtocol: IMAPProtocol,
        var selectedValidity: Long,
        private val nextCount: () -> Int
    ) : IMAPFolder("INBOX", '/', IMAPStore(Session.getInstance(Properties()),
        URLName("imap", "invalid.test", 143, null, null, null)), false) {
        var selected = true
        var commandCalls = 0
        var countReads = 0
        var onCount: (() -> Unit)? = null
        override fun isOpen(): Boolean = selected
        override fun getUIDValidity(): Long = selectedValidity
        override fun getUIDNext(): Long = throw AssertionError("SELECT snapshot is not a boundary")
        override fun getMessageCount(): Int {
            check(selected) { "message count read from a closed selected folder" }
            val _ = countReads++
            onCount?.invoke()
            return nextCount()
        }
        override fun doProtocolCommand(cmd: IMAPFolder.ProtocolCommand): Any? {
            check(selected)
            val _ = commandCalls++
            return cmd.doCommand(selectedProtocol)
        }
    }

    private fun fence() = ImapWatchFence { }
    private val scanCommands = listOf("NOOP", "FETCH * (UID)")

    @Test
    fun noopWithLiveFolderCountNeverSendsStatusAndRepeatedArrivalsAdvanceCursor() {
        val connection = Connection(Script().apply {
            baseline()
            boundary(10L, count = 1)
            boundary(12L, count = 2)
            boundary(99L, count = 3)
        })
        val select = connection.protocol.examine("INBOX")
        assertEquals(11L, select.uidnext)
        val first = connection.folder.freshWatchBoundary(fence()).scan(0L, 0L)
        assertFalse(first.notify) // First login never replays existing mail.
        assertEquals(10L, first.marker)
        val second = connection.folder.freshWatchBoundary(fence()).scan(7L, first.marker)
        assertTrue(second.notify)
        assertEquals(ImapScan(true, 12L, 11L, 12L), second)
        val third = connection.folder.freshWatchBoundary(fence()).scan(7L, second.marker)
        assertEquals(ImapScan(true, 99L, 13L, 99L), third)
        assertEquals(11L, select.uidnext) // Neither NOOP nor scans changed the old prediction.
        assertEquals(listOf("EXAMINE INBOX") + scanCommands + scanCommands + scanCommands,
            connection.commands())
        assertEquals(3, connection.folder.countReads)
        assertFalse(connection.commands().any { it.startsWith("STATUS") })
    }

    @Test
    fun emptyMailboxUsesNoFetchAndFirstMessageNotifiesInsteadOfRebaselining() {
        val connection = Connection(Script().apply {
            boundary(0L, count = 0)
            boundary(1L, count = 1)
        })
        val empty = connection.folder.freshWatchBoundary(fence()).scan(0L, 0L)
        assertEquals(ImapScan(false, 0L, 0L, 0L), empty)
        val first = connection.folder.freshWatchBoundary(fence()).scan(7L, empty.marker)
        assertEquals(ImapScan(true, 1L, 1L, 1L), first)
        assertEquals(listOf("NOOP", "NOOP") + scanCommands.drop(1), connection.commands())
        assertEquals(2, connection.folder.countReads)
    }

    @Test
    fun uidHolesAndExpungedTailAndEmptyMailboxNeverLowerAnInitializedCursor() {
        val connection = Connection(Script().apply {
            boundary(1000L, count = 2)
            boundary(2L, count = 1)
            boundary(0L, count = 0)
            boundary(3000L, count = 1)
        })
        val gapped = connection.folder.freshWatchBoundary(fence()).scan(7L, 17L)
        assertEquals(ImapScan(true, 1000L, 18L, 1000L), gapped)
        val expunged = connection.folder.freshWatchBoundary(fence()).scan(7L, gapped.marker)
        assertEquals(ImapScan(false, 1000L, 0L, 0L), expunged)
        val empty = connection.folder.freshWatchBoundary(fence()).scan(7L, expunged.marker)
        assertEquals(expunged, empty)
        assertEquals(ImapScan(true, 3000L, 1001L, 3000L),
            connection.folder.freshWatchBoundary(fence()).scan(7L, empty.marker))
        assertEquals(listOf("NOOP", "FETCH * (UID)", "NOOP", "FETCH * (UID)",
            "NOOP", "NOOP", "FETCH * (UID)"), connection.commands())
        assertEquals(4, connection.folder.countReads)
    }

    @Test
    fun maximumUidIsIncludedAndNoUnsignedWrapOrWireSuccessorIsNeeded() {
        val connection = Connection(Script().apply {
            boundary(0xffffffffL, count = 1)
            boundary(0xffffffffL, count = 1)
        })
        assertEquals(ImapScan(true, 0xffffffffL, 0xffffffffL, 0xffffffffL),
            connection.folder.freshWatchBoundary(fence()).scan(7L, 0xfffffffeL))
        assertEquals(ImapScan(false, 0xffffffffL, 0L, 0L),
            connection.folder.freshWatchBoundary(fence()).scan(7L, 0xffffffffL))
        assertEquals(scanCommands + scanCommands, connection.commands())
        assertFalse(connection.commands().any { "4294967296" in it })
    }

    @Test
    fun countGrowthAcrossScansAndInsideFetchIsAcceptedNotRejected() {
        val growing = Connection(Script().apply { boundary(40L, count = 5) })
        assertEquals(ImapScan(true, 40L, 18L, 40L),
            growing.folder.freshWatchBoundary(fence()).scan(7L, 17L))
        assertEquals(scanCommands, growing.commands())
        assertEquals(1, growing.folder.countReads)

        // New mail arriving while the FETCH is processed may add EXISTS and a higher UID.
        val arriving = Connection(Script().apply {
            boundary(40L, count = 1, fetchReplies = listOf("* 2 EXISTS", "* 2 FETCH (UID 41)"))
        })
        assertEquals(ImapScan(true, 41L, 18L, 41L),
            arriving.folder.freshWatchBoundary(fence()).scan(7L, 17L))
        assertEquals(scanCommands, arriving.commands())
        assertEquals(1, arriving.folder.countReads)
    }

    @Test
    fun multipleUnsolicitedFetchResponsesUseHighestObservedValidUidAfterDispatch() {
        val connection = Connection(Script().apply {
            boundary(
                uid = 50L,
                count = 2,
                noopReplies = listOf("* 1 EXPUNGE", "* 2 EXISTS"),
                fetchReplies = listOf(
                    "* 1 FETCH (FLAGS (\\Seen))",
                    "* 2 FETCH (UID 50)",
                    "* 1 FETCH (UID 18)",
                    "* 3 FETCH (UID 42 FLAGS (\\Deleted))"
                )
            )
        })
        val events = ArrayList<String>()
        connection.protocol.addResponseHandler { events += it.toString() }
        connection.folder.onCount = { events += "COUNT" }
        assertEquals(50L, connection.folder.freshWatchBoundary(fence()).lastUid)
        val expunge = events.indexOfFirst { it.contains("EXPUNGE") }
        val exists = events.indexOfFirst { it.contains("EXISTS") }
        val count = events.indexOf("COUNT")
        val fetch = events.indexOfFirst { it.contains("FETCH") }
        assertTrue(expunge >= 0)
        assertTrue(exists > expunge)
        assertTrue(count > exists)
        assertTrue(fetch > count)
        assertEquals(scanCommands, connection.commands())
    }

    @Test
    fun missingInvalidOrFailedFetchNeverReturnsBoundary() {
        val fetches = listOf(
            emptyList(),
            listOf("* 1 FETCH (FLAGS ())"),
            listOf("* 1 FETCH (UID 0)"),
            listOf("* 1 FETCH (UID 4294967296)"),
            listOf("* 1 FETCH (UID 18)", "* 2 FETCH (UID 4294967296)"),
            listOf("* 1 FETCH (UID 18)", "* BYE lost")
        )
        for (replies in fetches) {
            val connection = Connection(Script().apply {
                boundary(18L, count = 1, fetchReplies = replies)
            })
            val _ = assertThrows(MessagingException::class.java) { val _ = connection.folder.freshWatchBoundary(fence()) }
            assertEquals(scanCommands, connection.commands())
        }
        for (completion in listOf("NO empty now", "BAD failed")) {
            val connection = Connection(Script().apply {
                boundary(18L, count = 1, fetchReplies = listOf("* 1 FETCH (UID 18)"),
                    fetchCompletion = completion)
            })
            val _ = assertThrows(MessagingException::class.java) { val _ = connection.folder.freshWatchBoundary(fence()) }
            assertEquals(scanCommands, connection.commands())
        }
        val eofFetch = Connection(Script().apply { boundary(18L, count = 1, fetchCompletion = null) })
        val _ = assertThrows(MessagingException::class.java) { val _ = eofFetch.folder.freshWatchBoundary(fence()) }
        assertEquals(scanCommands, eofFetch.commands())

        for (completion in listOf("NO unavailable", "BAD unsupported")) {
            val connection = Connection(Script().apply {
                boundary(18L, count = 1, noopCompletion = completion)
            })
            val _ = assertThrows(MessagingException::class.java) { val _ = connection.folder.freshWatchBoundary(fence()) }
            assertEquals(listOf("NOOP"), connection.commands())
            assertEquals(0, connection.folder.countReads)
        }
        val byeNoop = Connection(Script().apply {
            boundary(18L, count = 1, noopReplies = listOf("* BYE lost"))
        })
        val _ = assertThrows(MessagingException::class.java) { val _ = byeNoop.folder.freshWatchBoundary(fence()) }
        assertEquals(listOf("NOOP"), byeNoop.commands())
        val eofNoop = Connection(Script())
        val _ = assertThrows(MessagingException::class.java) { val _ = eofNoop.folder.freshWatchBoundary(fence()) }
        assertEquals(listOf("NOOP"), eofNoop.commands())
        assertEquals(0, eofNoop.folder.countReads)

        val negative = Connection(Script().apply { boundary(18L, count = -1) })
        val _ = assertThrows(MessagingException::class.java) { val _ = negative.folder.freshWatchBoundary(fence()) }
        assertEquals(listOf("NOOP"), negative.commands())
    }

    @Test
    fun validityChangeRequiresReselectBaselineAndFailsMidOperation() {
        val duringNoop = Connection(Script().apply { boundary(18L, count = 1) })
        duringNoop.protocol.addResponseHandler {
            if (it.tag == "A0") duringNoop.folder.selectedValidity = 8L
        }
        val _ = assertThrows(MessagingException::class.java) { val _ = duringNoop.folder.freshWatchBoundary(fence()) }
        assertEquals(listOf("NOOP"), duringNoop.commands())
        assertEquals(0, duringNoop.folder.countReads)

        val duringFetch = Connection(Script().apply { boundary(40L, count = 1) })
        duringFetch.protocol.addResponseHandler {
            if (it.tag == "A1") duringFetch.folder.selectedValidity = 8L
        }
        val _ = assertThrows(ProtocolException::class.java) { val _ = duringFetch.folder.freshWatchBoundary(fence()) }
        assertEquals(scanCommands, duringFetch.commands())

        val reselected = Connection(Script().apply {
            boundary(50L, count = 1)
            boundary(51L, count = 2)
        }, validity = 8L)
        val reset = reselected.folder.freshWatchBoundary(fence()).scan(7L, 1000L)
        assertEquals(ImapScan(false, 50L, 0L, 0L), reset)
        assertEquals(ImapScan(true, 51L, 51L, 51L),
            reselected.folder.freshWatchBoundary(fence()).scan(8L, reset.marker))
    }

    @Test
    fun invalidSelectedValidityNeverReachesWireAndInvalidSavedCursorDoesNotWrap() {
        for (validity in listOf(0L, -1L, 0x100000000L)) {
            val connection = Connection(Script(), validity)
            val _ = assertThrows(ProtocolException::class.java) { val _ = connection.folder.freshWatchBoundary(fence()) }
            assertEquals(0, connection.folder.commandCalls)
            assertTrue(connection.commands().isEmpty())
        }
        val connection = Connection(Script().apply { boundary(18L, count = 1) })
        val boundary = connection.folder.freshWatchBoundary(fence())
        for (marker in listOf(-1L, 0x100000000L, Long.MAX_VALUE)) {
            val _ = assertThrows(ProtocolException::class.java) { val _ = boundary.scan(7L, marker) }
        }
    }

    @Test
    fun closedFolderNeverBorrowsStoreConnectionAndClosedSelectionAfterReplyFails() {
        val closed = Connection(Script())
        closed.folder.selected = false
        val _ = assertThrows(ProtocolException::class.java) { val _ = closed.folder.freshWatchBoundary(fence()) }
        assertEquals(0, closed.folder.commandCalls)
        assertTrue(closed.commands().isEmpty())
        assertEquals(0, closed.folder.countReads)

        val duringNoop = Connection(Script().apply { boundary(18L, count = 1) })
        duringNoop.protocol.addResponseHandler {
            if (it.tag == "A0") duringNoop.folder.selected = false
        }
        val _ = assertThrows(MessagingException::class.java) { val _ = duringNoop.folder.freshWatchBoundary(fence()) }
        assertEquals(listOf("NOOP"), duringNoop.commands())
        assertEquals(0, duringNoop.folder.countReads)

        val duringFetch = Connection(Script().apply { boundary(18L, count = 1) })
        duringFetch.protocol.addResponseHandler {
            if (it.tag == "A1") duringFetch.folder.selected = false
        }
        val _ = assertThrows(ProtocolException::class.java) { val _ = duringFetch.folder.freshWatchBoundary(fence()) }
        assertEquals(scanCommands, duringFetch.commands())
    }

    @Test
    fun nonIdleFolderRepeatsNoopScansOnSameConnectionWithoutUidNext() {
        val connection = Connection(Script().apply {
            boundary(10L, count = 1)
            boundary(12L, count = 2)
        })
        assertFalse(connection.protocol.hasCapability("IDLE"))
        assertEquals(10L, connection.folder.freshWatchBoundary(fence()).lastUid)
        assertEquals(12L, connection.folder.freshWatchBoundary(fence()).lastUid)
        assertEquals(scanCommands + scanCommands, connection.commands())
        assertEquals(2, connection.folder.commandCalls)
    }

    @Test
    fun closedGenerationStopsBeforeWireOrImmediatelyAfterBlockingNoop() {
        val generation = MailWatchGeneration.next()
        val guard = ImapWatchFence(generation) { }
        val connection = Connection(Script().apply { boundary(18L, count = 1) })
        connection.protocol.addResponseHandler { if (it.tag == "A0") generation.markClosed() }
        val _ = assertThrows(CancellationException::class.java) { val _ = connection.folder.freshWatchBoundary(guard) }
        assertEquals(listOf("NOOP"), connection.commands())
        assertEquals(0, connection.folder.countReads)
        var wrote = false
        val _ = assertThrows(CancellationException::class.java) { guard.write { wrote = true } }
        assertFalse(wrote)
        val unopened = Connection(Script())
        val _ = assertThrows(CancellationException::class.java) { val _ = unopened.folder.freshWatchBoundary(guard) }
        assertTrue(unopened.commands().isEmpty())
        assertEquals(0, unopened.folder.commandCalls)
    }

    @Test
    fun coroutineCancellationAndAccountChangeAreNotSwallowedOrAllowedToWrite() {
        val job = Job()
        val coroutineGuard = ImapWatchFence { job.ensureActive() }
        val connection = Connection(Script().apply { boundary(18L, count = 1) })
        connection.protocol.addResponseHandler { if (it.tag == "A1") job.cancel() }
        val _ = assertThrows(CancellationException::class.java) { val _ = connection.folder.freshWatchBoundary(coroutineGuard) }
        assertEquals(scanCommands, connection.commands())
        assertEquals(1, connection.folder.countReads)

        var current = true
        val changed = AccountChanged()
        val accountGuard = ImapWatchFence { if (!current) throw changed }
        val other = Connection(Script().apply { boundary(18L, count = 1) })
        other.protocol.addResponseHandler { if (it.tag == "A1") current = false }
        val failure = assertThrows(AccountChanged::class.java) { val _ = other.folder.freshWatchBoundary(accountGuard) }
        assertSame(changed, failure)
        var wrote = false
        val _ = assertThrows(AccountChanged::class.java) { accountGuard.write { wrote = true } }
        assertFalse(wrote)
    }

    @Test
    fun sealingAfterBoundaryStillFencesTheDurableCursorWrite() {
        val generation = MailWatchGeneration.next()
        val guard = ImapWatchFence(generation) { }
        val connection = Connection(Script().apply { boundary(18L, count = 1) })
        val scan = connection.folder.freshWatchBoundary(guard).scan(7L, 17L)
        generation.markClosed()
        var cursor = 17L
        val _ = assertThrows(CancellationException::class.java) { guard.write { cursor = scan.marker } }
        assertEquals(17L, cursor)
    }

    @Test
    fun writeRunsEnsureCurrentOutsideGenerationLockAndRejectsIfClosedMeanwhile() {
        val generation = MailWatchGeneration.next()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val markClosedDone = CountDownLatch(1)
        val guard = ImapWatchFence(generation) {
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
        }
        var wrote = false
        val failure = AtomicReference<Throwable?>()
        val writer = Thread {
            try {
                guard.write { wrote = true }
            } catch (t: Throwable) {
                failure.set(t)
            }
        }
        writer.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val closer = Thread {
            generation.markClosed()
            markClosedDone.countDown()
        }
        closer.start()
        val closedWhileEnsureCurrent = markClosedDone.await(1, TimeUnit.SECONDS)
        release.countDown()
        writer.join(5000)
        closer.join(5000)
        assertTrue("ensureCurrent must not run under the generation lock", closedWhileEnsureCurrent)
        assertFalse(wrote)
        assertTrue(failure.get() is CancellationException)
    }

    @Test
    fun writeGenerationLockOnlySerializesDurableBlockAndSealing() {
        val generation = MailWatchGeneration.next()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blockDone = CountDownLatch(1)
        val markClosedDone = CountDownLatch(1)
        var ensureCurrentCalls = 0
        var callsAtBlockStart = -1
        val guard = ImapWatchFence(generation) { val _ = ensureCurrentCalls++ }
        val writer = Thread {
            guard.write {
                callsAtBlockStart = ensureCurrentCalls
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                blockDone.countDown()
            }
        }
        writer.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertEquals(1, callsAtBlockStart)
        val closer = Thread {
            generation.markClosed()
            markClosedDone.countDown()
        }
        closer.start()
        assertFalse("markClosed must wait for the in-flight durable write",
            markClosedDone.await(300, TimeUnit.MILLISECONDS))
        release.countDown()
        assertTrue(blockDone.await(5, TimeUnit.SECONDS))
        assertTrue(markClosedDone.await(5, TimeUnit.SECONDS))
        writer.join(5000)
        closer.join(5000)
        assertEquals(1, ensureCurrentCalls)
        var wrote = false
        val _ = assertThrows(CancellationException::class.java) { guard.write { wrote = true } }
        assertFalse(wrote)
        assertEquals(1, ensureCurrentCalls) // Closed pre-check rejects before the block.
    }

    @Test
    fun periodicImapCheckCannotBeSkippedByAHealthyHeartbeatButGmailIsUnchanged() {
        var healthReads = 0
        assertFalse(skipHealthyMailFallback(SyncMode.REALTIME, oauth = false) { val _ = healthReads++; true })
        assertEquals(0, healthReads)
        assertTrue(skipHealthyMailFallback(SyncMode.REALTIME, oauth = true) { val _ = healthReads++; true })
        assertFalse(skipHealthyMailFallback(SyncMode.REALTIME, oauth = true) { false })
        assertFalse(skipHealthyMailFallback(SyncMode.MANUAL, oauth = true) { val _ = healthReads++; true })
        assertEquals(1, healthReads)
    }
}
