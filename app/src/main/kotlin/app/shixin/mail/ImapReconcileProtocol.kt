package app.shixin.mail

import com.sun.mail.iap.Response
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.protocol.IMAPProtocol

internal data class ImapFlags(val unread: Boolean, val star: Boolean)

// Accept only a complete UID/FLAGS pair, in either order. JavaMail 1.6.8's FLAGS
// parser accepts missing lists and treats every \\S... as Seen; don't use its flags.
private val pair = Regex("""\* ([1-9][0-9]{0,9}) FETCH \((?:UID ([1-9][0-9]{0,9}) FLAGS \(([^()]*)\)|FLAGS \(([^()]*)\) UID ([1-9][0-9]{0,9}))\)""", RegexOption.IGNORE_CASE)

private fun flags(list: String): ImapFlags {
    val tokens = if (list.isEmpty()) emptyList() else list.lowercase().split(' ')
    for (token in tokens) {
        val atom = token.removePrefix("\\")
        check(atom.isNotEmpty() && atom.none { it in "(){%*\"\\] " })
    }
    check(tokens.distinct().size == tokens.size)
    return ImapFlags("\\seen" !in tokens, "\\flagged" in tokens)
}

// Caller holds the selected folder's messageCacheLock via doCommand. Protocol.command
// silently skips ParsingException. Instead read each CRLF-framed response directly,
// without a destructive FETCH parser. No other command may consume part of this stream.
private fun IMAPProtocol.exactFlags(ids: List<Long>, sequence: MutableMap<Long, Long>): Map<Long, ImapFlags> = synchronized(this) {
    check(!hasResponse())
    val tag = writeCommand("UID FETCH ${ids.joinToString(",")} (UID FLAGS)", null)
    val requested = ids.toSet()
    val found = linkedMapOf<Long, ImapFlags>()
    while (true) {
        val response = Response(this)
        val line = response.toString()
        check(line.length <= 8192 && line.all { it in ' '..'~' })
        if (response.isTagged) {
            check(response.tag == tag && response.isOK && line.startsWith("$tag "))
            val status = line.substring(tag.length + 1)
            check(status.startsWith("OK ", ignoreCase = true) && status.drop(3).isNotBlank())
            // No selection-changing response codes, e.g. [CLOSED] or [UIDVALIDITY ...].
            check(!status.drop(3).trimStart().startsWith('[') && !hasResponse())
            break
        }
        // Unsolicited data (including EXPUNGE, EXISTS or another UID), continuations,
        // malformed lines and BYE all poison this observation, not just the offending UID.
        val fields = checkNotNull(pair.matchEntire(line)).groupValues
        val seq = fields[1].toLong()
        val uid = fields[2].ifEmpty { fields[5] }.toLong()
        check(uid in requested && seq <= uid && uid !in found)
        check(seq !in sequence || sequence[seq] == uid)
        sequence[seq] = uid
        found[uid] = flags(fields[3].ifEmpty { fields[4] })
    }
    // No EXPUNGE is accepted; UID/sequence must remain one-to-one and ordered.
    check(sequence.toSortedMap().values.zipWithNext().all { (a, b) -> a < b })
    found
}

// A positive control from *this* head is required in both independent commands.
// Thus an empty selection, or a server returning only tagged OK, never erases a batch.
internal fun IMAPProtocol.reconcileFlags(
    ids: List<Long>, witness: Long, active: () -> Unit
): Map<Long, ImapFlags> {
    require(ids.size in 1..IMAP_RECONCILE_BATCH && ids.distinct().size == ids.size)
    require(witness in 1L..0xffffffffL && ids.all { it in 1L..0xffffffffL })
    val sequence = mutableMapOf<Long, Long>()
    fun observe(targets: List<Long>): Map<Long, ImapFlags> {
        active()
        val result = exactFlags((targets + witness).distinct(), sequence)
        check(witness in result)
        active()
        return result
    }
    try {
        val first = observe(ids)
        val missing = ids.filterNot(first::containsKey)
        val both = if (missing.isEmpty()) first else first + observe(missing)
        return both.filterKeys { it in ids }
    } catch (failure: Exception) {
        // Never pool a possibly half-consumed stream. JavaMail's folder handler cleans
        // up on BYE under messageCacheLock; do not hold the protocol monitor here.
        disconnect()
        notifyResponseHandlers(arrayOf(Response.byeResponse(IllegalStateException("Incomplete UID check"))))
        throw failure
    }
}

internal fun IMAPFolder.reconcileFlags(
    ids: List<Long>, witness: Long, validity: Long, active: () -> Unit
): Map<Long, ImapFlags> = synchronized(this) {
    fun selected() {
        // getUIDNotSticky calls checkOpened without isOpen's implicit, permissive NOOP.
        // A closed folder must not fall back to doCommand's unselected store connection.
        check(!getUIDNotSticky() && uidValidity == validity)
    }
    selected()
    val result = doCommand { protocol ->
        protocol.reconcileFlags(ids, witness) { selected(); active() }
    }
    selected()
    @Suppress("UNCHECKED_CAST")
    (result as Map<Long, ImapFlags>)
}
