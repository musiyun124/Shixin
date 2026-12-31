package app.shixin.mail

import com.sun.mail.imap.protocol.IMAPProtocol
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PrintStream
import java.util.Properties
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImapReconcileProtocolTest {
    // Release each response only when that command has actually reached the wire.
    // Preloading both replies would be indistinguishable from unsolicited data.
    private class Wire(vararg replies: String) : InputStream() {
        val output = ByteArrayOutputStream()
        fun lines() = output.toString("US-ASCII").split("\r\n").filter { it.isNotEmpty() }
        private val chunks = replies.map { ByteArrayInputStream(it.toByteArray(Charsets.US_ASCII)) }
        private fun chunk() = chunks.getOrNull(lines().size - 1)
        override fun available() = chunk()?.available() ?: 0
        override fun read() = chunk()?.read() ?: -1
        override fun read(b: ByteArray, off: Int, len: Int) = chunk()?.read(b, off, len) ?: -1
        val protocol = IMAPProtocol(this, PrintStream(output),
            Properties().apply { this["mail.imap.reusetagprefix"] = "true" }, false)
        var closed = false
        init { protocol.addResponseHandler { if (it.isBYE) closed = true } }
    }

    private val live = "* 4 FETCH (UID 90 FLAGS (\\Seen))\r\n"
    private val ok = "A0 OK done\r\n"
    private val first = live + ok
    private val second = live + "A1 OK done\r\n"

    @Test fun preciseSetsAndTwoIndependentConfirmations() {
        val wire = Wire("* 2 FETCH (FLAGS (\\Flagged \\Deleted) UID 17)\r\n" + first,
            "* 1 FETCH (UID 9 FLAGS ())\r\n" + second)
        val actual = wire.protocol.reconcileFlags(listOf(90, 17, 10, 9), 90) {}
        assertEquals(mapOf(90L to ImapFlags(false, false), 17L to ImapFlags(true, true),
            9L to ImapFlags(true, false)), actual)
        assertEquals(listOf("A0 UID FETCH 90,17,10,9 (UID FLAGS)", "A1 UID FETCH 10,9,90 (UID FLAGS)"), wire.lines())
    }

    @Test fun noAbsenceNoSecondCommandExactFlagNamesAndNoNewRow() {
        val wire = Wire("* 1 fetch (uid 9 flags (\\Some \\Foo))\r\n" +
            "* 2 FETCH (UID 17 FLAGS (\\sEEn \\flAGGED))\r\n" + first)
        assertEquals(mapOf(9L to ImapFlags(true, false), 17L to ImapFlags(false, true)),
            wire.protocol.reconcileFlags(listOf(17, 9), 90) {})
        assertEquals(1, wire.lines().size)
    }

    @Test fun malformedUnrequestedOrFailedNeverCountsAsMissing() {
        for (bad in listOf("* 1 FETCH (UID 9 FLAGS)", "* 1 FETCH (UID 9 BROKEN x)",
            "* 1 FETCH (UID 9 FLAGS ()) junk", "* 1 FETCH (FLAGS ())", "* 1 FETCH (UID 9)",
            "* 1 FETCH (UID 9 FLAGS (\\Seen  \\Flagged))", "* 2 FETCH (UID 15 FLAGS ())",
            "* 1 FETCH (UID 9 UID 9 FLAGS ())", "* 4 FETCH (UID 9 FLAGS ())", "* 1 EXPUNGE",
            "* 0 EXISTS", "* OK [UIDVALIDITY 22] changed", "* BYE down", "+ continue",
            "B0 OK wrong", "A0 BAD syntax", "A0 NO denied", "A0 OK[bad]", "A0 OK [CLOSED] changed")) {
            val wire = Wire(bad + "\r\n" + first, second)
            val _ = assertThrows(Exception::class.java) { val _ = wire.protocol.reconcileFlags(listOf(9), 90) {} }
            assertTrue(bad, wire.closed)
            assertEquals(1, wire.lines().size)
        }
    }

    @Test fun truncatedOrEmptyEitherRoundOrUnexpectedTrailingDataPoisonsStream() {
        for (wire in listOf(Wire(ok), Wire(live), Wire(first, "A1 OK done\r\n"), Wire(first, live),
            Wire(first, second.replace("* 4 FETCH", "* 3 FETCH")),
            Wire(first, live + "A0 OK reused\r\n"), Wire(first, live + "A1 OK noCRLF"),
            Wire(first, second + "* BYE bye\r\n"), Wire(first, live + "A1 NO failed\r\n"))) {
            val _ = assertThrows(Exception::class.java) { val _ = wire.protocol.reconcileFlags(listOf(9), 90) {} }
            assertTrue(wire.closed)
        }
    }

    @Test fun cancelledBetweenCommandsAndInvalidRequests() {
        val wire = Wire(first, second)
        for (ids in listOf(emptyList(), listOf(0L), listOf(9L, 9L), listOf(0x100000000L), (1L..80L).toList())) {
            val _ = assertThrows(IllegalArgumentException::class.java) { val _ = wire.protocol.reconcileFlags(ids, 90) {} }
        }
        assertTrue(wire.lines().isEmpty())
        val _ = assertThrows(CancellationException::class.java) {
            val _ = wire.protocol.reconcileFlags(listOf(9), 90) { if (wire.lines().isNotEmpty()) throw CancellationException() }
        }
        assertEquals(1, wire.lines().size)
    }
}
