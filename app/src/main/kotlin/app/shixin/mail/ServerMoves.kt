package app.shixin.mail

import android.content.Context
import org.json.JSONObject

private fun Cache.moveSource(account: Account, mail: Letter): JSONObject {
    val meta = info()
    checkMoveOwner(account, mail, slot, meta.optString("user"), meta.optBoolean("oauth"), meta.optString("gen"))
    if (!matches(mail)) throw MoveProblem("邮件缓存已变更，请刷新后再操作")
    return meta
}

internal fun verifiedGoogle(ctx: Context, account: Account): GoogleMail {
    val api = GoogleMail.authorized(ctx.applicationContext, account.address)
    if (!api.address().equals(account.address, true)) throw NeedsConsent()
    return api
}

internal fun listMoveTargets(ctx: Context, cache: Cache, account: Account, mail: Letter): List<MoveTarget> {
    val meta = cache.moveSource(account, mail)
    val items = if (account.oauth) verifiedGoogle(ctx, account).destinations()
                else imapDestinations(account.address, meta.getString("key"))
    return items.filter { it.kind == MoveKind.FOLDER && usableFolderName(it.title) }
        .distinct().sortedBy { it.title.lowercase() }
}

internal fun moveFromInbox(ctx: Context, cache: Cache, account: Account, mail: Letter, target: MoveTarget): String {
    val run = MailSyncCoordinator.run(account.owner, SyncPolicy.WAIT) {
        val meta = cache.moveSource(account, mail)
        moveAndCommit(remote = {
            if (account.oauth) {
                val gid = meta.getJSONObject("ids").getString(mail.uid.toString())
                verifiedGoogle(ctx, account).move(gid, target)
            } else imapMove(account.address, meta.getString("key"), meta.getLong("v"), mail.uid, target)
        }, local = { cache.removeMoved(mail, meta) })
    }
    if (run is SyncRun.Skipped) throw MoveProblem("账户正在同步，请稍后重试")
    return when (target.kind) {
        MoveKind.ARCHIVE -> "已归档"
        MoveKind.TRASH -> "已移入回收站"
        MoveKind.FOLDER -> "已移到「${target.title}」"
    }
}
