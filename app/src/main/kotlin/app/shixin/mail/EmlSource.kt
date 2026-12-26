package app.shixin.mail

import android.content.Context
import com.sun.mail.imap.IMAPMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Properties
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import javax.mail.FetchProfile
import javax.mail.Folder
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.MimeMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject

/** Snapshot read from Cache under its own short-lived lock; never hold a lock across network I/O. */
private data class EmlSnapshot(
    val user: String,
    val oauth: Boolean,
    val gen: String,
    val key: String,
    val gid: String,
    val validity: Long,
    val mailMatches: Boolean
)

private fun Cache.readEmlSnapshot(account: Account, mail: Letter): EmlSnapshot = withLock {
    val meta: JSONObject = info()
    EmlSnapshot(
        user = meta.optString("user"),
        oauth = meta.optBoolean("oauth"),
        gen = meta.optString("gen"),
        key = if (account.oauth) "" else meta.optString("key"),
        gid = meta.optJSONObject("ids")?.optString(mail.uid.toString()).orEmpty(),
        validity = meta.optLong("v", -1L),
        mailMatches = matches(mail)
    )
}

private fun Cache.checkEmlSource(account: Account, mail: Letter, expected: EmlSourceIdentity) {
    val snap = readEmlSnapshot(account, mail)
    if (!emlSourceIdentityMatches(
            expected, snap.user, snap.oauth, snap.gen, slot,
            snap.gid, snap.validity, snap.mailMatches
        )
    ) {
        throw EmlInvalidSourceException()
    }
}

private fun buildInitialEmlIdentity(account: Account, mail: Letter, snap: EmlSnapshot): EmlSourceIdentity {
    if (mail.slot != account.slot || mail.uid !in 1L..0xffffffffL || account.address.isBlank()) {
        throw EmlInvalidSourceException()
    }
    if (!snap.mailMatches ||
        !account.address.equals(snap.user, true) || account.oauth != snap.oauth ||
        account.generation != snap.gen
    ) {
        throw EmlInvalidSourceException()
    }
    return if (account.oauth) {
        if (snap.gid.isBlank() || snap.gid == "." || snap.gid == "..") throw EmlInvalidSourceException()
        EmlSourceIdentity(account.slot, snap.user, true, snap.gen, mail.uid, gid = snap.gid)
    } else {
        if (snap.validity !in 1L..0xffffffffL || snap.key.isBlank()) throw EmlInvalidSourceException()
        EmlSourceIdentity(account.slot, snap.user, false, snap.gen, mail.uid, key = snap.key, validity = snap.validity)
    }
}

private fun subjectFromHeaderBlock(headerOnly: ByteArray): String? = runCatching {
    MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(headerOnly)).subject
}.getOrNull()

private fun headerSeparatorEnd(bytes: ByteArray): Int? {
    val limit = minOf(bytes.size, EML_MAX_HEADER_BYTES)
    var i = 0
    while (i < limit) {
        if (i + 3 < limit && bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte() &&
            bytes[i + 2] == '\r'.code.toByte() && bytes[i + 3] == '\n'.code.toByte()
        ) return i + 4
        if (i + 1 < limit && bytes[i] == '\n'.code.toByte() && bytes[i + 1] == '\n'.code.toByte()) return i + 2
        i++
    }
    return null
}

internal suspend fun fetchOriginalEmlTo(
    context: Context,
    stores: Accounts,
    account: Account,
    mail: Letter,
    output: OutputStream,
    onSubject: (String?) -> Unit
): Long {
    val cache = stores.db(account.slot)
    val callerJob = currentCoroutineContext().job
    val initial = buildInitialEmlIdentity(account, mail, cache.readEmlSnapshot(account, mail))
    try {
        return if (initial.oauth) {
            fetchGmailOriginal(context, account, mail, initial, cache, output, onSubject)
        } else {
            fetchImapOriginal(account, mail, initial, cache, output, onSubject)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: EmlException) {
        if (!callerJob.isActive) throw CancellationException()
        throw e
    } catch (e: NeedsConsent) {
        if (!callerJob.isActive) throw CancellationException()
        throw EmlAuthException(e)
    } catch (e: GmailNotFound) {
        throw EmlInvalidSourceException(e)
    } catch (e: GmailRateLimited) {
        throw EmlNetworkException(e)
    } catch (e: AccountChanged) {
        throw EmlInvalidSourceException(e)
    } catch (e: javax.mail.AuthenticationFailedException) {
        throw EmlAuthException(e)
    } catch (e: javax.mail.FolderClosedException) {
        throw EmlNetworkException(e)
    } catch (e: javax.mail.StoreClosedException) {
        throw EmlNetworkException(e)
    } catch (e: com.sun.mail.iap.BadCommandException) {
        throw EmlUnsupportedException(e)
    } catch (e: com.sun.mail.iap.CommandFailedException) {
        throw EmlUnsupportedException(e)
    } catch (e: com.sun.mail.iap.ProtocolException) {
        throw EmlNetworkException(e)
    } catch (e: javax.mail.MessagingException) {
        throw EmlNetworkException(e)
    } catch (e: java.net.SocketTimeoutException) {
        throw EmlNetworkException(e)
    } catch (e: java.io.IOException) {
        throw EmlNetworkException(e)
    }
}

private suspend fun ioEnsureActive() {
    currentCoroutineContext().ensureActive()
    if (Thread.currentThread().isInterrupted) throw CancellationException()
}

/** Result of the metadata-only probe: bytes plus whether the value is a provider estimate. */
internal data class EmlSizeReading(val bytes: Long, val approx: Boolean)

/**
 * Reads only the message size: IMAP `RFC822.SIZE` or Gmail `sizeEstimate` (marked approximate).
 *
 * Deliberately separate from [fetchOriginalEmlTo]: no `format=raw`, no `getMimeStream()`, no
 * output stream, no file and no share. It reuses the same source-identity validation so a stale
 * cache row cannot probe the wrong message.
 */
internal suspend fun queryOriginalEmlSize(
    context: Context,
    stores: Accounts,
    account: Account,
    mail: Letter
): EmlSizeReading {
    val cache = stores.db(account.slot)
    val callerJob = currentCoroutineContext().job
    val initial = buildInitialEmlIdentity(account, mail, cache.readEmlSnapshot(account, mail))
    try {
        return if (initial.oauth) {
            val api = try {
                verifiedGoogle(context.applicationContext, account)
            } catch (e: NeedsConsent) {
                throw EmlAuthException(e)
            } catch (e: java.io.IOException) {
                throw EmlNetworkException(e)
            }
            ioEnsureActive()
            cache.checkEmlSource(account, mail, initial)
            val bytes = api.sizeEstimate(initial.gid)
            ioEnsureActive()
            cache.checkEmlSource(account, mail, initial)
            EmlSizeReading(bytes, approx = true)
        } else {
            queryImapSize(account, mail, initial, cache)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: EmlException) {
        if (!callerJob.isActive) throw CancellationException()
        throw e
    } catch (e: NeedsConsent) {
        if (!callerJob.isActive) throw CancellationException()
        throw EmlAuthException(e)
    } catch (e: GmailNotFound) {
        throw EmlInvalidSourceException(e)
    } catch (e: GmailRateLimited) {
        throw EmlNetworkException(e)
    } catch (e: AccountChanged) {
        throw EmlInvalidSourceException(e)
    } catch (e: javax.mail.AuthenticationFailedException) {
        throw EmlAuthException(e)
    } catch (e: javax.mail.FolderClosedException) {
        throw EmlNetworkException(e)
    } catch (e: javax.mail.StoreClosedException) {
        throw EmlNetworkException(e)
    } catch (e: com.sun.mail.iap.ProtocolException) {
        throw EmlNetworkException(e)
    } catch (e: javax.mail.MessagingException) {
        throw EmlNetworkException(e)
    } catch (e: java.net.SocketTimeoutException) {
        throw EmlNetworkException(e)
    } catch (e: java.io.IOException) {
        throw EmlNetworkException(e)
    }
}

private suspend fun queryImapSize(
    account: Account,
    mail: Letter,
    expected: EmlSourceIdentity,
    cache: Cache
): EmlSizeReading {
    val meta = cache.info()
    if (!account.address.equals(meta.optString("user"), true) || meta.optBoolean("oauth")) {
        throw EmlInvalidSourceException()
    }
    val explicitCfg: AccountSettings = AccountSettings.from(meta, account.address, false)
    val ioContext = currentCoroutineContext()
    val size: Long = runInterruptible(Dispatchers.IO) {
        withInbox(account.address, expected.key, Folder.READ_ONLY, explicitCfg) { folder ->
            val isCancelled = { !ioContext.isActive || Thread.currentThread().isInterrupted }
            if (isCancelled()) throw CancellationException()
            val validity = folder.uidValidity
            if (validity !in 1L..0xffffffffL || validity != expected.validity ||
                folder.mode != Folder.READ_ONLY
            ) {
                throw EmlInvalidSourceException()
            }
            val found = folder.getMessageByUID(expected.uid) ?: throw EmlInvalidSourceException()
            val imapMsg = found as? IMAPMessage ?: throw EmlInvalidSourceException()
            if (folder.getUID(imapMsg) != expected.uid) throw EmlInvalidSourceException()
            // SIZE only: the body is never fetched, peeked or streamed here.
            folder.fetch(
                arrayOf(imapMsg),
                FetchProfile().apply {
                    add(FetchProfile.Item.SIZE)
                    add(UIDFolder.FetchProfileItem.UID)
                }
            )
            val rfcSize = imapMsg.sizeLong
            if (rfcSize <= 0L) throw EmlCorruptException()
            if (isCancelled()) throw CancellationException()
            rfcSize
        }
    }
    ioEnsureActive()
    cache.checkEmlSource(account, mail, expected)
    return EmlSizeReading(size, approx = false)
}

private suspend fun fetchGmailOriginal(
    context: Context,
    account: Account,
    mail: Letter,
    expected: EmlSourceIdentity,
    cache: Cache,
    output: OutputStream,
    onSubject: (String?) -> Unit
): Long {
    val api = try {
        verifiedGoogle(context.applicationContext, account)
    } catch (e: NeedsConsent) {
        throw EmlAuthException(e)
    } catch (e: java.io.IOException) {
        throw EmlNetworkException(e)
    }
    ioEnsureActive()
    cache.checkEmlSource(account, mail, expected)
    val ioJob = currentCoroutineContext().job
    val bytes = api.rawMessage(expected.gid, EML_MAX_BYTES) {
        !ioJob.isActive || Thread.currentThread().isInterrupted
    }
    ioEnsureActive()
    cache.checkEmlSource(account, mail, expected)
    validateEmlBytes(bytes)
    val sep = headerSeparatorEnd(bytes) ?: throw EmlCorruptException()
    onSubject(subjectFromHeaderBlock(bytes.copyOfRange(0, sep)))
    val safeOutput = StorageWriteOutputStream(output)
    safeOutput.write(bytes)
    safeOutput.flush()
    return bytes.size.toLong()
}

private class StorageWriteOutputStream(private val delegate: OutputStream) : OutputStream() {
    override fun write(b: Int) {
        try {
            delegate.write(b)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: java.io.IOException) {
            throw EmlStorageException(e)
        }
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        try {
            delegate.write(b, off, len)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: java.io.IOException) {
            throw EmlStorageException(e)
        }
    }

    override fun flush() {
        try {
            delegate.flush()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: java.io.IOException) {
            throw EmlStorageException(e)
        }
    }
}

internal suspend fun fetchImapOriginal(
    account: Account,
    mail: Letter,
    expected: EmlSourceIdentity,
    cache: Cache,
    output: OutputStream,
    onSubject: (String?) -> Unit
): Long {
    val meta = cache.info()
    if (!account.address.equals(meta.optString("user"), true) || meta.optBoolean("oauth")) {
        throw EmlInvalidSourceException()
    }
    val explicitCfg: AccountSettings = AccountSettings.from(meta, account.address, false)
    val ioContext = currentCoroutineContext()
    val safeOutput = StorageWriteOutputStream(output)
    val out: Long = runInterruptible(Dispatchers.IO) {
        withInbox(account.address, expected.key, Folder.READ_ONLY, explicitCfg) { folder ->
            val isCancelled = { !ioContext.isActive || Thread.currentThread().isInterrupted }
            if (isCancelled()) throw CancellationException()
            val validity = folder.uidValidity
            if (validity !in 1L..0xffffffffL || validity != expected.validity ||
                folder.mode != Folder.READ_ONLY || folder.getUIDNotSticky()
            ) {
                throw EmlInvalidSourceException()
            }
            val isRev1 = folder.doCommand { it.isREV1 } as? Boolean ?: false
            if (!isEmlPeekAllowed(isRev1)) throw EmlUnsupportedException()

            val found = folder.getMessageByUID(expected.uid) ?: throw EmlInvalidSourceException()
            val imapMsg = found as? IMAPMessage ?: throw EmlInvalidSourceException()
            if (folder.getUID(imapMsg) != expected.uid) throw EmlInvalidSourceException()
            imapMsg.setPeek(true)
            if (!imapMsg.peek) throw EmlUnsupportedException()

            folder.fetch(
                arrayOf(imapMsg),
                FetchProfile().apply {
                    add(FetchProfile.Item.SIZE)
                    add(UIDFolder.FetchProfileItem.UID)
                }
            )
            val rfcSize = imapMsg.sizeLong
            verifyImapSizeAndStream(rfcSize, minOf(rfcSize, EML_MAX_BYTES))
            if (isCancelled()) throw CancellationException()
            if (folder.uidValidity != expected.validity || folder.getUID(imapMsg) != expected.uid) {
                throw EmlInvalidSourceException()
            }

            val headerOnly: ByteArray
            val total: Long
            imapMsg.getMimeStream().use { raw ->
                val capOut = HeaderCapturingCounter(safeOutput)
                val copied = copyEmlStream(raw, capOut, minOf(EML_MAX_BYTES, rfcSize + 1L)) { isCancelled() }
                total = copied
                headerOnly = capOut.headerOnly()
            }
            if (isCancelled()) throw CancellationException()
            if (folder.uidValidity != expected.validity || folder.getUIDNotSticky() ||
                folder.getUID(imapMsg) != expected.uid || imapMsg.isExpunged
            ) {
                throw EmlInvalidSourceException()
            }
            // Exact RFC822.SIZE match rejects any silent truncation or unexpected extra data.
            verifyImapSizeAndStream(rfcSize, total)
            safeOutput.flush()
            onSubject(subjectFromHeaderBlock(headerOnly))
            total
        }
    }
    ioEnsureActive()
    cache.checkEmlSource(account, mail, expected)
    return out
}

private class HeaderCapturingCounter(private val delegate: OutputStream) : OutputStream() {
    private val capture = ByteArrayOutputStream(minOf(65536, EML_MAX_HEADER_BYTES))
    override fun write(b: Int) {
        delegate.write(b)
        if (capture.size() < EML_MAX_HEADER_BYTES) capture.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
        val remaining = EML_MAX_HEADER_BYTES - capture.size()
        if (remaining > 0) capture.write(b, off, minOf(len, remaining))
    }

    override fun flush() = delegate.flush()

    fun headerOnly(): ByteArray {
        val bytes = capture.toByteArray()
        val sep = headerSeparatorEnd(bytes) ?: throw EmlCorruptException()
        val header = bytes.copyOfRange(0, sep)
        validateEmlBytes(header)
        return header
    }
}
