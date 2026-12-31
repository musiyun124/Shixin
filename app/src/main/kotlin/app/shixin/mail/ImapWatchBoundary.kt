package app.shixin.mail

import com.sun.mail.iap.ProtocolException
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.protocol.FetchResponse
import com.sun.mail.imap.protocol.IMAPProtocol
import com.sun.mail.imap.protocol.UID
import java.util.concurrent.CancellationException

private const val MAX_WATCH_UID = 0xffffffffL

// A conservative bounded checkpoint: the highest valid UID observed on the selected
// connection, or 0 when the selected folder is currently empty. Within one UIDVALIDITY,
// imapScan never lowers a cursor when the tail is expunged. Synthesizing the exclusive
// end in Long also covers UID 2^32-1.
internal data class ImapWatchBoundary(val validity: Long, val lastUid: Long) {
    fun scan(prevValidity: Long, prevMarker: Long): ImapScan {
        if (prevValidity !in 0L..MAX_WATCH_UID || prevMarker !in 0L..MAX_WATCH_UID)
            throw ProtocolException("Invalid saved IMAP watch cursor")
        return imapScan(prevValidity, prevMarker, validity, lastUid + 1L)
    }
}

// Used both during blocking protocol operations and immediately around durable writes.
// Lock order is account/cache (ensureCurrent) -> generation, never generation -> cache:
// an integration guard may call check() while holding Cache's lock, so write() validates
// ensureCurrent() before entering ifOpen and never calls ensureCurrent() while holding
// the generation lock. The generation lock only serializes the durable block and sealing.
// No network operation is performed while holding the watch generation's lock.
internal class ImapWatchFence(
    private val generation: MailWatchGeneration? = null,
    private val withAccountLock: (() -> Unit) -> Unit = { it() },
    private val ensureCurrent: () -> Unit
) {
    fun check() {
        if (generation?.isClosed == true) throw CancellationException("IMAP watch generation closed")
        ensureCurrent()
    }

    // Pin the slot through both validation and the side effect (including cleanup on
    // queue reads). Neither the caller nor the block may acquire Cache inside ifOpen.
    fun write(block: () -> Unit) = withAccountLock {
        check()
        val current = generation
        if (current == null) {
            block()
        } else if (!current.ifOpen(block)) {
            throw CancellationException("IMAP watch generation closed")
        }
    }
}

internal fun skipHealthyMailFallback(mode: SyncMode, oauth: Boolean, healthy: () -> Boolean): Boolean =
    oauth && mode == SyncMode.REALTIME && healthy()

internal fun IMAPFolder.freshWatchBoundary(fence: ImapWatchFence): ImapWatchBoundary = synchronized(this) {
    fence.check()
    // doCommand otherwise silently borrows a store connection when this folder is closed.
    if (!isOpen) throw ProtocolException("IMAP watch folder is closed")
    val selectedValidity = uidValidity
    if (selectedValidity !in 1L..MAX_WATCH_UID)
        throw ProtocolException("Missing selected IMAP UIDVALIDITY")
    val result = doCommand { protocol ->
        protocol.freshWatchBoundary(selectedValidity, fence::check) {
            // Runs inside doCommand after NOOP has dispatched pending responses, while
            // the selected folder's message cache lock is still held. Reading the live
            // selected folder count may use JavaMail's keepConnectionAlive, but not
            // IMAPFolder.getUIDNext's SELECT-time prediction or a cached Message UID.
            if (!isOpen || uidValidity != selectedValidity)
                throw ProtocolException("IMAP watch selection changed")
            messageCount
        }
    } as ImapWatchBoundary
    fence.check()
    if (!isOpen || uidValidity != result.validity)
        throw ProtocolException("IMAP watch selection changed")
    result
}

// JavaMail 1.6.8: doCommand holds the selected folder's message-cache lock, and
// protocol.noop() always goes to the wire on the selected connection, dispatching
// unsolicited EXISTS/EXPUNGE/FETCH before the folder's live message count is read.
// STATUS is forbidden on a selected mailbox by RFC 3501 6.3.10. The raw
// "FETCH * (UID)" response may contain several unsolicited FETCH responses with
// sequence-number shifts, so collect the highest valid UID actually observed as a
// conservative bounded checkpoint instead of demanding an exact unshifted tail.
internal fun IMAPProtocol.freshWatchBoundary(
    selectedValidity: Long,
    ensureCurrent: () -> Unit,
    messageCount: () -> Int
): ImapWatchBoundary {
    ensureCurrent()
    if (selectedValidity !in 1L..MAX_WATCH_UID)
        throw ProtocolException("Missing selected IMAP UIDVALIDITY")
    noop()
    ensureCurrent()
    val count = messageCount()
    ensureCurrent()
    if (count < 0) throw ProtocolException("Invalid IMAP watch message count")
    if (count == 0) return ImapWatchBoundary(selectedValidity, 0L)

    // '*' is the current last sequence number, not a UID or a cached message count.
    // Do not fail when more mail arrives during/after this FETCH: any later scan
    // starts after the checkpoint returned here. If the mailbox became empty, NO/BAD
    // or a response without a valid observed UID is a retryable failure.
    val responses = command("FETCH * (UID)", null)
    if (responses.isEmpty()) throw ProtocolException("Missing IMAP watch FETCH response")
    notifyResponseHandlers(responses)
    handleResult(responses.last())
    ensureCurrent()
    var highest = 0L
    for (response in responses) {
        if (response !is FetchResponse) continue
        val uid = response.getItem(UID::class.java)?.uid ?: continue
        if (uid !in 1L..MAX_WATCH_UID)
            throw ProtocolException("Invalid IMAP watch FETCH UID")
        if (uid > highest) highest = uid
    }
    if (highest == 0L) throw ProtocolException("Missing IMAP watch FETCH UID")
    return ImapWatchBoundary(selectedValidity, highest)
}
