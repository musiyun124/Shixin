package app.shixin.mail

import android.content.Context
import java.io.OutputStream

// A path is meaningful only within the account and the exact remote message that produced it.
internal class FileSource(
    private val context: Context, private val cache: Cache,
    private val account: Account, private val mail: Letter
) {
    // Short-lived snapshot read under the cache lock; never held across network I/O.
    private data class Snapshot(
        val user: String, val oauth: Boolean, val gen: String, val key: String,
        val gid: String, val validity: Long, val mailMatches: Boolean
    )

    private fun snapshot(): Snapshot = cache.withLock {
        val info = cache.info()
        Snapshot(
            user = info.optString("user"),
            oauth = info.optBoolean("oauth"),
            gen = info.optString("gen"),
            key = info.optString("key"),
            gid = info.optJSONObject("ids")?.optString(mail.uid.toString()).orEmpty(),
            validity = info.optLong("v", -1L),
            mailMatches = cache.matches(mail)
        )
    }

    // Checks the snapshot identity and returns the expected file.source fingerprint.
    private fun sourceOf(snap: Snapshot): String {
        if (account.slot != mail.slot || account.slot != cache.slot || mail.uid !in 1L..0xffffffffL ||
            !snap.mailMatches || snap.user != account.address || snap.oauth != account.oauth ||
            snap.gen != account.generation) throw FileUnavailable()
        if (account.oauth) {
            val gid = snap.gid
            if (gid.isBlank() || gid == "." || gid == "..") throw FileUnavailable()
            return fingerprint(account.owner, "gmail", gid)
        }
        if (snap.key.isBlank() || snap.validity !in 1L..0xffffffffL) throw FileUnavailable()
        return fingerprint(account.owner, "INBOX", snap.validity.toString(), mail.uid.toString())
    }

    // Local-only validation: no network and no authorization prompt.
    fun validate(file: RemoteFile) {
        val source = sourceOf(snapshot())
        if (file.source != source) throw FileUnavailable()
    }

    fun list(): List<RemoteFile> {
        val snap = snapshot()
        val source = sourceOf(snap)
        val files = if (account.oauth) {
            val gid = snap.gid
            val api = GoogleMail.authorized(context, account.address)
            if (!api.address().equals(account.address, true)) throw NeedsConsent()
            api.listFiles(gid, source)
        } else {
            withReadInbox(account.address, snap.key) { folder ->
                val validity = folder.uidValidity
                if (validity <= 0 || validity != snap.validity) throw FileUnavailable()
                val msg = folder.getMessageByUID(mail.uid) ?: throw FileUnavailable()
                imapFiles(msg, source)
            }
        }
        if (sourceOf(snapshot()) != source || files.any { it.source != source }) throw FileUnavailable()
        return files
    }

    fun fetch(
        file: RemoteFile, out: OutputStream, checkActive: () -> Unit, progress: (Long) -> Unit
    ): Long {
        val snap = snapshot()
        val source = sourceOf(snap)
        if (file.source != source) throw FileUnavailable()
        val cap = AttachmentPolicy.incomingLimit()
        val gmail = account.oauth
        if (!providerSizeWithinCap(file.size, cap, gmail)) throw FileLimit()
        checkActive()
        val written = if (gmail) {
            val gid = snap.gid
            val api = GoogleMail.authorized(context, account.address)
            checkActive()
            if (!api.address().equals(account.address, true)) throw NeedsConsent()
            api.fileBytes(gid, source, file, cap, out, checkActive, progress)
        } else {
            withReadInbox(account.address, snap.key) { folder ->
                val validity = folder.uidValidity
                if (validity <= 0 || validity != snap.validity) throw FileUnavailable()
                val msg = folder.getMessageByUID(mail.uid) ?: throw FileUnavailable()
                checkActive()
                imapFileStream(msg, file, source, cap, out, checkActive, progress)
            }
        }
        checkActive()
        if (sourceOf(snapshot()) != source) throw FileUnavailable()
        return written
    }
}
