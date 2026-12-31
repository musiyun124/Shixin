package app.shixin.mail

import com.sun.mail.iap.ProtocolException
import com.sun.mail.imap.protocol.IMAPProtocol
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.Properties
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImapDeletePolicyTest {
    // Use JavaMail's in-memory transport, including its actual command encoder and response parser.
    private class Connection(vararg replies: String, uidPlus: Boolean = true) {
        private val output = ByteArrayOutputStream()
        val protocol = IMAPProtocol(
            replies.joinToString("\r\n", postfix = "\r\n").byteInputStream(Charsets.US_ASCII),
            PrintStream(output), Properties().apply { this["mail.imap.reusetagprefix"] = "true" }, false
        )

        init {
            protocol.capabilities["MOVE"] = "MOVE"
            if (uidPlus) protocol.capabilities["UIDPLUS"] = "UIDPLUS"
        }

        fun commands() = output.toString("US-ASCII").lineSequence()
            .filter { it.isNotEmpty() }.map { it.substringAfter(' ') }.toList()
    }

    private val source = "* 4 FETCH (UID 17 FLAGS (\\Seen))"
    private fun expected(uid: Long) = listOf(
        "UID FETCH $uid (UID FLAGS)",
        "UID STORE $uid +FLAGS.SILENT (\\Deleted)",
        "UID EXPUNGE $uid",
        "UID FETCH $uid:$uid (UID)"
    )

    @Test
    fun missingUidPlusRefusesEveryItemBeforeWritingAndShowsWebmailHint() {
        val connection = Connection(uidPlus = false)
        for (uid in listOf(17L, 19L)) {
            val failure = assertThrows(MoveProblem::class.java) { connection.protocol.deleteTargetUid(uid) }
            assertTrue("网页邮箱" in failure.hint)
            assertEquals(failure.hint, failure.folderHint())
        }
        assertTrue(connection.commands().isEmpty())
    }

    @Test
    fun onlyTargetUidIsMarkedAndExpungedEvenWithAnotherDeletedMessage() {
        val connection = Connection(
            source, "* 5 FETCH (UID 18 FLAGS (\\Deleted))", "A0 OK fetched",
            "A1 OK marked", "* 4 EXPUNGE", "A2 OK expunged",
            "* 4 FETCH (UID 18 FLAGS (\\Deleted))", "A3 OK checked"
        )
        connection.protocol.deleteTargetUid(17L)
        assertEquals(expected(17L), connection.commands())
    }

    @Test
    fun invalidUidsNeverReachTheWire() {
        val connection = Connection()
        for (uid in listOf(-1L, 0L, 0x100000000L, Long.MAX_VALUE)) {
            val _ = assertThrows(MoveProblem::class.java) { connection.protocol.deleteTargetUid(uid) }
        }
        assertTrue(connection.commands().isEmpty())
    }

    @Test
    fun mismatchedUidMissingFlagsOrAlreadyDeletedStopsAfterSourceCheck() {
        for (reply in listOf("* 4 FETCH (UID 18 FLAGS ())", "* 4 FETCH (UID 17)", "* 4 FETCH (UID 17 FLAGS (\\Deleted))")) {
            val connection = Connection(reply, "A0 OK fetched")
            val _ = assertThrows(MoveProblem::class.java) { connection.protocol.deleteTargetUid(17L) }
            assertEquals(expected(17L).take(1), connection.commands())
        }
    }

    @Test
    fun batchUsesIndividualUidsAndRechecksCapabilityForEveryItem() {
        val connection = Connection(
            "* 1 FETCH (UID 1 FLAGS ())", "A0 OK fetched", "A1 OK marked", "A2 OK expunged", "A3 OK checked",
            "* 5 FETCH (UID 4294967295 FLAGS ())", "A4 OK fetched", "A5 OK marked", "A6 OK expunged", "A7 OK checked"
        )
        for (uid in listOf(1L, 0xffffffffL)) connection.protocol.deleteTargetUid(uid)
        connection.protocol.capabilities.clear()
        val _ = assertThrows(MoveProblem::class.java) { connection.protocol.deleteTargetUid(17L) }
        assertEquals(expected(1L) + expected(0xffffffffL), connection.commands())
    }

    @Test
    fun cancellationAfterStoreStopsWithoutAnotherCommand() {
        val connection = Connection(source, "A0 OK fetched", "A1 OK marked")
        val cancelled = CancellationException("cancelled")
        connection.protocol.addResponseHandler { if (it.tag == "A1") throw cancelled }
        val failure = assertThrows(CancellationException::class.java) { connection.protocol.deleteTargetUid(17L) }
        assertSame(cancelled, failure)
        assertEquals(expected(17L).take(2), connection.commands())
    }

    @Test
    fun refusedWritesAndLostResponsesNeverRetryOrFallBack() {
        for ((connection, count) in listOf(
            Connection(source, "A0 OK fetched", "A1 NO denied") to 2,
            Connection(source, "A0 OK fetched", "A1 OK marked", "A2 NO denied") to 3,
            Connection(source, "A0 OK fetched", "A1 OK marked", "* BYE disconnected") to 3,
            Connection(source, "A0 OK fetched", "A1 OK marked", "A2 OK expunged") to 4
        )) {
            val _ = assertThrows(ProtocolException::class.java) { connection.protocol.deleteTargetUid(17L) }
            assertEquals(expected(17L).take(count), connection.commands())
        }
    }

    @Test
    fun targetStillPresentIsNotSuccessAndDoesNotTriggerAnotherWrite() {
        val connection = Connection(
            source, "A0 OK fetched", "A1 OK marked", "A2 OK expunged", "* 4 FETCH (UID 17)", "A3 OK checked"
        )
        val failure = assertThrows(MoveProblem::class.java) { connection.protocol.deleteTargetUid(17L) }
        assertTrue("刷新" in failure.hint)
        assertEquals(expected(17L), connection.commands())
    }
}
