package app.shixin.mail

import javax.mail.Flags

internal fun setServerFlags(ctx: android.content.Context, cache: Cache, account: Account, mail: Letter, unread: Boolean, star: Boolean) {
    val meta = cache.info()
    checkMoveOwner(account, mail, cache.slot, meta.optString("user"), meta.optBoolean("oauth"), meta.optString("gen"))
    check(cache.matches(mail))
    val readChange = unread.takeIf { it != mail.unread }
    val starChange = star.takeIf { it != mail.star }
    if (readChange == null && starChange == null) return
    if (account.oauth) {
        val gid = meta.getJSONObject("ids").getString(mail.uid.toString())
        verifiedGoogle(ctx, account).setFlags(gid, readChange, starChange)
    } else {
        withWriteInbox(account.address, meta.getString("key")) { folder ->
            require(folder.uidValidity == meta.optLong("v"))
            val message = folder.getMessageByUID(mail.uid) ?: throw MoveProblem("邮件已不在收件箱，请刷新")
            if (readChange != null) message.setFlag(Flags.Flag.SEEN, !readChange)
            if (starChange != null) message.setFlag(Flags.Flag.FLAGGED, starChange)
        }
    }
}
