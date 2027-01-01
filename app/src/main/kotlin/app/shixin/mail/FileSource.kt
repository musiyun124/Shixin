package app.shixin.mail

import android.content.Context
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPMessage
import java.io.OutputStream
import javax.mail.Folder
import org.json.JSONObject

// Immutable values only: Cache's mutable metadata must never escape its short-lived lock.
internal data class AttachmentSourceSnapshot(
    val user: String, val oauth: Boolean, val gen: String, val key: String,
    val gid: String, val validity: Long, val mailMatches: Boolean, val settings: AccountSettings
)

internal fun attachmentSourceSnapshot(meta: JSONObject, mail: Letter, matches: Boolean): AttachmentSourceSnapshot {
    if (!isPublishedAccount(meta)) throw FileUnavailable()
    fun string(key: String): String = if (!meta.has(key)) "" else meta.opt(key) as? String ?: throw FileUnavailable()
    val user = string("user")
    val oauth = if (!meta.has("oauth")) false else meta.opt("oauth") as? Boolean ?: throw FileUnavailable()
    val gid = if (oauth && meta.has("ids")) {
        val ids = meta.optJSONObject("ids") ?: throw FileUnavailable()
        if (!ids.has(mail.uid.toString())) "" else ids.opt(mail.uid.toString()) as? String ?: throw FileUnavailable()
    } else ""
    return AttachmentSourceSnapshot(user, oauth, string("gen"), if (oauth) "" else string("key"),
        gid, if (oauth) -1L else attachmentSize(meta, "v"), matches, AccountSettings.from(meta, user, oauth))
}

private fun AccountSettings.sameAttachmentRoute(other: AccountSettings): Boolean =
    imapHost.equals(other.imapHost, true) && imapPort == other.imapPort &&
        imapSecurity == other.imapSecurity && imapPrefix == other.imapPrefix

// Also used by the local-only validator. Generations and the actual selected route are
// part of the fingerprint, so a re-added account or changed prefix cannot reuse old files.
internal fun attachmentSourceOf(account: Account, mail: Letter, slot: Int, snap: AttachmentSourceSnapshot): String {
    if (account.slot != mail.slot || account.slot != slot || mail.uid !in 1L..0xffffffffL ||
        !snap.mailMatches || snap.user.isBlank() || snap.user != account.address ||
        snap.oauth != account.oauth || snap.gen != account.generation) throw FileUnavailable()
    if (account.oauth) {
        if (snap.gid.isBlank() || snap.gid == "." || snap.gid == "..") throw FileUnavailable()
        return fingerprint("attachment-v2", account.owner, snap.gen, "gmail", snap.gid)
    }
    val cfg = snap.settings
    if (snap.key.isBlank() || snap.validity !in 1L..0xffffffffL ||
        !cfg.sameAttachmentRoute(account.settings)) throw FileUnavailable()
    return fingerprint("attachment-v2", account.owner, snap.gen, "imap", cfg.imapHost.lowercase(),
        cfg.imapPort.toString(), cfg.imapSecurity.id, cfg.imapPrefix + "INBOX",
        snap.validity.toString(), mail.uid.toString())
}

internal fun requireAttachmentSnapshot(
    account: Account, mail: Letter, slot: Int, expected: AttachmentSourceSnapshot,
    source: String, current: AttachmentSourceSnapshot
) {
    if (attachmentSourceOf(account, mail, slot, current) != source ||
        (!account.oauth && current.key != expected.key)) throw FileUnavailable()
}

internal fun requireAttachmentSelection(
    expectedFolder: String, actualFolder: String, expectedValidity: Long, actualValidity: Long,
    readOnly: Boolean, uidNotSticky: Boolean, expectedUid: Long, actualUid: Long, expunged: Boolean
) {
    if (expectedFolder != actualFolder || expectedValidity !in 1L..0xffffffffL ||
        actualValidity != expectedValidity || !readOnly || uidNotSticky ||
        expectedUid !in 1L..0xffffffffL || actualUid != expectedUid || expunged) throw FileUnavailable()
}

// A path is meaningful only within the account and the exact remote message that produced it.
internal class FileSource(
    private val context: Context, private val cache: Cache,
    private val account: Account, private val mail: Letter
) {
    private fun snapshot(): AttachmentSourceSnapshot = cache.withLock {
        attachmentSourceSnapshot(cache.info(), mail, cache.matches(mail))
    }

    private fun sourceOf(snap: AttachmentSourceSnapshot): String = attachmentSourceOf(account, mail, cache.slot, snap)

    private fun checkSnapshot(expected: AttachmentSourceSnapshot, source: String) {
        requireAttachmentSnapshot(account, mail, cache.slot, expected, source, snapshot())
    }

    private fun <T> readImap(snap: AttachmentSourceSnapshot, source: String, action: (IMAPMessage) -> T): T {
        checkSnapshot(snap, source)
        // Explicit settings bind both the connection and prefix; never consult MailRouting here.
        return withInbox(account.address, snap.key, Folder.READ_ONLY, snap.settings) { folder: IMAPFolder ->
            fun checkMessage(msg: IMAPMessage? = null) {
                checkSnapshot(snap, source)
                requireAttachmentSelection(snap.settings.imapPrefix + "INBOX", folder.fullName,
                    snap.validity, folder.uidValidity, folder.mode == Folder.READ_ONLY,
                    folder.getUIDNotSticky(), mail.uid, if (msg == null) mail.uid else folder.getUID(msg),
                    msg?.isExpunged == true)
                if (msg != null && msg.folder !== folder) throw FileUnavailable()
            }
            checkMessage()
            val msg = folder.getMessageByUID(mail.uid) as? IMAPMessage ?: throw FileUnavailable()
            checkMessage(msg)
            msg.setPeek(true)
            val result = action(msg)
            checkMessage(msg)
            result
        }
    }

    // Local-only validation: no network and no authorization prompt.
    internal fun currentSource(): String = sourceOf(snapshot())

    fun validate(file: RemoteFile) {
        if (file.source != sourceOf(snapshot())) throw FileUnavailable()
    }

    fun list(): List<RemoteFile> {
        val snap = snapshot()
        val source = sourceOf(snap)
        val files = if (account.oauth) {
            val api = GoogleMail.authorized(context, account.address)
            checkSnapshot(snap, source)
            if (!api.address().equals(account.address, true)) throw NeedsConsent()
            checkSnapshot(snap, source)
            api.listFiles(snap.gid, source)
        } else {
            readImap(snap, source) { imapFiles(it, source) }
        }
        checkSnapshot(snap, source)
        if (files.any { it.source != source }) throw FileUnavailable()
        return files
    }

    fun fetch(
        file: RemoteFile, out: OutputStream, checkActive: () -> Unit, progress: (Long) -> Unit
    ): Long {
        val snap = snapshot()
        val source = sourceOf(snap)
        if (file.source != source) throw FileUnavailable()
        val cap = AttachmentPolicy.incomingLimit()
        if (file.size < -1L) throw FileUnavailable()
        if (!providerSizeWithinCap(file.size, cap, account.oauth)) throw FileLimit()
        // Chunk callbacks only check cancellation. Full cache/decryption checks stay at
        // transport boundaries and after the final byte; callers stage before publishing.
        checkActive()
        checkSnapshot(snap, source)
        val written = if (account.oauth) {
            val api = GoogleMail.authorized(context, account.address)
            checkActive()
            checkSnapshot(snap, source)
            if (!api.address().equals(account.address, true)) throw NeedsConsent()
            checkActive()
            checkSnapshot(snap, source)
            api.fileBytes(snap.gid, source, file, cap, out, checkActive, progress)
        } else {
            readImap(snap, source) { imapFileStream(it, file, source, cap, out, checkActive, progress) }
        }
        checkActive()
        checkSnapshot(snap, source)
        return written
    }
}
