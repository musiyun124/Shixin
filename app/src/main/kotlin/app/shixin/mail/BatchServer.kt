package app.shixin.mail

import android.content.Context
import java.io.IOException
import java.util.concurrent.CancellationException
import javax.mail.AuthenticationFailedException
import javax.mail.Flags
import javax.mail.FolderClosedException
import javax.mail.StoreClosedException
import org.json.JSONObject

private fun JSONObject.googleId(uid: Long): String =
    (optJSONObject("ids")?.opt(uid.toString()) as? String)?.takeIf { it.isNotBlank() }
        ?: throw MoveProblem("邮件标识已变化，请刷新收件箱")

private fun JSONObject.checkAccount(account: Account) {
    if (account.address.isBlank() || !account.address.equals(optString("user"), true) ||
        account.oauth != optBoolean("oauth") || account.generation != optString("gen")) throw MoveProblem("账户已变化，请刷新收件箱")
}

private fun Cache.verifySource(account: Account, source: JSONObject, mail: Letter) {
    val current = info()
    current.checkAccount(account)
    val sameId = if (account.oauth) current.googleId(mail.uid) == source.googleId(mail.uid)
                 else current.optLong("v") == source.getLong("v")
    if (!sameId || !matches(mail)) throw MoveProblem("邮件缓存已变化，请刷新收件箱")
}

private fun withBatchWriter(
    ctx: Context, account: Account, source: JSONObject, action: BatchAction,
    process: ((Long) -> Unit) -> Unit
) {
    if (account.oauth) {
        val api = verifiedGoogle(ctx, account)
        process { uid ->
            val gid = source.googleId(uid)
            when (action) {
                BatchAction.TRASH -> api.move(gid, trashTarget)
                BatchAction.READ, BatchAction.UNREAD -> api.setFlags(gid, unread = action == BatchAction.UNREAD, star = null)
                BatchAction.STAR, BatchAction.UNSTAR -> api.setFlags(gid, unread = null, star = action == BatchAction.STAR)
            }
        }
    } else {
        withWriteInbox(account.address, source.getString("key")) { inbox ->
            inbox.checkWritableSource(source.getLong("v"))
            when (action) {
                BatchAction.TRASH -> process(inbox.prepareMove(trashTarget))
                BatchAction.READ, BatchAction.UNREAD -> process { inbox.setUidFlag(it, Flags.Flag.SEEN, action == BatchAction.READ) }
                BatchAction.STAR, BatchAction.UNSTAR -> process { inbox.setUidFlag(it, Flags.Flag.FLAGGED, action == BatchAction.STAR) }
            }
        }
    }
}

private fun Exception.batchHint() = when (this) {
    is MoveProblem -> hint
    is NeedsConsent -> "请在「设置 → 我的邮箱」中重新授权 Gmail 读写权限"
    is AuthenticationFailedException -> "请在「设置 → 我的邮箱」中检查 IMAP 授权码"
    else -> "请检查网络和邮箱权限，刷新后核对结果"
}

internal fun runMailBatch(
    ctx: Context, stores: Accounts, accounts: List<Account>, mails: List<Letter>,
    action: BatchAction, progress: (Int) -> Unit
): BatchResult {
    val failed = mutableSetOf<Long>()
    var reason = ""
    var done = 0
    for ((slot, group) in mails.groupBy { it.slot }) {
        // A duplicate selection must never replay a MOVE, even after an ambiguous failure.
        val pending = group.groupBy { it.uid }.toMutableMap()
        fun finish(mail: Letter, error: String = "") {
            val copies = pending.remove(mail.uid) ?: return
            if (error.isNotEmpty()) {
                failed.add(mail.identity)
                if (reason.isEmpty()) reason = error
            }
            repeat(copies.size) { progress(++done) }
        }
        try {
            val account = accounts.singleOrNull { it.slot == slot }
                ?: throw MoveProblem("账户已变化，请刷新收件箱")
            val run = MailSyncCoordinator.run(account.owner, SyncPolicy.WAIT) {
                val cache = stores.db(slot)
                fun localFailure(): Nothing {
                    val _ = runCatching { MailSyncStatusStore.get(ctx.applicationContext).setCachePending(account.owner, true) }
                    throw MoveProblem("服务器已更新，本地缓存写入失败，请刷新核对")
                }
                val source = cache.info()
                source.checkAccount(account)
                val originals = if (pending.size == 1) null else account.messages.associateBy { it.uid }
                // The previous optimistic edit may have failed while we waited for
                // this owner. Resolve no-ops against disk, never against the UI.
                for (copies in pending.values.toList()) {
                    val mail = copies.first()
                    val original = if (originals == null) account.messages.firstOrNull { it.uid == mail.uid }
                                   else originals[mail.uid]
                    if (cache.slot != slot || mail.uid !in 1L..0xffffffffL || original?.sameSource(mail) != true ||
                        copies.any { it != mail }) {
                        finish(mail, "账户或邮件已变化，请返回收件箱刷新")
                    } else if (mail.afterBatch(action) == mail) {
                        val stored = cache.find(mail.uid)
                        if (stored == null || !stored.sameSource(mail)) finish(mail, "邮件缓存已变化，请刷新收件箱")
                        else if (stored.afterBatch(action) == stored) finish(mail)
                    }
                }
                if (pending.isNotEmpty()) withBatchWriter(ctx, account, source, action) { write ->
                    val flags = ConfirmedFlags(persist = { batch ->
                        try { cache.saveFlags(source, batch, action) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { localFailure() }
                    }, complete = { finish(it) })
                    var consecutiveErrors = 0
                    try {
                        for (copies in pending.values.toList()) {
                            val mail = copies.first()
                            try {
                                cache.verifySource(account, source, mail)
                                write(mail.uid)
                                consecutiveErrors = 0
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (e is NeedsConsent || e is AuthenticationFailedException || e is IOException ||
                                    e is FolderClosedException || e is StoreClosedException) throw e
                                if (e !is MoveProblem && ++consecutiveErrors >= 3) throw e
                                finish(mail, e.batchHint())
                                continue
                            }
                            if (action == BatchAction.TRASH) {
                                try { cache.removeMoved(mail, source) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { localFailure() }
                                finish(mail)
                            } else flags.add(mail)
                        }
                    } finally {
                        // Also preserve acknowledged flags if a later request fails.
                        flags.flush()
                    }
                }
            }
            if (run is SyncRun.Skipped) {
                val error = "账户正在同步，请稍后重试"
                if (pending.isNotEmpty()) reason = error
                for (copies in pending.values.toList()) finish(copies.first(), error)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Preserve confirmed successes and continue with the next account.
            if (pending.isNotEmpty()) reason = e.batchHint()
            for (copies in pending.values.toList()) finish(copies.first(), reason)
        }
    }
    return BatchResult(failed, reason)
}
