package app.shixin.mail

import com.sun.mail.imap.IMAPFolder
import java.util.concurrent.ConcurrentHashMap
import javax.mail.AuthenticationFailedException
import javax.mail.Folder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal const val NEW_IMAP_FIRST_SYNC_RETRY = "已保存邮箱，邮件暂时未能同步，请下拉刷新重试"
internal const val NEW_IMAP_FIRST_SYNC_BUSY = "已保存邮箱，邮件正在同步，请稍后下拉刷新重试"

private const val NEW_IMAP_BODY_CONCURRENCY = 2
private const val NEW_IMAP_BACKGROUND_RECHECK_MS = 750L

internal enum class NewImapBodyNeed { NEEDED, SKIP, STOP }
internal enum class NewImapBodySave { SAVED, SKIP, STOP }

// Pure policy boundary for the background body stage. Implementations must only
// return NEEDED/SAVED after validating the latest published identity, generation,
// UIDVALIDITY, settings and source key under the cache's short lock.
internal interface NewImapBodyCache {
    fun check(expected: AccountIdentity, validity: Long, settings: AccountSettings, mail: Letter): NewImapBodyNeed
    fun save(expected: AccountIdentity, validity: Long, settings: AccountSettings, base: Letter, body: MailBody): NewImapBodySave
}

internal interface NewImapBodySession : AutoCloseable {
    fun fetch(mail: Letter): MailBody?
    override fun close() {}
}

internal class NewImapBodyFiller(
    private val expected: AccountIdentity,
    private val validity: Long,
    private val settings: AccountSettings,
    private val cache: NewImapBodyCache,
    private val session: NewImapBodySession,
    private val isActive: () -> Boolean
) {
    data class Result(val saved: Int, val skipped: Int, val stopped: Boolean, val failed: Boolean)

    fun run(candidates: List<Letter>): Result {
        var saved = 0
        var skipped = 0
        for (mail in candidates) {
            if (!isActive()) return Result(saved, skipped, stopped = true, failed = false)
            when (cache.check(expected, validity, settings, mail)) {
                NewImapBodyNeed.STOP -> return Result(saved, skipped, stopped = true, failed = false)
                NewImapBodyNeed.SKIP -> {
                    skipped++
                    continue
                }
                NewImapBodyNeed.NEEDED -> Unit
            }
            if (!isActive()) return Result(saved, skipped, stopped = true, failed = false)
            val body = try {
                session.fetch(mail)
            } catch (e: CancellationException) {
                return Result(saved, skipped, stopped = true, failed = false)
            } catch (e: Exception) {
                return if (!isActive()) Result(saved, skipped, stopped = true, failed = false)
                else Result(saved, skipped, stopped = true, failed = true)
            }
            if (!isActive()) return Result(saved, skipped, stopped = true, failed = false)
            if (body == null || (body.plain.isBlank() && !hasRenderableMailHtml(body.html))) {
                skipped++
                continue
            }
            when (cache.save(expected, validity, settings, mail, body)) {
                NewImapBodySave.STOP -> return Result(saved, skipped, stopped = true, failed = false)
                NewImapBodySave.SKIP -> skipped++
                NewImapBodySave.SAVED -> saved++
            }
        }
        return Result(saved, skipped, stopped = false, failed = false)
    }
}

private class NewImapPublished(val address: String, val secret: String, val settings: AccountSettings)

private sealed interface NewImapAccountState {
    data object Gone : NewImapAccountState
    data object Incomplete : NewImapAccountState
    data class Ready(val published: NewImapPublished) : NewImapAccountState
}

private sealed interface NewImapListOutcome {
    data object Silent : NewImapListOutcome
    data class Retry(val message: String) : NewImapListOutcome
    data class Listed(val validity: Long, val settings: AccountSettings, val missing: List<Letter>) : NewImapListOutcome
}

private fun readNewImapAccount(cache: Cache, expected: AccountIdentity): NewImapAccountState {
    if (expected.oauth || expected.user.isBlank()) return NewImapAccountState.Gone
    return cache.withLock {
        val meta = cache.info()
        if (!isPublishedAccount(meta)) return@withLock NewImapAccountState.Gone
        val ident = accountIdentity(meta) ?: return@withLock NewImapAccountState.Gone
        if (ident != expected) return@withLock NewImapAccountState.Gone
        val secret = meta.optString("key")
        if (secret.isBlank()) return@withLock NewImapAccountState.Incomplete
        NewImapAccountState.Ready(NewImapPublished(expected.user, secret, AccountSettings.from(meta, expected.user, false)))
    }
}

// First sync publishes the envelope page through receive(eager=false) + Cache.commit,
// then releases the owner lock before the separate background body stage starts.
internal suspend fun newImapFirstSync(accounts: Accounts, slot: Int, expected: AccountIdentity, limit: Int): String =
    withContext(Dispatchers.IO) {
        if (slot < 0 || limit <= 0 || expected.oauth || expected.user.isBlank()) return@withContext ""
        val cache = accounts.db(slot)
        when (readNewImapAccount(cache, expected)) {
            NewImapAccountState.Gone -> return@withContext ""
            NewImapAccountState.Incomplete -> return@withContext NEW_IMAP_FIRST_SYNC_RETRY
            is NewImapAccountState.Ready -> Unit
        }
        val owner = fingerprint(slot.toString(), expected.user.lowercase())
        val context = currentCoroutineContext()
        val cancelled = { !context.isActive }
        val outcome: NewImapListOutcome = try {
            when (val run = MailSyncCoordinator.run(owner, SyncPolicy.WAIT, waitMs = 5_000L) {
                when (val latest = readNewImapAccount(cache, expected)) {
                    NewImapAccountState.Gone -> NewImapListOutcome.Silent
                    NewImapAccountState.Incomplete -> NewImapListOutcome.Retry(NEW_IMAP_FIRST_SYNC_RETRY)
                    is NewImapAccountState.Ready -> {
                        val published = latest.published
                        MailRouting.put(published.address, published.settings)
                        receive(
                            cache, published.address, published.secret, limit, false, false,
                            expected = expected, cancelled = cancelled
                        )
                        cache.withLock {
                            val meta = cache.info()
                            if (!isPublishedAccount(meta) || accountIdentity(meta) != expected) {
                                NewImapListOutcome.Silent
                            } else {
                                val validity = meta.optLong("v")
                                if (validity <= 0L) {
                                    NewImapListOutcome.Retry(NEW_IMAP_FIRST_SYNC_RETRY)
                                } else {
                                    val cfg = AccountSettings.from(meta, expected.user, false)
                                    val missing = if (cfg.autoCache) {
                                        // Cache.list is newest UID first. A cached row still counts
                                        // toward this page; never backfill from older pages.
                                        cache.list().take(limit).filter { !cache.hasBody(it) }
                                    } else emptyList()
                                    NewImapListOutcome.Listed(validity, cfg, missing)
                                }
                            }
                        }
                    }
                }
            }) {
                is SyncRun.Completed -> run.value
                SyncRun.Skipped -> NewImapListOutcome.Retry(NEW_IMAP_FIRST_SYNC_BUSY)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountChanged) {
            NewImapListOutcome.Silent
        } catch (e: AuthenticationFailedException) {
            NewImapListOutcome.Retry(NEW_IMAP_FIRST_SYNC_RETRY)
        } catch (e: Exception) {
            NewImapListOutcome.Retry(NEW_IMAP_FIRST_SYNC_RETRY)
        }
        when (outcome) {
            NewImapListOutcome.Silent -> ""
            is NewImapListOutcome.Retry -> outcome.message
            is NewImapListOutcome.Listed -> {
                if (!context.isActive) throw CancellationException("cancelled")
                if (outcome.settings.autoCache && outcome.missing.isNotEmpty()) {
                    NewImapBackground.start(slot, expected, cache, outcome.validity, outcome.missing)
                }
                ""
            }
        }
    }

private class NewImapBackgroundPlan(val address: String, val secret: String, val settings: AccountSettings)

private fun readNewImapBackgroundPlan(cache: Cache, expected: AccountIdentity, validity: Long): NewImapBackgroundPlan? {
    if (validity <= 0L || expected.oauth || expected.user.isBlank()) return null
    return cache.withLock {
        val meta = cache.info()
        if (!isPublishedAccount(meta)) return@withLock null
        if (accountIdentity(meta) != expected) return@withLock null
        if (meta.optLong("v") != validity) return@withLock null
        val cfg = AccountSettings.from(meta, expected.user, false)
        if (!cfg.autoCache) return@withLock null
        val secret = meta.optString("key")
        if (secret.isBlank()) return@withLock null
        NewImapBackgroundPlan(expected.user, secret, cfg)
    }
}

private fun backgroundStillEligible(cache: Cache, expected: AccountIdentity, validity: Long, plan: NewImapBackgroundPlan): Boolean =
    cache.withLock {
        val meta = cache.info()
        if (!isPublishedAccount(meta)) return@withLock false
        if (accountIdentity(meta) != expected) return@withLock false
        if (meta.optLong("v") != validity || validity <= 0L) return@withLock false
        if (meta.optString("key") != plan.secret) return@withLock false
        val latest = AccountSettings.from(meta, expected.user, false)
        latest.autoCache && latest == plan.settings
    }

private class CacheNewImapBodyCache(
    private val cache: Cache,
    private val expected: AccountIdentity,
    private val plan: NewImapBackgroundPlan,
    private val validity: Long
) : NewImapBodyCache {
    override fun check(expected: AccountIdentity, validity: Long, settings: AccountSettings, mail: Letter): NewImapBodyNeed =
        cache.withLock {
            if (expected != this.expected || validity != this.validity || settings != plan.settings) return@withLock NewImapBodyNeed.STOP
            if (!backgroundStillEligible(cache, this.expected, this.validity, plan)) return@withLock NewImapBodyNeed.STOP
            val current = cache.find(mail.uid) ?: return@withLock NewImapBodyNeed.SKIP
            if (!current.sameSource(mail) || current.sourceKey() != mail.sourceKey()) return@withLock NewImapBodyNeed.SKIP
            if (cache.hasBody(current)) return@withLock NewImapBodyNeed.SKIP
            NewImapBodyNeed.NEEDED
        }

    override fun save(expected: AccountIdentity, validity: Long, settings: AccountSettings, base: Letter, body: MailBody): NewImapBodySave =
        cache.withLock {
            if (expected != this.expected || validity != this.validity || settings != plan.settings) return@withLock NewImapBodySave.STOP
            if (!backgroundStillEligible(cache, this.expected, this.validity, plan)) return@withLock NewImapBodySave.STOP
            val current = cache.find(base.uid) ?: return@withLock NewImapBodySave.SKIP
            if (!current.sameSource(base) || current.sourceKey() != base.sourceKey()) return@withLock NewImapBodySave.SKIP
            if (cache.hasBody(current)) return@withLock NewImapBodySave.SKIP
            try {
                cache.saveBody(this.expected, current, body, false)
            } catch (e: AccountChanged) {
                return@withLock NewImapBodySave.STOP
            }
            NewImapBodySave.SAVED
        }
}

private object NewImapBackground {
    private val scheduler = NewImapBodyScheduler()

    fun start(slot: Int, expected: AccountIdentity, cache: Cache, validity: Long, candidates: List<Letter>) {
        try {
            val plan = readNewImapBackgroundPlan(cache, expected, validity) ?: return
            scheduler.start(
                slot, expected, validity, plan.settings, candidates,
                CacheNewImapBodyCache(cache, expected, plan, validity),
                withCacheLock = { block -> cache.withLock(block) },
                backgroundStillEligible = { backgroundStillEligible(cache, expected, validity, plan) },
                open = { session -> openNewImapBodySession(plan, validity, session) }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Registration is optional; the envelope page is already committed.
        }
    }
}

internal class NewImapBodyScheduler(private val timeoutMs: Long = 120_000L) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Int, Job>()
    private val permits = Semaphore(NEW_IMAP_BODY_CONCURRENCY)

    fun start(
        slot: Int, expected: AccountIdentity, validity: Long, settings: AccountSettings,
        candidates: List<Letter>, cache: NewImapBodyCache,
        withCacheLock: (() -> Unit) -> Unit,
        backgroundStillEligible: () -> Boolean,
        open: (ImapVerifySession) -> NewImapBodySession
    ): Job {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                runNewImapBodyFill(expected, validity, settings, candidates, cache, backgroundStillEligible, open)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the committed envelope list; the next refresh can retry.
            }
        }
        // Registration and slot reuse share the cache lock. A delayed old plan
        // must never replace (and cancel) a job for the new generation.
        var previous: Job? = null
        var registered = false
        try {
            withCacheLock {
                if (backgroundStillEligible()) {
                    previous = jobs.put(slot, job)
                    registered = true
                }
            }
        } finally {
            if (!registered) job.cancel()
        }
        if (!registered) return job
        previous?.cancel()
        job.invokeOnCompletion { jobs.remove(slot, job) }
        job.start()
        return job
    }

    private suspend fun runNewImapBodyFill(
        expected: AccountIdentity, validity: Long, settings: AccountSettings,
        candidates: List<Letter>, cache: NewImapBodyCache,
        backgroundStillEligible: () -> Boolean,
        open: (ImapVerifySession) -> NewImapBodySession
    ): Unit = coroutineScope {
        val self = currentCoroutineContext()
        val selfJob = checkNotNull(self[Job])
        val session = ImapVerifySession { close -> ImapVerifyRuntime.shared.closeAsync(close) }
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try {
                while (true) {
                    delay(NEW_IMAP_BACKGROUND_RECHECK_MS)
                    if (!backgroundStillEligible()) {
                        session.cancel()
                        selfJob.cancel()
                        break
                    }
                }
            } finally {
                session.cancel()
            }
        }
        try {
            permits.withPermit {
                if (!backgroundStillEligible()) return@withPermit
                if (candidates.none { cache.check(expected, validity, settings, it) == NewImapBodyNeed.NEEDED }) {
                    return@withPermit
                }
                // JavaMail writes can block despite coroutine cancellation. The
                // socket deadline must not depend on the worker or cache watcher.
                val deadline = ImapVerifyRuntime.shared.schedule(timeoutMs) {
                    selfJob.cancel()
                    session.cancel()
                }
                try {
                    withContext<Unit>(Dispatchers.IO) {
                        open(session).use { bodySession ->
                            NewImapBodyFiller(expected, validity, settings, cache, bodySession) { self.isActive }
                                .run(candidates)
                        }
                    }
                } finally {
                    deadline.cancel(false)
                    session.cancel()
                }
            }
        } finally {
            watcher.cancel()
            session.cancel()
        }
    }
}

// The tracking session owns the store and sockets until the batch ends.
private fun openNewImapBodySession(
    plan: NewImapBackgroundPlan, validity: Long, session: ImapVerifySession
): NewImapBodySession = withMailStore(plan.address, plan.secret, plan.settings, session) { store ->
    session.ensureActive()
    val folder = store.getFolder(plan.settings.imapPrefix + "INBOX") as IMAPFolder
    folder.open(Folder.READ_ONLY)
    session.ensureActive()
    if (folder.uidValidity != validity) throw AccountChanged()
    object : NewImapBodySession {
        override fun fetch(mail: Letter): MailBody? {
            if (folder.uidValidity != validity) throw AccountChanged()
            val message = folder.getMessageByUID(mail.uid) ?: return null
            if (folder.uidValidity != validity) throw AccountChanged()
            if (folder.getUID(message) != mail.uid) return null
            val body = imapFolderBody(message)
            if (folder.uidValidity != validity) throw AccountChanged()
            return body
        }
    }
}
