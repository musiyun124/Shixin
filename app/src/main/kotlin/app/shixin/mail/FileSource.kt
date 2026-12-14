package app.shixin.mail

import android.content.Context
import javax.mail.Message

// A path is meaningful only within the account and the exact remote message that produced it.
internal class FileSource(
    private val context: Context, private val cache: Cache,
    private val account: Account, private val mail: Letter
) {
    private fun <T> access(
        gmail: (GoogleMail, String, String) -> T,
        imap: (Message, String) -> T
    ): T {
        val info = cache.info()
        if (account.slot != mail.slot || account.slot != cache.slot || mail.uid <= 0L ||
            info.optString("user") != account.address || info.optBoolean("oauth") != account.oauth)
            throw FileUnavailable()
        if (account.oauth) {
            val gid = info.optJSONObject("ids")?.optString(mail.uid.toString()).orEmpty()
            if (gid.isBlank()) throw FileUnavailable()
            val api = GoogleMail.authorized(context, account.address)
            if (!api.address().equals(account.address,true)) throw NeedsConsent()
            return gmail(api,gid,fingerprint(account.owner,"gmail",gid))
        }
        return withReadInbox(account.address,info.getString("key")) { folder ->
            val validity = folder.uidValidity
            if (validity <= 0 || info.optLong("v") != validity) throw FileUnavailable()
            val msg = folder.getMessageByUID(mail.uid) ?: throw FileUnavailable()
            val source = fingerprint(account.owner,"INBOX",validity.toString(),mail.uid.toString())
            imap(msg,source)
        }
    }

    fun list(): List<RemoteFile> = access(
        { api, gid, source -> api.listFiles(gid,source) },
        { msg, source -> imapFiles(msg,source) }
    )

    fun fetch(file: RemoteFile): ByteArray {
        val cap = AttachmentPolicy.incomingLimit()
        return access(
            { api, gid, source -> api.fileBytes(gid,source,file,cap) },
            { msg, source -> imapFileBytes(msg,file,source,cap) }
        )
    }
}
