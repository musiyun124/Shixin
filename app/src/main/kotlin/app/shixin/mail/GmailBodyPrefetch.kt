package app.shixin.mail

import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val GMAIL_BODY_MS = 25_000L
private const val RETRY_PAGE = "bodyPage"

// Only two small immutable identifiers and a hash of the sameSource fields per mail.
// Never enqueue hydrated rows, receive scopes, tokens, or the entire account id map.
private data class GmailCandidate(val uid: Long, val gid: String, val stamp: String)

// Optional hint INSIDE the encrypted coverage checkpoint (not part of cursor semantics).
// It lasts just one more commit, even if an old page or backdated history entry isn't
// in the next first-page calibration. Never infer recency from Gmail's local sequence.
internal fun rememberGmailPage(checkpoint: JSONObject, rows: List<Letter>, ids: JSONObject) {
    try {
        val hints = JSONObject()
        for (row in rows.take(100)) {
            val uid = row.uid.toString()
            val _ = hints.put(uid, fingerprint(requireGmailMessageId(ids.opt(uid)), row.sourceKey()))
        }
        if (hints.length() > 0) { val _ = checkpoint.put(RETRY_PAGE, hints) }
    } catch (_: Exception) { /* Optional, never fail a cursor commit. */ }
}

internal interface GmailBodyStore {
    val slot: Int
    val version: Long
    fun <T> locked(block: () -> T): T
    fun info(): JSONObject
    fun find(uid: Long): Letter?
    fun hasBody(mail: Letter): Boolean
    fun save(expected: AccountIdentity, row: Letter, body: MailBody)
    fun authorize(user: String, io: GmailBodyIo): GoogleMail
}

private class CachedGmailBodies(private val db: Cache) : GmailBodyStore {
    override val slot get() = db.slot
    override val version get() = MailDataBus.version.value
    override fun <T> locked(block: () -> T) = db.withLock(block)
    override fun info() = db.info()
    override fun find(uid: Long) = db.find(uid)
    override fun hasBody(mail: Letter) = db.hasBody(mail)
    override fun save(expected: AccountIdentity, row: Letter, body: MailBody) = db.saveBody(expected, row, body, mark = false)
    override fun authorize(user: String, io: GmailBodyIo) = GoogleMail.authorized(db.appContext, user, io)
}

private fun enabled(meta: JSONObject, expected: AccountIdentity): Boolean =
    expected.oauth && !meta.has("key") && isPublishedAccount(meta) && accountIdentity(meta) == expected &&
        AccountSettings.from(meta, expected.user, true).autoCache

internal fun submitGmailBodies(cache: Cache, expected: AccountIdentity, rows: List<Letter>, ids: JSONObject, previous: JSONObject?) {
    registerGmailBodies(CachedGmailBodies(cache), expected, rows, ids, previous)
}

internal fun registerGmailBodies(
    store: GmailBodyStore, expected: AccountIdentity, rows: List<Letter>, ids: JSONObject, previous: JSONObject?,
    timeoutMs: Long = GMAIL_BODY_MS,
    submit: (Int, String, BodyWork) -> Unit = { slot, owner, work -> BodyPrefetch.submit(slot, owner, work) }
) {
    try {
        val candidates = store.locked {
            val meta = store.info()
            if (!enabled(meta, expected)) return@locked emptyList<GmailCandidate>()
            val mapping = meta.getJSONObject("ids")
            val result = linkedMapOf<Long, GmailCandidate>()
            // Freshly committed envelopes need no additional index decryptions here.
            val page = rows.take(100)
            val known = page.mapTo(mutableSetOf()) { it.uid }
            for (row in page) {
                if (row.slot != store.slot || row.uid !in 1L..0xffffffffL || store.hasBody(row)) continue
                val uid = row.uid.toString()
                val gid = requireGmailMessageId(ids.opt(uid))
                if (mapping.opt(uid) == gid) result[row.uid] = GmailCandidate(row.uid, gid, fingerprint(gid, row.sourceKey()))
            }
            val hints = previous?.optJSONObject(RETRY_PAGE)
            if (hints != null) for (key in hints.keys().asSequence().take(100)) {
                val uid = key.toLongOrNull() ?: continue
                if (uid !in 1L..0xffffffffL || key != uid.toString() || uid in known) continue
                val gid = ids.opt(key) as? String ?: continue
                // Defer source verification and any decryption to the worker.
                val stamp = hints.opt(key) as? String ?: continue
                if (stamp.length == 43 && mapping.opt(key) == gid) result[uid] = GmailCandidate(uid, gid, stamp)
            }
            result.values.toList()
        }
        if (candidates.isEmpty()) return
        val owner = fingerprint(store.slot.toString(), expected.user.lowercase())
        // JSONObject iteration order is unspecified; the same page of hints must dedupe.
        val page = candidates.sortedBy { it.uid }.joinToString(":") { fingerprint(it.uid.toString(), it.gid, it.stamp) }
        val key = fingerprint("gmail", owner, expected.gen, page)
        submit(store.slot, owner, GmailBodyWork(key, owner, store, expected, candidates, timeoutMs))
    } catch (_: Exception) { /* Optional work cannot change receive/publication success. */ }
}

// One independent deadline covers a complete messages.get and ALL nested CID requests.
// The timer never takes a DB lock or calls potentially blocking disconnect() itself.
internal class GmailBodyIo(timeoutMs: Long, private val active: () -> Boolean) : AutoCloseable {
    private val start = System.nanoTime()
    private val budget = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
    @Volatile private var stopped = false
    @Volatile private var expired = false
    @Volatile private var connection: HttpsURLConnection? = null
    private var terminal: Exception? = null
    private val alarm = timer.schedule(Runnable {
        expired = true
        abort()
    }, timeoutMs, TimeUnit.MILLISECONDS)

    private fun abort() {
        val current = connection ?: return
        val _ = CoroutineScope(Dispatchers.IO).launch {
            try { current.disconnect() } catch (_: Exception) { }
        }
    }

    fun cancel() {
        stopped = true
        abort()
    }

    override fun close() {
        val _ = alarm.cancel(false)
        connection = null
    }

    fun check() {
        terminal?.let { throw it }
        if (stopped || !active() || Thread.currentThread().isInterrupted) throw CancellationException()
        if (expired || System.nanoTime() - start >= budget) throw SocketTimeoutException("Gmail body deadline")
    }

    fun attach(c: HttpsURLConnection) {
        connection = c
        check()
        val millis = TimeUnit.NANOSECONDS.toMillis(budget - (System.nanoTime() - start)).coerceAtLeast(1L)
        c.connectTimeout = minOf(millis, 12_000L).toInt()
        c.readTimeout = minOf(millis, 15_000L).toInt()
        check()
    }

    fun detach(c: HttpsURLConnection) {
        if (connection === c) connection = null
    }

    // MIME parsing tolerates missing images and can swallow exceptions. Latch auth,
    // quota and server failures so no later part or row defeats the stop policy.
    fun status(code: Int) {
        terminal = when (code) {
            401, 403 -> NeedsConsent()
            429 -> GmailRateLimited()
            in 500..599 -> java.io.IOException("Gmail unavailable")
            else -> null
        }
        check()
    }

    private companion object {
        val timer = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "gmail-body-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}

private class GmailBodyWork(
    override val key: String, private val owner: String, private val store: GmailBodyStore,
    private val expected: AccountIdentity, candidates: List<GmailCandidate>, private val timeoutMs: Long,
    private var failures: Int = 0, private var consecutive: Int = 0
) : BodyWork {
    private val remaining = ArrayDeque(candidates)
    @Volatile private var stopped = false
    @Volatile private var currentIo: GmailBodyIo? = null
    @Volatile private var fetching: GmailCandidate? = null

    override fun cancel() {
        stopped = true
        currentIo?.cancel()
    }

    override fun renewed(): BodyWork = GmailBodyWork(key, owner, store, expected, remaining.toList(), timeoutMs, failures, consecutive)

    // Caller holds the shared slot lock (including across the final save). Never
    // acquire the owner lock here. An owner taking strict removal snapshots either
    // started already, or cannot take its first snapshot until our write completes.
    private fun missing(candidate: GmailCandidate, meta: JSONObject = store.info()): Letter? {
        if (MailSyncCoordinator.isRunning(owner)) throw CancellationException() // preempted pages can be renewed
        if (!enabled(meta, expected)) throw AccountChanged()
        if (meta.optJSONObject("ids")?.opt(candidate.uid.toString()) != candidate.gid) return null
        val row = store.find(candidate.uid) ?: return null
        if (row.slot != store.slot || row.uid != candidate.uid || row.body != null || row.html != null || store.hasBody(row)) return null
        return row.takeIf { fingerprint(candidate.gid, it.sourceKey()) == candidate.stamp }
    }

    private fun <T> timed(live: () -> Boolean, operation: (GmailBodyIo) -> T): T {
        val io = GmailBodyIo(timeoutMs, live)
        currentIo = io
        try {
            io.check()
            return operation(io).also { io.check() }
        } catch (failure: Exception) {
            // disconnect() may surface as IOException rather than cancellation.
            // Do not spend a retry or clear a page interrupted during authorization.
            io.check()
            throw failure
        } finally {
            io.close()
            currentIo = null
        }
    }

    override fun run(active: () -> Boolean) {
        fun live() = !stopped && active() && !Thread.currentThread().isInterrupted
        if (!live() || remaining.isEmpty()) return
        // A settings change, replacement, removal or reader write bumps the bus.
        // Only decrypt on a change; a blocked DB read must not delay the IO deadline.
        val version = store.version
        val watcher = CoroutineScope(Dispatchers.IO).launch {
            var observed = version
            while (isActive) {
                delay(350L)
                val next = store.version
                val target = fetching
                if (!live() || (next != observed && target != null && !runCatching {
                    store.locked { missing(target) != null }
                }.getOrDefault(false) && fetching === target)) {
                    this@GmailBodyWork.cancel()
                    break
                }
                observed = next
            }
        }
        // Re-read the (potentially large) encrypted id map only when the bus changes
        // or on the final write. A retry page of already cached rows needs one read.
        var seen = Long.MIN_VALUE
        var metadata: JSONObject? = null
        fun lookup(candidate: GmailCandidate): Letter? = store.locked {
            val versionNow = store.version
            if (seen != versionNow) {
                metadata = store.info()
                seen = versionNow
            }
            missing(candidate, checkNotNull(metadata))
        }
        try {
            // The bearer lives solely in this stack frame; renewal reacquires and
            // rechecks profile. A page that is already hydrated never authorizes.
            var client: GoogleMail? = null
            while (live() && remaining.isNotEmpty() && consecutive < 2 && failures < 4) {
                val candidate = remaining.first()
                fetching = candidate
                val base = lookup(candidate)
                if (base != null && live()) {
                    val api = client ?: timed(::live) { io ->
                        val opened = store.authorize(expected.user, io)
                        io.check()
                        opened.verifyBodyProfile(expected.user, io)
                        opened
                    }.also { client = it }
                    try {
                        if (lookup(candidate)?.sameSource(base) == true && live()) {
                            val body = timed(::live) { io -> api.prefetchBody(candidate.gid, base, io) }
                            fetching = null // Our own save will bump the bus.
                            consecutive = 0
                            if (body != null && live()) store.locked {
                                val latest = missing(candidate) ?: return@locked
                                if (latest.sameSource(base) && live()) store.save(expected, latest, body)
                            }
                        }
                    } catch (e: NeedsConsent) { throw e }
                    catch (e: GmailRateLimited) { throw e }
                    catch (e: AccountChanged) { throw e }
                    catch (e: CancellationException) { throw e }
                    catch (e: InterruptedException) { throw e }
                    catch (_: java.io.IOException) { failures++; consecutive++ }
                    catch (_: Exception) { consecutive = 0 } // 404, oversize or malformed message
                }
                if (!live()) break
                val _ = remaining.removeFirst()
            }
        } catch (_: CancellationException) {
            // The scheduler decides whether a foreground interruption needs renewal.
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
            remaining.clear() // no reauthorization loop on auth, quota, DB or profile failure
        } finally {
            watcher.cancel()
            if (!live() && remaining.isNotEmpty()) remaining.addLast(remaining.removeFirst())
        }
    }
}
