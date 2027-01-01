package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal const val NEW_IMAP_FIRST_SYNC_RETRY = "已保存邮箱，邮件暂时未能同步，请下拉刷新重试"
internal const val NEW_IMAP_FIRST_SYNC_BUSY = "已保存邮箱，邮件正在同步，请稍后下拉刷新重试"

private class NewImapPublished(val address: String, val secret: String, val settings: AccountSettings)

private sealed interface NewImapAccountState {
    data object Gone : NewImapAccountState
    data object Incomplete : NewImapAccountState
    data class Ready(val published: NewImapPublished) : NewImapAccountState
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

// receive commits and queues exactly the same envelope pages as an ordinary refresh.
// Never rebuild the first page from a second, unbounded cache snapshot.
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
        try {
            when (val run = MailSyncCoordinator.run(owner, SyncPolicy.WAIT, waitMs = 5_000L) {
                when (val latest = readNewImapAccount(cache, expected)) {
                    NewImapAccountState.Gone -> ""
                    NewImapAccountState.Incomplete -> NEW_IMAP_FIRST_SYNC_RETRY
                    is NewImapAccountState.Ready -> {
                        val published = latest.published
                        MailRouting.put(published.address, published.settings)
                        val _ = receive(
                            cache, published.address, published.secret, limit, false, published.settings.autoCache,
                            expected = expected, cancelled = cancelled
                        )
                        if (cancelled()) throw CancellationException("cancelled")
                        val meta = cache.info()
                        when {
                            !isPublishedAccount(meta) || accountIdentity(meta) != expected -> ""
                            meta.optLong("v") <= 0L -> NEW_IMAP_FIRST_SYNC_RETRY
                            else -> ""
                        }
                    }
                }
            }) {
                is SyncRun.Completed -> run.value
                SyncRun.Skipped -> NEW_IMAP_FIRST_SYNC_BUSY
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: AccountChanged) {
            ""
        } catch (_: Exception) {
            NEW_IMAP_FIRST_SYNC_RETRY
        }
    }
