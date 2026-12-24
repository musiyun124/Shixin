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
                val source = cache.info()
                source.checkAccount(account)
                val originals = account.messages.associateBy { it.uid }
                // Resolve no-ops before connecting so they also succeed if the session fails.
                for (copies in pending.values.toList()) {
                    val mail = copies.first()
                    if (cache.slot != slot || mail.uid !in 1L..0xffffffffL || originals[mail.uid] != mail ||
                        copies.any { it != mail }) {
                        finish(mail, "账户或邮件已变化，请返回收件箱刷新")
                    } else if (mail.afterBatch(action) == mail) {
                        finish(mail, if (cache.matches(mail)) "" else "邮件缓存已变化，请刷新收件箱")
                    }
                }
                if (pending.isNotEmpty()) withBatchWriter(ctx, account, source, action) { write ->
                    var consecutiveErrors = 0
                    for (copies in pending.values.toList()) {
                        val mail = copies.first()
                        var confirmed = false
                        try {
                            cache.verifySource(account, source, mail)
                            write(mail.uid)
                            confirmed = true
                            if (action == BatchAction.TRASH) cache.removeMoved(mail, source)
                            else {
                                cache.verifySource(account, source, mail)
                                val next = checkNotNull(mail.afterBatch(action))
                                // Do not overwrite a body/HTML downloaded after this batch snapshot.
                                val fresh = cache.find(mail.uid) ?: mail
                                cache.save(fresh.withFlagsFrom(next))
                            }
                            consecutiveErrors = 0
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (confirmed) throw MoveProblem("服务器已更新，本地缓存写入失败，请刷新核对")
                            if (e is NeedsConsent || e is AuthenticationFailedException || e is IOException ||
                                e is FolderClosedException || e is StoreClosedException) throw e
                            // Gmail's HTTP helper reports other status codes through a generic exception.
                            if (e !is MoveProblem && ++consecutiveErrors >= 3) throw e
                            finish(mail, e.batchHint())
                            continue
                        }
                        finish(mail)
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
