package app.shixin.mail

import com.sun.mail.imap.IMAPFolder
import com.sun.mail.util.DecodingException
import java.io.IOException
import java.io.UnsupportedEncodingException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.mail.Folder
import javax.mail.FolderClosedException
import javax.mail.StoreClosedException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val BODY_TIMEOUT_MS = 25_000L
private const val BODY_RECHECK_MS = 750L
private const val MAX_CONSECUTIVE_DISCONNECTS = 2
private const val MAX_DISCONNECTS = 4

// Only the cache and IMAP transport are replaced in JVM tests. Selection,
// publication guards, timeout, cancellation and renewal all run production code.
internal interface ImapBodyStore {
    fun <T> withLock(action: () -> T): T
    fun info(): JSONObject
    fun find(uid: Long): Letter?
    fun hasBody(mail: Letter): Boolean
    fun save(expected: AccountIdentity, current: Letter, body: MailBody)
}

private class CachedImapBodies(private val cache: Cache) : ImapBodyStore {
    override fun <T> withLock(action: () -> T): T = cache.withLock(action)
    override fun info(): JSONObject = cache.info()
    override fun find(uid: Long): Letter? = cache.find(uid)
    override fun hasBody(mail: Letter): Boolean = cache.hasBody(mail)
    override fun save(expected: AccountIdentity, current: Letter, body: MailBody) =
        cache.saveBody(expected, current, body, false)
}

internal fun interface ImapBodyReader {
    fun fetch(mail: Letter): MailBody?
}

internal fun submitImapBodies(
    cache: Cache, expected: AccountIdentity, validity: Long, source: String,
    settings: AccountSettings, secret: String, rows: List<Letter>
) {
    ImapBodyPlan(cache.slot, expected, validity, source, settings, secret)
        .register(CachedImapBodies(cache), rows)
}

// Never enqueue JavaMail messages, hydrated rows, a receive closure or an Activity.
private data class Candidate(val uid: Long, val sourceKey: String)

internal class ImapBodyPlan(
    private val slot: Int, val expected: AccountIdentity, val validity: Long,
    private val source: String, val settings: AccountSettings, val secret: String
) {
    val owner by lazy { fingerprint(slot.toString(), expected.user.lowercase()) }

    fun eligible(meta: JSONObject): Boolean {
        if (expected.oauth || validity !in 1L..0xffffffffL || secret.isBlank()) return false
        if (!isPublishedAccount(meta) || accountIdentity(meta) != expected) return false
        if (meta.optLong("v") != validity || meta.optString("key") != secret) return false
        val latest = AccountSettings.from(meta, expected.user, false)
        return latest.autoCache && latest == settings && imapCoverageSource(meta) == source &&
            ImapInboxCoverage.fromJson(meta.optJSONObject(IMAP_COVERAGE_KEY), validity, source) != null
    }

    fun register(
        store: ImapBodyStore, rows: List<Letter>, timeoutMs: Long = BODY_TIMEOUT_MS,
        open: (ImapVerifySession) -> ImapBodyReader = { openImapReader(this, it) },
        submit: (Int, String, BodyWork) -> Unit = { id, owner, work -> BodyPrefetch.submit(id, owner, work) }
    ) {
        try {
            store.withLock {
                if (!eligible(store.info())) return@withLock
                // These are exactly the envelopes just committed under this same
                // slot lock. No second decryption or scan of older pages here.
                val candidates = rows.asReversed().mapNotNull { mail ->
                    if (mail.slot != slot || mail.uid !in 1L..0xffffffffL || store.hasBody(mail)) null
                    else Candidate(mail.uid, mail.sourceKey())
                }
                if (candidates.isEmpty()) return@withLock
                val config = fingerprint(secret, settings.encode(false, expected.user).toString())
                // Fingerprint the page, not just the missing subset. Foreground
                // saves must not split one page into several independent jobs.
                val key = fingerprint("imap", owner, expected.gen, source, validity.toString(), config,
                    rows.joinToString(":") { it.sourceKey() })
                submit(slot, owner, ImapBodyWork(key, this, store, candidates, timeoutMs, open))
            }
        } catch (_: Exception) {
            // Optional work must not fail or roll back a committed coverage page.
        }
    }
}

private class ImapBodyWork(
    override val key: String, private val plan: ImapBodyPlan, private val store: ImapBodyStore,
    candidates: List<Candidate>, private val timeoutMs: Long,
    private val open: (ImapVerifySession) -> ImapBodyReader,
    private var consecutive: Int = 0, private var disconnects: Int = 0
) : BodyWork {
    private val remaining = ArrayDeque(candidates)
    @Volatile private var stopped = false
    @Volatile private var tracked: ImapVerifySession? = null
    private var reader: ImapBodyReader? = null

    override fun cancel() {
        stopped = true
        val _ = tracked?.cancel()
    }

    // Foreground refresh may submit a fresh copy of this exact page, which
    // takes precedence over renewed(). Remember only its interrupted UID, not
    // the work, cache, config or connection. Same-slot runs are serialized.
    private companion object {
        val interrupted = LinkedHashMap<String, Long>()
    }

    // Called only after run returns. Don't keep retrying a broken message or
    // reset the connection budget when resuming an interrupted page.
    override fun renewed(): BodyWork =
        ImapBodyWork(key, plan, store, remaining.toList(), timeoutMs, open, consecutive, disconnects)

    private fun eligible(): Boolean = store.withLock { plan.eligible(store.info()) }

    // Caller holds the short slot lock. Don't invalidate an owner operation's
    // strict reconciliation snapshot if a new sync started after this page.
    private fun current(candidate: Candidate): Letter? {
        if (MailSyncCoordinator.isRunning(plan.owner)) throw CancellationException()
        if (!plan.eligible(store.info())) throw AccountChanged()
        val row = store.find(candidate.uid) ?: return null
        if (row.uid != candidate.uid || row.sourceKey() != candidate.sourceKey ||
            row.body != null || row.html != null || store.hasBody(row)) return null
        return row
    }

    override fun run(active: () -> Boolean) {
        fun live() = !stopped && active() && !Thread.currentThread().isInterrupted
        if (!live() || remaining.isEmpty() || !eligible()) return
        val last = synchronized(interrupted) { interrupted.remove(key) }
        if (last != null) {
            val index = remaining.indexOfFirst { it.uid == last }
            if (index >= 0) repeat(index + 1) { remaining.addLast(remaining.removeFirst()) }
        }
        // A cache read can itself block. It must never run on the deadline timer.
        val watcher = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                delay(BODY_RECHECK_MS)
                if (!active() || !runCatching { eligible() }.getOrDefault(false)) {
                    this@ImapBodyWork.cancel()
                    break
                }
            }
        }
        try {
            while (live() && remaining.isNotEmpty() && consecutive < MAX_CONSECUTIVE_DISCONNECTS &&
                disconnects < MAX_DISCONNECTS) {
                val candidate = remaining.first()
                val base = store.withLock { current(candidate) }
                if (base != null && live()) {
                    val body = fetch(candidate, base, ::live)
                    if (body != null && live()) store.withLock {
                        val row = current(candidate) ?: return@withLock
                        if (row.sameSource(base) && live()) store.save(plan.expected, row, body)
                    }
                }
                if (!live()) break
                val _ = remaining.removeFirst()
            }
        } catch (_: AccountChanged) {
            remaining.clear()
        } catch (_: CancellationException) {
            // No further reads or writes on this pass.
        } finally {
            watcher.cancel()
            closeConnection()
            if (!live() && remaining.isNotEmpty()) synchronized(interrupted) {
                interrupted[key] = remaining.first().uid
                if (interrupted.size > 32) {
                    val _ = interrupted.remove(interrupted.keys.first())
                }
            }
        }
    }

    private fun closeConnection() {
        val _ = tracked?.cancel()
        tracked = null
        reader = null
    }

    private fun fetch(candidate: Candidate, base: Letter, live: () -> Boolean): MailBody? {
        val session = tracked ?: ImapVerifySession().also { tracked = it }
        if (!live()) return null // Covers cancel racing publication of a new session.
        val done = AtomicBoolean()
        val start = System.nanoTime()
        val deadline = ImapVerifyRuntime.shared.schedule(timeoutMs) {
            // A late timer for UID n must not close the reused socket for UID n+1.
            if (done.compareAndSet(false, true)) {
                val _ = session.timeout()
            }
        }
        val result: Result<MailBody?> = try {
            val connection = reader ?: open(session).also { reader = it }
            session.ensureActive()
            // Opening a socket may have taken seconds. Re-read before the first fetch.
            val match = store.withLock { current(candidate)?.sameSource(base) == true }
            session.ensureActive()
            Result.success(if (match && live()) connection.fetch(base)?.takeIf {
                it.plain.isNotBlank() || hasRenderableMailHtml(it.html)
            } else null)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            val _ = deadline.cancel(false)
        }
        val expired = !done.compareAndSet(false, true) ||
            System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        if (!live()) return null
        val failure = result.exceptionOrNull()
        if (failure is AccountChanged) throw failure
        val kind = failure?.let(::classifyImapVerifyError)
        when {
            // Closing TLS sockets may itself surface as SSLException. A deadline
            // must quarantine only this connection, not abort the page.
            expired -> Unit
            kind == ImapVerifyError.AUTH || kind == ImapVerifyError.CONFIG || kind == ImapVerifyError.TLS ->
                throw AccountChanged()
            failure is CancellationException -> throw failure
            failure is InterruptedException -> {
                Thread.currentThread().interrupt()
                throw CancellationException()
            }
            failure is ImapVerifyCancelled -> throw CancellationException()
            failure == null -> {
                consecutive = 0
                return result.getOrNull()
            }
            reader != null && kind != ImapVerifyError.NETWORK && kind != ImapVerifyError.TIMEOUT &&
                generateSequence(failure) { it.cause }.take(10).none {
                    it is FolderClosedException || it is StoreClosedException ||
                        (it is IOException && it !is DecodingException && it !is UnsupportedEncodingException)
                } -> {
                // Message removed, bad MIME etc. Keep a healthy connection.
                consecutive = 0
                return null
            }
        }
        // Never retry the same UID here. Reconnect lazily on the next missing row.
        closeConnection()
        consecutive++
        disconnects++
        return null
    }
}

private fun openImapReader(plan: ImapBodyPlan, session: ImapVerifySession): ImapBodyReader =
    withMailStore(plan.expected.user, plan.secret, plan.settings, session) { store ->
        session.ensureActive()
        val folder = store.getFolder(plan.settings.imapPrefix + "INBOX") as IMAPFolder
        folder.open(Folder.READ_ONLY)
        fun checkSelection() {
            session.ensureActive()
            try {
                if (folder.getUIDNotSticky() || folder.uidValidity != plan.validity) throw AccountChanged()
            } catch (_: IllegalStateException) {
                // JavaMail can report a closed folder this way after a BYE,
                // including when multipart fallback swallowed the first error.
                throw FolderClosedException(folder)
            }
        }
        checkSelection()
        ImapBodyReader { mail ->
            checkSelection()
            val message = folder.getMessageByUID(mail.uid) ?: return@ImapBodyReader null
            checkSelection()
            if (folder.getUID(message) != mail.uid || !message.imapEnvelope(mail.uid, mail.slot).sameSource(mail)) {
                return@ImapBodyReader null
            }
            checkSelection()
            val body = imapFolderBody(message)
            checkSelection()
            if (folder.getUID(message) == mail.uid) body else null
        }
    }
