package app.shixin.mail

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPSSLStore
import com.sun.mail.imap.IMAPStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Folder
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.URLName
import javax.mail.internet.InternetAddress
import javax.net.ssl.SSLException

private const val ALERT_PREFS = "sample"
internal const val CHANNEL_MAIL = "new_mail"
internal const val CHANNEL_WATCH = "mail_watch"
private const val WATCH_NOTIFICATION_ID = 0x5101
private const val WATCH_JOB_BASE = 0x6000
private const val WATCH_JOB_LIMIT = 0x1000
private const val EXTRA_OPEN_SLOT = "open_slot"
private const val TAG = "ShixinWatch"

internal fun canPostNotifications(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private class AlertAccount(
    val slot: Int,
    val address: String,
    val oauth: Boolean,
    val cfg: AccountSettings,
    val secret: String,
    val identity: AccountIdentity
) {
    val owner: String get() = fingerprint(slot.toString(), address.lowercase())
    val syncMode: SyncMode get() = SyncMode.of(cfg.syncMode)
}

private fun AlertAccount.stillCurrent(ctx: Context): Boolean {
    val meta = MailAlertRuntime.cache(ctx, slot).info()
    if (!isPublishedAccount(meta) || accountIdentity(meta) != identity) return false
    val latest = AccountSettings.from(meta, address, oauth)
    return latest.syncMode == cfg.syncMode && latest.notifyNewMail == cfg.notifyNewMail &&
        latest.autoCache == cfg.autoCache && (oauth || (meta.optString("key") == secret &&
        latest.imapHost == cfg.imapHost && latest.imapPort == cfg.imapPort &&
        latest.imapSecurity == cfg.imapSecurity && latest.imapPrefix == cfg.imapPrefix))
}

private fun AlertAccount.fence(
    ctx: Context,
    generation: MailWatchGeneration? = null,
    active: () -> Unit = {}
): ImapWatchFence {
    val cache = MailAlertRuntime.cache(ctx, slot)
    return ImapWatchFence(generation, { block -> cache.withLock(block) }) {
        if (Thread.currentThread().isInterrupted) throw CancellationException("Mail sync interrupted")
        active()
        if (!stillCurrent(ctx)) throw AccountChanged()
    }
}

private fun accLog(acc: AlertAccount): String = "slot=${acc.slot} owner=${acc.owner.take(12)}"

private fun commitCursor(editor: android.content.SharedPreferences.Editor) {
    if (!editor.commit()) throw IllegalStateException("cursor commit failed")
}

private fun fenceCancelled(fence: ImapWatchFence): () -> Boolean = {
    if (Thread.currentThread().isInterrupted) true
    else {
        fence.check()
        false
    }
}

internal fun gmailAuthErrorKind(statusCode: Int): SyncErrorKind? = when (statusCode) {
    CommonStatusCodes.NETWORK_ERROR,
    CommonStatusCodes.TIMEOUT -> SyncErrorKind.NETWORK
    CommonStatusCodes.SIGN_IN_REQUIRED,
    CommonStatusCodes.RESOLUTION_REQUIRED -> SyncErrorKind.CONSENT
    else -> null
}

private fun classifySyncError(e: Throwable): SyncErrorKind {
    var cur: Throwable? = e
    var depth = 0
    while (cur != null && depth < 6) {
        when (cur) {
            is GmailRateLimited -> return SyncErrorKind.RATE_LIMIT
            is NeedsConsent -> return SyncErrorKind.CONSENT
            is AuthenticationFailedException -> return SyncErrorKind.AUTH
            is ApiException -> gmailAuthErrorKind(cur.statusCode)?.let { return it }
            is java.util.concurrent.TimeoutException -> return SyncErrorKind.NETWORK
            is UnknownHostException,
            is ConnectException,
            is SocketTimeoutException,
            is SocketException,
            is NoRouteToHostException,
            is SSLException,
            is java.io.InterruptedIOException -> return SyncErrorKind.NETWORK
        }
        cur = cur.cause
        depth += 1
    }
    return SyncErrorKind.OTHER
}

internal fun syncFailureLabel(e: Throwable): String =
    syncErrorLabel(classifySyncError(e), e.javaClass.simpleName)

private object MailAlertRuntime {
    private data class OpenHandle(val store: IMAPStore, val folder: IMAPFolder)
    private val caches = ConcurrentHashMap<Int, Cache>()
    private val open = MailWatchRegistry<OpenHandle>()

    fun cache(ctx: Context, slot: Int): Cache =
        caches.computeIfAbsent(slot) { Cache(ctx.applicationContext, it) }

    fun register(generation: MailWatchGeneration, address: String, store: IMAPStore, folder: IMAPFolder): Boolean =
        open.register(generation, address, OpenHandle(store, folder))

    // Only remove the registration if it still belongs to this exact connection.
    fun unregister(address: String, store: IMAPStore, folder: IMAPFolder): Boolean =
        open.unregister(address) { it.store === store && it.folder === folder }

    fun isRegistered(address: String): Boolean = open.isRegistered(address)

    fun closeOpen(generation: MailWatchGeneration) {
        val handles = open.sealOwned(generation)
        if (handles.isEmpty()) return
        // Network close is outside the registry lock and off the caller thread.
        Thread({
            for (handle in handles) {
                val _ = runCatching { handle.folder.close(false) }
                val _ = runCatching { handle.store.close() }
            }
        }, "shixin-mail-close").start()
    }
}

private fun alertAccount(ctx: Context, slot: Int): AlertAccount? {
    val app = ctx.applicationContext
    val meta = runCatching { MailAlertRuntime.cache(app, slot).info() }.getOrNull() ?: return null
    if (!isPublishedAccount(meta)) return null
    val identity = accountIdentity(meta) ?: return null
    val address = identity.user
    val oauth = identity.oauth
    val cfg = AccountSettings.from(meta, address, oauth)
    return AlertAccount(slot, address, oauth, cfg, if (oauth) "" else meta.optString("key"), identity)
}

private fun alertAccounts(ctx: Context): List<AlertAccount> {
    val app = ctx.applicationContext
    val ids = app.databaseList().mapNotNull {
        Regex("mail-([0-9]+)\\.db").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull()
    }
    return (listOf(0) + ids).distinct().sorted().mapNotNull { alertAccount(app, it) }
}

internal fun ensureAlertChannels(ctx: Context) {
    val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
    nm.createNotificationChannel(NotificationChannel(CHANNEL_WATCH, "邮件实时监测", NotificationManager.IMPORTANCE_LOW).apply {
        description = "实时监测新邮件时显示的常驻通知"
        setShowBadge(false)
    })
    nm.createNotificationChannel(NotificationChannel(CHANNEL_MAIL, "新邮件", NotificationManager.IMPORTANCE_HIGH).apply {
        description = "收到新邮件时提醒"
    })
}

internal fun currentNotificationAccess(ctx: Context): NotificationAccess {
    ensureAlertChannels(ctx)
    val nm = ctx.getSystemService(NotificationManager::class.java)
    val appEnabled = runCatching { nm?.areNotificationsEnabled() ?: false }.getOrDefault(false)
    val importance = runCatching { nm?.getNotificationChannel(CHANNEL_MAIL)?.importance }.getOrNull()
    return notificationAccess(canPostNotifications(ctx), appEnabled, importance)
}

internal fun notificationDisabledAccountCount(ctx: Context): Int =
    runCatching { alertAccounts(ctx).count { !it.cfg.notifyNewMail } }.getOrDefault(0)

internal fun clearAlertAccountState(ctx: Context, owner: String) {
    val app = ctx.applicationContext
    val cleared = app.getSharedPreferences(ALERT_PREFS, Context.MODE_PRIVATE).edit()
        .remove("alertImapValidity_" + owner)
        .remove("alertImapUid_" + owner)
        .remove("alertGmailHistory_" + owner)
        .commit()
    if (!cleared) throw AlertStorageException("alert cursor clear failed")
    MailSyncStatusStore.get(app).clear(owner)
}

internal fun suppressAccountPendingAlerts(ctx: Context, owner: String) {
    val app = ctx.applicationContext
    val queue = MailQueueStore.get(app)
    suppressAllPending(queue, owner)
    MailSyncStatusStore.get(app).setPendingCount(owner, 0)
}

private fun openAppIntent(ctx: Context, slot: Int?): Intent =
    Intent(ctx, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (slot != null) putExtra(EXTRA_OPEN_SLOT, slot)
    }

private fun notifyNewMail(
    ctx: Context,
    acc: AlertAccount,
    mail: AlertMail,
    replaceExisting: Boolean = false
): NotifyResult {
    val access = currentNotificationAccess(ctx)
    if (access == NotificationAccess.PERMISSION_DENIED ||
        access == NotificationAccess.APP_DISABLED ||
        access == NotificationAccess.CHANNEL_DISABLED) return NotifyResult.SUPPRESSED
    val nm = ctx.getSystemService(NotificationManager::class.java) ?: return NotifyResult.SUPPRESSED
    val tag = notificationIdentity(acc.owner, mail.id)
    val id = tag.hashCode()
    if (!replaceExisting) {
        val active = runCatching { nm.activeNotifications }.getOrNull().orEmpty()
        if (active.any { it.tag == tag && it.id == id }) return NotifyResult.ALREADY_ACTIVE
    }
    val big = if (mail.snippet.isBlank()) mail.subject else mail.subject + "\n" + mail.snippet
    val pi = PendingIntent.getActivity(ctx, id, openAppIntent(ctx, acc.slot),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val notification = Notification.Builder(ctx, CHANNEL_MAIL)
        .setSmallIcon(R.drawable.ic_stat_mail)
        .setContentTitle(mail.from)
        .setContentText(mail.subject)
        .setStyle(Notification.BigTextStyle().bigText(big).setBigContentTitle(mail.from))
        .setWhen(if (mail.time > 0L) mail.time else System.currentTimeMillis())
        .setShowWhen(true)
        .setAutoCancel(true)
        .setCategory(Notification.CATEGORY_EMAIL)
        .setGroup("shixin_mail")
        .setContentIntent(pi)
        .build()
    return try {
        nm.notify(tag, id, notification)
        NotifyResult.SENT
    } catch (e: CancellationException) {
        throw e
    } catch (e: SecurityException) {
        NotifyResult.SUPPRESSED
    } catch (e: Exception) {
        NotifyResult.FAILED
    }
}

private fun watchNotification(ctx: Context): Notification {
    val pi = PendingIntent.getActivity(ctx, WATCH_NOTIFICATION_ID, openAppIntent(ctx, null),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(ctx, CHANNEL_WATCH)
        .setSmallIcon(R.drawable.ic_stat_mail)
        .setContentTitle("拾信")
        .setContentText("正在实时监测新邮件")
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setCategory(Notification.CATEGORY_SERVICE)
        .setContentIntent(pi)
        .build()
}

internal fun openBackgroundSettings(ctx: Context) {
    val app = ctx.applicationContext
    val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { app.startActivity(request) }.onFailure {
        val _ = runCatching {
            app.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private fun alertPrefs(ctx: Context) =
    ctx.applicationContext.getSharedPreferences(ALERT_PREFS, Context.MODE_PRIVATE)

private fun pageLimit(ctx: Context): Int =
    alertPrefs(ctx).getInt("count", 50).coerceIn(1, 100)

private data class CheckOutcome(val ok: Boolean, val failureReason: String = "")

private fun suppressEntries(queue: MailQueueStore, owner: String, entries: List<PendingAlert>) {
    for (entry in entries) {
        if (!queue.markNotifiedAndRemovePending(owner, entry.id, true)) {
            throw AlertStorageException("alert terminal persist failed")
        }
    }
    if (!queue.clearSummary(owner)) throw AlertStorageException("alert summary clear failed")
}

private fun suppressAllPending(queue: MailQueueStore, owner: String) {
    suppressEntries(queue, owner, queue.pending(owner))
}

private fun drainPending(ctx: Context, acc: AlertAccount, api: GoogleMail?, fence: ImapWatchFence) {
    val app = ctx.applicationContext
    val queue = MailQueueStore.get(app)
    val statusStore = MailSyncStatusStore.get(app)
    val owner = acc.owner
    val drainer = AlertDrainer(
        queue = AlertOwnerQueue(queue, owner),
        fence = fence,
        fetchMetadata = api?.let { it::alertMessage },
        post = { mail, replace -> notifyNewMail(ctx, acc, mail, replace) },
        summaryMail = { count ->
            val from = acc.address.substringAfter('@', "").ifBlank { "拾信" }
            AlertMail(from, summaryText(count), "", System.currentTimeMillis(), "summary")
        },
        recordFailure = { kind, attempts -> statusStore.recordAlertFailure(owner, kind, attempts) }
    )
    fence.check()
    val enabled = acc.cfg.notifyNewMail && when (currentNotificationAccess(ctx)) {
        NotificationAccess.PERMISSION_DENIED, NotificationAccess.APP_DISABLED,
        NotificationAccess.CHANNEL_DISABLED -> false
        else -> true
    }
    fun refreshCount() = fence.write { statusStore.setPendingCount(owner, queue.pendingCount(owner)) }
    val failure = alertFailure { drainer.drain(enabled) }
    val countFailure = alertFailure { refreshCount() }
    if (failure != null) {
        if (countFailure != null && countFailure !== failure) failure.addSuppressed(countFailure)
        throw failure
    }
    if (countFailure != null) throw countFailure
}

private fun runSync(
    ctx: Context,
    acc: AlertAccount,
    fence: ImapWatchFence,
    block: () -> CheckOutcome
): CheckOutcome {
    val statusStore = MailSyncStatusStore.get(ctx.applicationContext)
    // A sealed generation cannot clean up UI flags. Record an attempt, not a lingering
    // foreground syncing flag. Both success and failure are validated after blocking IO.
    fence.write { statusStore.beginSync(acc.owner, acc.cfg.syncMode, background = true) }
    val outcome = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountChanged) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "sync failed ${accLog(acc)}: ${e.javaClass.simpleName}")
        CheckOutcome(false, syncFailureLabel(e))
    }
    fence.write {
        if (outcome.ok) statusStore.markSuccess(acc.owner)
        else statusStore.markFailure(acc.owner, outcome.failureReason)
    }
    return outcome
}

private inline fun <T> optionalAlertField(read: () -> T): T? {
    var value: T? = null
    val _ = alertFailure { value = read() }
    return value
}

private object MailAlertEngine {
    private fun syncImapCache(ctx: Context, acc: AlertAccount, cancelled: () -> Boolean) {
        val cache = MailAlertRuntime.cache(ctx.applicationContext, acc.slot)
        receive(cache, acc.address, acc.secret, pageLimit(ctx), false, acc.cfg.autoCache,
            expected = acc.identity, cancelled = cancelled)
    }

    private fun syncGmailCache(
        ctx: Context,
        acc: AlertAccount,
        api: GoogleMail,
        cancelled: () -> Boolean
    ) {
        val cache = MailAlertRuntime.cache(ctx.applicationContext, acc.slot)
        api.sync(cache, acc.address, pageLimit(ctx), false, acc.cfg.autoCache, 0, false,
            expected = acc.identity, cancelled = cancelled)
    }

    // One bounded catch-up receive for the realtime background loop. Status writes stay
    // inside activity/generation fences; no generation lock is held across the network call.
    // This internal catch-up deliberately does not set the UI syncing flag: completion and
    // failure update status through runInboxCatchupRound, so cancellation leaves no flag to
    // clean up after the generation fence has closed.
    fun catchUpCache(
        ctx: Context,
        acc: AlertAccount,
        isCancelled: () -> Boolean
    ) {
        val app = ctx.applicationContext
        if (isCancelled() || Thread.currentThread().isInterrupted)
            throw CancellationException("Inbox catchup cancelled")
        if (acc.oauth) {
            val api = GoogleMail.authorized(app, acc.address)
            if (isCancelled() || Thread.currentThread().isInterrupted)
                throw CancellationException("Inbox catchup cancelled")
            if (!acc.stillCurrent(ctx)) throw AccountChanged()
            syncGmailCache(ctx, acc, api, isCancelled)
        } else {
            if (acc.secret.isBlank())
                throw AuthenticationFailedException("missing password")
            syncImapCache(ctx, acc, isCancelled)
        }
        if (isCancelled() || Thread.currentThread().isInterrupted)
            throw CancellationException("Inbox catchup cancelled")
    }

    // Shared IMAP/Gmail order: receipt + pending rows, durable cache debt, cursor,
    // notification delivery, then one bounded normal receive. No cache/network work
    // between discovery and the drain can strand a notification behind a slow receive.
    private fun completeScan(
        ctx: Context,
        acc: AlertAccount,
        fence: ImapWatchFence,
        api: GoogleMail?,
        pending: List<PendingAlert>,
        discoveryKey: String,
        hasArrivals: Boolean,
        changed: Boolean,
        gmailDiscoveryAt: Long? = null,
        commit: () -> Unit
    ): CheckOutcome {
        val owner = acc.owner
        val status = MailSyncStatusStore.get(ctx.applicationContext)
        val queue = MailQueueStore.get(ctx.applicationContext)
        fun discover() {
            commitAlertDiscovery(fence, enqueue = {
                if (pending.isEmpty() || !acc.cfg.notifyNewMail) EnqueueResult(false, 0)
                else queue.enqueuePlanned(owner, pending, discoveryKey)
            }) { result ->
                if (changed) status.setCachePending(owner, true)
                commit()
                val discovered = if (acc.cfg.notifyNewMail) result.accepted > 0 || result.summarized > 0
                    else hasArrivals
                status.markNewMail(owner, discovered, gmailDiscoveryAt = gmailDiscoveryAt)
            }
        }
        fun refresh() {
            fence.check()
            val state = status.status(owner)
            val verify = !acc.oauth && imapVerifyDue(state.lastImapReceiveAt, System.currentTimeMillis())
            val cache = MailAlertRuntime.cache(ctx, acc.slot)
            val coverage = inboxCoveragePending(cache.info(), acc.identity)
            if (!inboxCacheSyncNeeded(state.cachePending, changed || verify, coverage)) return
            if (!state.cachePending) fence.write { status.setCachePending(owner, true) }
            val cancelled = fenceCancelled(fence)
            if (api == null) syncImapCache(ctx, acc, cancelled)
            else syncGmailCache(ctx, acc, api, cancelled)
            val remaining = inboxCoveragePending(cache.info(), acc.identity)
            fence.write { status.setCachePending(owner, remaining, imapReceived = !acc.oauth) }
        }
        runAlertRound(::discover, { drainPending(ctx, acc, api, fence) }, ::refresh)
        return CheckOutcome(true)
    }

    private fun scanImapLocked(
        ctx: Context,
        acc: AlertAccount,
        folder: IMAPFolder,
        fence: ImapWatchFence
    ): CheckOutcome {
        fence.check()
        val p = alertPrefs(ctx)
        val validityKey = "alertImapValidity_" + acc.owner
        val uidKey = "alertImapUid_" + acc.owner
        val boundary = folder.freshWatchBoundary(fence)
        val validity = boundary.validity
        val prevValidity = p.getLong(validityKey, 0L)
        val prevMarker = p.getLong(uidKey, 0L)
        val scan = boundary.scan(prevValidity, prevMarker)
        fun complete(pending: List<PendingAlert>, arrived: Boolean) = completeScan(
            ctx, acc, fence, null, pending, "imap:$validity:$prevMarker", arrived,
            changed = arrived || prevValidity != validity
        ) {
            if (prevValidity != validity || prevMarker != scan.marker) {
                commitCursor(p.edit().putLong(validityKey, validity).putLong(uidKey, scan.marker))
            }
        }
        if (!scan.notify) return complete(emptyList(), false)

        fence.check()
        // The long-range overload issues UID FETCH even when the folder has a UID table.
        // It is discovery only, never the source of the fresh boundary above.
        val messages = folder.getMessagesByUID(scan.startUid, scan.endUid).filterNotNull()
        val arrivals = imapArrivals(messages, acc.cfg.notifyNewMail) { msg ->
            fence.check()
            val uid = folder.getUID(msg)
            check(uid in scan.startUid..scan.endUid) { "Invalid IMAP arrival UID" }
            uid
        }
        val withUid = arrivals.forAlerts
        if (withUid.isNotEmpty()) {
            val profile = FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE)
                add(FetchProfile.Item.FLAGS)
                add(UIDFolder.FetchProfileItem.UID)
            }
            fence.check()
            val _ = alertFailure { folder.fetch(withUid.map { it.first }.toTypedArray(), profile) }
            fence.check()
        }
        val headUids = withUid.take(MAX_ALERTS_PER_SCAN).map { it.second }.toHashSet()
        val pending = ArrayList<PendingAlert>(withUid.size)
        for ((msg, uid) in withUid) {
            fence.check()
            val from = optionalAlertField {
                msg.from?.firstOrNull()?.let { (it as? InternetAddress)?.toUnicodeString() ?: it.toString() }
            }
            val subject = optionalAlertField { msg.subject }
            val time = optionalAlertField { msg.sentDate?.time } ?: 0L
            val key = imapAlertKey(validity, uid)
            val mail = if (uid in headUids) {
                fence.check()
                val body = optionalAlertField { imapFolderBody(msg) }
                alertMailWithBody(from, subject, body?.plain, body?.html, id = key).copy(time = time)
            } else {
                alertMailFromSnippet(from, subject, null, id = key).copy(time = time)
            }
            pending.add(pendingAlertFromMail(mail, order = uid, needsMetadata = false))
        }

        return complete(pending, arrivals.hasNewMail)
    }

    fun scanImap(
        ctx: Context,
        acc: AlertAccount,
        folder: IMAPFolder,
        policy: SyncPolicy,
        fence: ImapWatchFence
    ): CheckOutcome {
        val run = MailSyncCoordinator.run(acc.owner, policy) {
            runSync(ctx, acc, fence) { scanImapLocked(ctx, acc, folder, fence) }
        }
        return when (run) {
            is SyncRun.Completed -> run.value
            SyncRun.Skipped -> CheckOutcome(true)
        }
    }

    fun scanImapScheduled(ctx: Context, acc: AlertAccount, fence: ImapWatchFence): CheckOutcome {
        val run = MailSyncCoordinator.run(acc.owner, SyncPolicy.SKIP_IF_BUSY) {
            runSync(ctx, acc, fence) {
                if (acc.secret.isBlank()) {
                    CheckOutcome(false, syncErrorLabel(SyncErrorKind.AUTH))
                } else {
                    withInbox(acc.address, acc.secret, Folder.READ_ONLY, acc.cfg) { folder ->
                        scanImapLocked(ctx, acc, folder, fence)
                    }
                }
            }
        }
        return when (run) {
            is SyncRun.Completed -> run.value
            SyncRun.Skipped -> CheckOutcome(true)
        }
    }

    private fun checkGmailLocked(ctx: Context, acc: AlertAccount, fence: ImapWatchFence): CheckOutcome {
        fence.check()
        val app = ctx.applicationContext
        val p = alertPrefs(ctx)
        val historyKey = "alertGmailHistory_" + acc.owner
        val prev = p.getString(historyKey, null)
        val api = GoogleMail.authorized(app, acc.address)
        fence.check()
        val now = System.currentTimeMillis()
        val discovery = api.discoverNew(prev, acc.address)
        fence.check()
        val baseline = prev.isNullOrBlank() || discovery.baseline
        val pending = when {
            baseline -> emptyList()
            discovery.expired -> {
                val state = MailSyncStatusStore.get(app).status(acc.owner)
                val since = state.lastGmailDiscoveryAt.takeIf { it > 0L } ?: state.lastSuccessAt
                if (since <= 0L) emptyList() else api.recentInboxAlerts(since)
                    .sortedBy { it.time }.mapIndexed { index, mail ->
                        val gid = mail.id.ifBlank { "${mail.time}:$index" }
                        pendingAlertFromMail(mail.copy(id = gmailAlertKey(gid)), order = now + index)
                    }
            }
            else -> discovery.messageIds.mapIndexed { index, gid ->
                PendingAlert(gmailAlertKey(gid), "", "", "", 0L, now + index, needsMetadata = true)
            }
        }
        val key = if (discovery.expired) "gmail-expired:$prev" else "gmail:$prev"
        val changed = baseline || discovery.expired ||
            gmailCacheChanged(prev, discovery.historyId, pending.isNotEmpty())
        return completeScan(ctx, acc, fence, api, pending, key, pending.isNotEmpty(), changed, now) {
            if (discovery.historyId.isNotBlank() && discovery.historyId != prev) {
                commitCursor(p.edit().putString(historyKey, discovery.historyId))
            }
        }
    }

    fun checkGmail(
        ctx: Context,
        acc: AlertAccount,
        policy: SyncPolicy,
        fence: ImapWatchFence
    ): CheckOutcome {
        val run = MailSyncCoordinator.run(acc.owner, policy) {
            runSync(ctx, acc, fence) { checkGmailLocked(ctx, acc, fence) }
        }
        return when (run) {
            is SyncRun.Completed -> run.value
            SyncRun.Skipped -> CheckOutcome(true)
        }
    }
}

private fun imapWatcherStore(acc: AlertAccount): IMAPStore {
    val cfg = acc.cfg
    val host = cfg.imapHost.ifBlank {
        AccountSettings.defaults(acc.address).imapHost.ifBlank { error("unsupported") }
    }
    val ssl = cfg.imapSecurity == MailSecurity.SSL
    val prefix = if (ssl) "mail.imaps" else "mail.imap"
    val props = Properties().apply {
        setProperty("$prefix.ssl.checkserveridentity", "true")
        setProperty("$prefix.ssl.protocols", "TLSv1.3 TLSv1.2")
        setProperty("$prefix.connectiontimeout", "12000")
        setProperty("$prefix.timeout", "60000")
        setProperty("$prefix.writetimeout", "12000")
        setProperty("$prefix.peek", "true")
        setProperty("$prefix.ignorebodystructuresize", "true")
        if (!ssl) {
            setProperty("mail.imap.starttls.enable", "true")
            setProperty("mail.imap.starttls.required", "true")
        }
    }
    val store: IMAPStore = if (ssl) IMAPSSLStore(Session.getInstance(props), URLName("imaps", host, cfg.imapPort, null, null, null))
        else IMAPStore(Session.getInstance(props), URLName("imap", host, cfg.imapPort, null, null, null))
    store.connect(host, cfg.imapPort, acc.address, acc.secret)
    if (host.endsWith("163.com", true) && store.hasCapability("ID")) {
        store.id(mapOf("name" to "Shixin", "version" to "0.6.0", "vendor" to "Shixin", "os" to "Android"))
    }
    return store
}

private suspend fun imapWatchLoop(ctx: Context, acc: AlertAccount, generation: MailWatchGeneration) {
    val watchContext = currentCoroutineContext()
    val fence = acc.fence(ctx, generation) { watchContext.ensureActive() }
    val statusStore = MailSyncStatusStore.get(ctx.applicationContext)
    val backoff = longArrayOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L)
    var failures = 0
    try {
        while (currentCoroutineContext().isActive && !generation.isClosed) {
            if (!acc.stillCurrent(ctx)) return
            var store: IMAPStore? = null
            var folder: IMAPFolder? = null
            var failed = false
            try {
                if (acc.secret.isBlank()) {
                    val label = syncErrorLabel(SyncErrorKind.AUTH)
                    fence.write { statusStore.markFailure(acc.owner, label) }
                    Log.w(TAG, "IMAP watch failed ${accLog(acc)}: $label")
                    failed = true
                } else {
                    store = imapWatcherStore(acc)
                    currentCoroutineContext().ensureActive()
                    if (generation.isClosed) return
                    folder = store.getFolder(acc.cfg.imapPrefix + "INBOX") as IMAPFolder
                    folder.open(Folder.READ_ONLY)
                    currentCoroutineContext().ensureActive()
                    if (generation.isClosed || !acc.stillCurrent(ctx)) return
                    if (!MailAlertRuntime.register(generation, acc.address, store, folder)) return
                    currentCoroutineContext().ensureActive()
                    if (generation.isClosed) return
                    fence.write { statusStore.touchWatch(acc.owner) }
                    failures = 0
                    currentCoroutineContext().ensureActive()
                    if (generation.isClosed) return
                    val first = MailAlertEngine.scanImap(ctx, acc, folder, SyncPolicy.WAIT, fence)
                    currentCoroutineContext().ensureActive()
                    if (generation.isClosed) return
                    if (!first.ok) {
                        failed = true
                        Log.w(TAG, "IMAP scan failed ${accLog(acc)}: ${first.failureReason}")
                    } else {
                        fence.write { statusStore.touchWatch(acc.owner) }
                        if (store.hasCapability("IDLE")) {
                            // JavaMail swallows the 60s socket timeout inside idle(true), so on a
                            // quiet mailbox idle(true) may not return for a long time. Refresh the
                            // watch heartbeat independently so health never goes stale while connected.
                            val heartbeat = CoroutineScope(currentCoroutineContext()).launch(Dispatchers.Default) {
                                while (isActive && !generation.isClosed) {
                                    delay(30_000L)
                                    if (generation.isClosed) break
                                    try {
                                        val error = alertFailure { fence.write { statusStore.touchWatch(acc.owner) } }
                                        if (error != null) Log.w(TAG, "heartbeat failed: ${error.javaClass.simpleName}")
                                    } catch (_: AccountChanged) {
                                        return@launch
                                    }
                                }
                            }
                            try {
                                while (currentCoroutineContext().isActive && !generation.isClosed) {
                                    folder.idle(true)
                                    currentCoroutineContext().ensureActive()
                                    if (generation.isClosed) return
                                    if (!acc.stillCurrent(ctx)) return
                                    fence.write { statusStore.touchWatch(acc.owner) }
                                    val outcome = MailAlertEngine.scanImap(ctx, acc, folder, SyncPolicy.WAIT, fence)
                                    currentCoroutineContext().ensureActive()
                                    if (generation.isClosed) return
                                    if (!outcome.ok) {
                                        failed = true
                                        Log.w(TAG, "IMAP scan failed ${accLog(acc)}: ${outcome.failureReason}")
                                        break
                                    }
                                    fence.write { statusStore.touchWatch(acc.owner) }
                                    failures = 0
                                }
                            } finally {
                                heartbeat.cancel()
                            }
                        } else {
                            while (currentCoroutineContext().isActive && !generation.isClosed) {
                                delay(60_000)
                                currentCoroutineContext().ensureActive()
                                if (generation.isClosed) return
                                if (!acc.stillCurrent(ctx)) return
                                val outcome = MailAlertEngine.scanImap(ctx, acc, folder, SyncPolicy.WAIT, fence)
                                currentCoroutineContext().ensureActive()
                                if (generation.isClosed) return
                                if (!outcome.ok) {
                                    failed = true
                                    Log.w(TAG, "IMAP scan failed ${accLog(acc)}: ${outcome.failureReason}")
                                    break
                                }
                                fence.write { statusStore.touchWatch(acc.owner) }
                                failures = 0
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccountChanged) {
                return
            } catch (e: Exception) {
                if (generation.isClosed || !acc.stillCurrent(ctx)) return
                failed = true
                val label = syncFailureLabel(e)
                fence.write { statusStore.markFailure(acc.owner, label) }
                Log.w(TAG, "IMAP watch failed ${accLog(acc)}: ${e.javaClass.simpleName}")
            } finally {
                if (store != null && folder != null) {
                    MailAlertRuntime.unregister(acc.address, store, folder)
                }
                val _ = runCatching { folder?.close(false) }
                val _ = runCatching { store?.close() }
                if (acc.stillCurrent(ctx) && !MailAlertRuntime.isRegistered(acc.address)) {
                    fence.write { statusStore.setWatching(acc.owner, false) }
                }
            }
            if (!currentCoroutineContext().isActive || generation.isClosed) return
            if (failed) {
                val waitMs = backoff[failures.coerceAtMost(backoff.lastIndex)]
                failures += 1
                delay(waitMs)
            }
        }
    } finally {
        if (acc.stillCurrent(ctx) && !MailAlertRuntime.isRegistered(acc.address)) {
            fence.write { statusStore.setWatching(acc.owner, false) }
        }
    }
}

private suspend fun gmailWatchLoop(ctx: Context, acc: AlertAccount, generation: MailWatchGeneration) {
    val statusStore = MailSyncStatusStore.get(ctx.applicationContext)
    val watchContext = currentCoroutineContext()
    val fence = acc.fence(ctx, generation) { watchContext.ensureActive() }
    val backoff = longArrayOf(60_000L, 120_000L, 300_000L)
    var failures = 0
    try {
        while (currentCoroutineContext().isActive && !generation.isClosed) {
            if (!acc.stillCurrent(ctx)) return
            var waitMs = 60_000L
            try {
                val outcome = MailAlertEngine.checkGmail(ctx, acc, SyncPolicy.WAIT, fence)
                currentCoroutineContext().ensureActive()
                if (generation.isClosed) return
                if (outcome.ok) {
                    failures = 0
                    if (!acc.stillCurrent(ctx)) return
                    fence.write { statusStore.touchWatch(acc.owner) }
                    waitMs = 60_000L
                } else {
                    if (!acc.stillCurrent(ctx)) return
                    fence.write { statusStore.setWatching(acc.owner, false) }
                    waitMs = backoff[failures.coerceAtMost(backoff.lastIndex)]
                    failures += 1
                    Log.w(TAG, "Gmail watch failed ${accLog(acc)}: ${outcome.failureReason}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccountChanged) {
                return
            } catch (e: Exception) {
                if (generation.isClosed || !acc.stillCurrent(ctx)) return
                val label = syncFailureLabel(e)
                fence.write {
                    statusStore.setWatching(acc.owner, false)
                    statusStore.markFailure(acc.owner, label)
                }
                Log.w(TAG, "Gmail watch failed ${accLog(acc)}: ${e.javaClass.simpleName}")
                waitMs = backoff[failures.coerceAtMost(backoff.lastIndex)]
                failures += 1
            }
            if (!currentCoroutineContext().isActive || generation.isClosed) break
            delay(waitMs)
        }
    } finally {
        if (acc.stillCurrent(ctx)) fence.write { statusStore.setWatching(acc.owner, false) }
    }
}

// Independent bounded catch-up for realtime accounts: runs even while IDLE is quiet and
// no new mail arrives. A quiet IMAP mailbox needs an occasional normal receive for
// remote deletions/flags even with complete coverage. Heartbeats do not reset this timer.
private suspend fun inboxCatchupLoop(ctx: Context, acc: AlertAccount, generation: MailWatchGeneration) {
    val catchupContext = currentCoroutineContext()
    val fence = acc.fence(ctx, generation) { catchupContext.ensureActive() }
    val app = ctx.applicationContext
    val statusStore = MailSyncStatusStore.get(app)
    val cache = MailAlertRuntime.cache(app, acc.slot)
    val schedule = InboxCatchupSchedule()
    // Give initial discovery/delivery priority over the cache-only worker.
    delay(INBOX_CATCHUP_INTERVAL_MS)
    while (currentCoroutineContext().isActive && !generation.isClosed) {
        if (!acc.stillCurrent(ctx)) return
        val outcome = try {
            if (!acc.oauth) {
                // IDLE can stay blocked indefinitely. Retry due alerts before any cache work.
                val deliveryFailure = alertFailure {
                    val _ = MailSyncCoordinator.run(acc.owner, SyncPolicy.SKIP_IF_BUSY) {
                        drainPending(ctx, acc, null, fence)
                    }
                }
                if (deliveryFailure != null) {
                    Log.w(TAG, "alert retry failed ${accLog(acc)}: ${deliveryFailure.javaClass.simpleName}")
                    val _ = alertFailure {
                        fence.write { statusStore.markFailure(acc.owner, syncFailureLabel(deliveryFailure)) }
                    }
                }
            }
            val round = runInboxCatchupRound(
                owner = acc.owner,
                expected = acc.identity,
                statusPending = {
                    val state = statusStore.status(acc.owner)
                    state.cachePending || (!acc.oauth && imapVerifyDue(state.lastImapReceiveAt, System.currentTimeMillis()))
                },
                readMeta = { cache.info() },
                cancelled = { fence.check(); false },
                sync = { isCancelled -> MailAlertEngine.catchUpCache(ctx, acc, isCancelled) },
                writePending = { pending ->
                    fence.write {
                        statusStore.setCachePending(acc.owner, pending, imapReceived = !acc.oauth)
                    }
                }
            )
            when (round) {
                InboxCatchupRound.Idle -> InboxCatchupOutcome.IDLE
                InboxCatchupRound.Busy -> InboxCatchupOutcome.BUSY
                InboxCatchupRound.Cancelled, InboxCatchupRound.Gone -> return
                is InboxCatchupRound.Synced -> InboxCatchupOutcome.SUCCESS
                is InboxCatchupRound.Failed -> {
                    val label = syncFailureLabel(round.error)
                    fence.write {
                        statusStore.markFailure(acc.owner, label)
                        statusStore.setCachePending(acc.owner, true)
                    }
                    Log.w(TAG, "inbox catchup failed ${accLog(acc)}: ${round.error.javaClass.simpleName}")
                    InboxCatchupOutcome.FAILED
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: AccountChanged) {
            return
        } catch (e: Exception) {
            if (generation.isClosed || !acc.stillCurrent(ctx)) return
            Log.w(TAG, "inbox catchup failed ${accLog(acc)}: ${e.javaClass.simpleName}")
            InboxCatchupOutcome.FAILED
        }
        currentCoroutineContext().ensureActive()
        if (generation.isClosed) return
        delay(schedule.nextDelayMs(outcome))
    }
}

private fun checkAccountOnce(
    ctx: Context,
    slot: Int,
    generation: MailWatchGeneration? = null,
    active: () -> Unit = {}
): Boolean {
    val acc = alertAccount(ctx, slot) ?: return true
    if (acc.syncMode == SyncMode.MANUAL) return true
    val app = ctx.applicationContext
    val statusStore = MailSyncStatusStore.get(app)
    // IMAP's heartbeat only proves that the watch task is alive, not that discovery
    // progressed. Its periodic job must still use an independent selected connection.
    // Keep the existing healthy-watch shortcut for Gmail only.
    if (skipHealthyMailFallback(acc.syncMode, acc.oauth) {
            statusStore.isWatchHealthy(acc.owner, System.currentTimeMillis(), 300_000L)
        }) {
        return true
    }
    val fence = acc.fence(ctx, generation, active)
    return try {
        val outcome = if (acc.oauth) {
            MailAlertEngine.checkGmail(ctx, acc, SyncPolicy.SKIP_IF_BUSY, fence)
        } else {
            MailAlertEngine.scanImapScheduled(ctx, acc, fence)
        }
        if (!outcome.ok) {
            Log.w(TAG, "scheduled check failed ${accLog(acc)}: ${outcome.failureReason}")
        }
        outcome.ok
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountChanged) {
        true
    } catch (e: Exception) {
        fence.write { statusStore.markFailure(acc.owner, syncFailureLabel(e)) }
        Log.w(TAG, "scheduled check failed ${accLog(acc)}: ${e.javaClass.simpleName}")
        false
    }
}

internal object MailAlertController {
    fun apply(ctx: Context) {
        val app = ctx.applicationContext
        val accounts = runCatching { alertAccounts(app) }.getOrDefault(emptyList())
        val js = app.getSystemService(JobScheduler::class.java)
        val pending = runCatching { js?.allPendingJobs.orEmpty() }.getOrDefault(emptyList())
        val wanted = HashMap<Int, Long>()
        for (acc in accounts) {
            val period = acc.syncMode.periodMillis()
            if (period > 0L) wanted[acc.slot] = period
        }
        val existing = pending.associateBy { it.id }
        for (job in pending) {
            val id = job.id
            if (id < WATCH_JOB_BASE || id >= WATCH_JOB_BASE + WATCH_JOB_LIMIT) continue
            val slot = id - WATCH_JOB_BASE
            if (wanted[slot] != job.intervalMillis) {
                val _ = runCatching { js?.cancel(id) }
            }
        }
        for ((slot, period) in wanted) {
            val id = WATCH_JOB_BASE + slot
            if (existing[id]?.intervalMillis == period) continue
            runCatching {
                js?.schedule(JobInfo.Builder(id, ComponentName(app, MailCheckJobService::class.java))
                    .setPeriodic(period)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build())
            }.onFailure { Log.w(TAG, "schedule failed slot=$slot: ${it.javaClass.simpleName}") }
        }
        val hasRealtime = accounts.any { it.syncMode == SyncMode.REALTIME }
        if (hasRealtime) {
            runCatching { app.startForegroundService(Intent(app, MailWatchService::class.java)) }
                .onFailure { Log.w(TAG, "watch service start failed: ${it.javaClass.simpleName}") }
        } else {
            val _ = runCatching { app.stopService(Intent(app, MailWatchService::class.java)) }
        }
    }
}

// Final boundary for failures while reading identity, writing diagnostics or cleaning up.
// An intermittent storage problem must not escape a child launch and cancel other accounts.
private suspend fun isolatedWatch(generation: MailWatchGeneration, watch: suspend () -> Unit) {
    while (currentCoroutineContext().isActive && !generation.isClosed) {
        try {
            watch()
            return
        } catch (e: CancellationException) {
            throw e
        } catch (_: AccountChanged) {
            return
        } catch (e: Exception) {
            Log.w(TAG, "watch unavailable: ${e.javaClass.simpleName}")
            delay(INBOX_CATCHUP_INTERVAL_MS)
        }
    }
}

class MailWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenLock = Any()
    private var activeToken: MailWatchGeneration? = null
    private var watchers: Job? = null
    private var watchKey: String? = null
    private var realtimeAccounts: List<AlertAccount> = emptyList()
    private val networkLock = Any()
    private var wasLost = false
    private var lastRecoveryAt = 0L
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        ensureAlertChannels(this)
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                synchronized(networkLock) { wasLost = true }
            }

            override fun onAvailable(network: Network) {
                val trigger = synchronized(networkLock) {
                    if (!wasLost) return@synchronized false
                    val now = System.currentTimeMillis()
                    if (now - lastRecoveryAt < 10_000L) return@synchronized false
                    lastRecoveryAt = now
                    wasLost = false
                    true
                }
                if (trigger) scope.launch {
                    try {
                        handleNetworkRecovery()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "network recovery failed: ${e.javaClass.simpleName}")
                    }
                }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
            .onSuccess { networkCallback = callback }
    }

    private suspend fun handleNetworkRecovery() {
        val app = applicationContext
        // Capture the current batch before IO. A recovery callback racing a service
        // restart must not replace fresh accounts with its earlier disk snapshot.
        val previous = synchronized(tokenLock) { activeToken } ?: return
        val statusStore = MailSyncStatusStore.get(app)
        val accounts = alertAccounts(app)
        for (acc in accounts) {
            if (acc.syncMode != SyncMode.MANUAL) {
                val jobContext = currentCoroutineContext()
                try {
                    val error = alertFailure {
                        acc.fence(app, previous) { jobContext.ensureActive() }.write { statusStore.markNetworkRecovery(acc.owner) }
                    }
                    if (error != null) Log.w(TAG, "network recovery status failed: ${error.javaClass.simpleName}")
                } catch (_: AccountChanged) {
                    continue
                }
            }
        }
        val recoveryToken = synchronized(tokenLock) {
            if (activeToken !== previous || !scope.isActive) return
            // Use the committed service batch; an intermittent Cache read failure
            // in alertAccounts must not silently drop one of the running watchers.
            if (realtimeAccounts.isNotEmpty()) startWatchers(realtimeAccounts, force = true)
            activeToken ?: return
        }
        val scheduled = accounts.filter { it.syncMode != SyncMode.REALTIME && it.syncMode != SyncMode.MANUAL }
        for (acc in scheduled) {
            scope.launch {
                val jobContext = currentCoroutineContext()
                try {
                    val error = alertFailure {
                        val _ = checkAccountOnce(app, acc.slot, recoveryToken) { jobContext.ensureActive() }
                    }
                    if (error != null) Log.w(TAG, "scheduled recovery failed: ${error.javaClass.simpleName}")
                } catch (_: AccountChanged) {
                    return@launch
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = watchNotification(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(WATCH_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(WATCH_NOTIFICATION_ID, notification)
        }
        val accounts = runCatching { alertAccounts(applicationContext) }.getOrDefault(emptyList())
            .filter { it.syncMode == SyncMode.REALTIME }
        if (accounts.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        startWatchers(accounts)
        return START_STICKY
    }

    private fun startWatchers(accounts: List<AlertAccount>, force: Boolean = false) {
        val key = accounts.joinToString("|") {
            "${it.slot}:${it.owner}:${it.identity.gen}:${it.oauth}:${it.secret.hashCode()}:" +
                "${it.cfg.syncMode}:${it.cfg.notifyNewMail}:${it.cfg.autoCache}:" +
                "${it.cfg.imapHost}:${it.cfg.imapPort}:${it.cfg.imapSecurity.id}:${it.cfg.imapPrefix}"
        }
        synchronized(tokenLock) {
            if (!scope.isActive) return
            if (!force && key == watchKey && watchers?.isActive == true) return
            val oldJob = watchers
            val oldToken = activeToken
            val newToken = MailWatchGeneration.next()
            watchKey = key
            val removed = realtimeAccounts.filter { prior -> accounts.none { it.owner == prior.owner } }
            realtimeAccounts = accounts
            activeToken = newToken
            oldJob?.cancel()
            if (oldToken != null) {
                val _ = runCatching { MailAlertRuntime.closeOpen(oldToken) }
            }
            watchers = scope.launch {
                if (oldJob != null) withTimeoutOrNull(5_000L) { oldJob.join() }
                currentCoroutineContext().ensureActive()
                if (newToken.isClosed) return@launch
                for (acc in removed) clearWatching(acc, newToken)
                for (acc in accounts) {
                    launch {
                        val watch = launch {
                            isolatedWatch(newToken) {
                                if (acc.oauth) gmailWatchLoop(applicationContext, acc, newToken)
                                else imapWatchLoop(applicationContext, acc, newToken)
                            }
                        }
                        val catchup = if (realtimeInboxCatchupEnabled(acc.syncMode)) launch {
                            isolatedWatch(newToken) { inboxCatchupLoop(applicationContext, acc, newToken) }
                        } else null
                        try {
                            watch.join()
                        } finally {
                            catchup?.cancel()
                            watch.cancel()
                        }
                    }
                }
            }
        }
    }

    // A stale cleanup must not recreate a cleared status for a re-added account.
    private fun clearWatching(acc: AlertAccount, token: MailWatchGeneration) {
        val _ = runCatching {
            val cache = MailAlertRuntime.cache(applicationContext, acc.slot)
            cache.withLock {
                if (cache.identity() == acc.identity) {
                    val status = MailSyncStatusStore.get(applicationContext)
                    val _ = token.ifOpen { status.setWatching(acc.owner, false) }
                }
            }
        }
    }

    override fun onDestroy() {
        val callback = networkCallback
        networkCallback = null
        if (callback != null) {
            val _ = runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
        }
        val token: MailWatchGeneration?
        synchronized(tokenLock) {
            realtimeAccounts = emptyList()
            watchKey = null
            token = activeToken
            activeToken = null
            watchers = null
            scope.cancel()
        }
        // Captured token only: async network close cannot touch any newer service generation.
        if (token != null) {
            val _ = runCatching { MailAlertRuntime.closeOpen(token) }
        }
        // Never block the main thread on account decryption. A stopped heartbeat
        // naturally expires and cannot override a replacement service's status.
        super.onDestroy()
    }
}

class MailCheckJobService : JobService() {
    private val workers = JobWorkerRegistry<Thread>()

    override fun onStartJob(params: JobParameters?): Boolean {
        val id = params?.jobId
        if (id == null) {
            jobFinished(params, false)
            return false
        }
        val slot = id - WATCH_JOB_BASE
        if (slot < 0 || slot >= WATCH_JOB_LIMIT) {
            jobFinished(params, false)
            return false
        }
        val generation = MailWatchGeneration.next()
        val thread = object : Thread({
            val self = Thread.currentThread()
            var ok = false
            try {
                if (!self.isInterrupted && workers.isCurrent(id, self)) {
                    ok = checkAccountOnce(applicationContext, slot, generation) {
                        if (!workers.isCurrent(id, self)) throw CancellationException("Mail job replaced")
                    }
                }
                if (self.isInterrupted || !workers.isCurrent(id, self)) ok = false
            } catch (e: CancellationException) {
                ok = false
            } catch (e: Exception) {
                Log.w(TAG, "job failed slot=$slot: ${e.javaClass.simpleName}")
                ok = false
            } finally {
                workers.finish(id, self) { jobFinished(params, !ok) }
            }
        }, "shixin-mail-check-$slot") {
            override fun interrupt() {
                generation.markClosed()
                super.interrupt()
            }
        }
        // Register before start so onStopJob racing with start() can still cancel this job.
        workers.register(id, thread) { old -> old.interrupt() }
        thread.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        val id = params?.jobId ?: return true
        workers.stop(id) { it.interrupt() }
        return true
    }
}

class MailBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (action == Intent.ACTION_BOOT_COMPLETED) {
            context.getSharedPreferences(ALERT_PREFS, Context.MODE_PRIVATE).edit()
                .putLong("lastBootAt", System.currentTimeMillis()).apply()
        }
        MailAlertController.apply(context.applicationContext)
    }
}
