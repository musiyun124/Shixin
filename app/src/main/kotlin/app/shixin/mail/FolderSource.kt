package app.shixin.mail

import android.content.Context
import kotlinx.coroutines.CancellationException
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPMessage
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeUtility

private data class FolderRole(val label: String, val title: String, val flags: Set<String>, val names: Set<String>)
private val roles = mapOf(
    MailTab.TRASH to FolderRole("TRASH", "回收站", setOf("\\trash"),
        setOf("trash", "deleted items", "deleted messages", "bin", "已删除", "已删除邮件", "废纸篓", "垃圾箱")),
    MailTab.SENT to FolderRole("SENT", "已发送", setOf("\\sent"),
        setOf("sent", "sent items", "sent mail", "sent messages", "已发送", "已发送邮件", "已发出", "已发邮件", "已发箱")),
    MailTab.SPAM to FolderRole("SPAM", "垃圾箱", setOf("\\junk", "\\spam"),
        setOf("spam", "junk", "junk e-mail", "junk email", "junk mail", "垃圾邮件", "垃圾郵件")),
    MailTab.DRAFTS to FolderRole("DRAFT", "草稿箱", setOf("\\drafts"),
        setOf("drafts", "draft", "draft messages", "草稿", "草稿箱", "草稿邮件"))
)
private val otherRoles = setOf("\\all", "\\allmail", "\\archive", "\\inbox", "\\flagged", "\\starred", "\\important")
private fun MailTab.role() = roles[this] ?: throw MoveProblem("请从收件箱查看此分类")

// A server role takes priority. Never infer a system folder from a user subfolder's leaf name.
internal fun resolveFolderPath(tab: MailTab, entries: List<FolderEntry>): String {
    val role = tab.role()
    val special = mutableSetOf<String>()
    val fallback = mutableSetOf<String>()
    val ambiguous = "无法唯一确定「${role.title}」文件夹，请在网页邮箱中查看"
    for ((path, attributes) in entries) {
        val flags = attributes.map { it.lowercase() }.toSet()
        if (!usableFolderName(path) || path.equals("INBOX", true) || "\\noselect" in flags || "\\nonexistent" in flags) continue
        val conflicting = flags.any { it in otherRoles } || roles.values.any { it != role && it.flags.any(flags::contains) }
        if (role.flags.any(flags::contains)) {
            if (conflicting) throw MoveProblem(ambiguous)
            special += path
        } else if (!conflicting && path.lowercase() in role.names) fallback += path
    }
    val matches = special.ifEmpty { fallback }
    if (matches.isEmpty()) throw MoveProblem("找不到「${role.title}」文件夹，请检查网页邮箱的 IMAP 设置")
    return matches.singleOrNull() ?: throw MoveProblem(ambiguous)
}

private fun changed(): Nothing = throw MoveProblem("账户、邮件或文件夹已变化，请刷新后重试")

// Neither a UID nor a page token is portable across accounts, folders or UIDVALIDITY resets.
private class FolderScope(val account: Account, val tab: MailTab, val path: String, val validity: Long = 0) {
    private val scope = fingerprint(account.owner, account.oauth.toString(), tab.name, path, validity.toString())
    private val refPrefix = "mail:$scope:"
    private val pagePrefix = "page:$scope:"
    fun item(mail: Letter, id: String) = FolderMessage(mail, refPrefix + id, path, validity)
    fun id(item: FolderMessage): String {
        if (item.mail.slot != account.slot || item.path != path || item.validity != validity || !item.ref.startsWith(refPrefix)) changed()
        return item.ref.removePrefix(refPrefix).ifBlank { changed() }
    }
    fun cursor(value: String) = pagePrefix + value
    fun token(cursor: String?): String? {
        if (cursor == null) return null
        if (!cursor.startsWith(pagePrefix)) changed()
        return cursor.removePrefix(pagePrefix).ifBlank { changed() }
    }
}

private fun Cache.folderCredentials(account: Account): String {
    val meta = info()
    if (account.slot != slot || account.address.isBlank() || account.address != meta.optString("user") ||
        account.oauth != meta.optBoolean("oauth") || account.oauth == meta.has("key")) changed()
    return if (account.oauth) "" else meta.getString("key").ifBlank { changed() }
}

private fun <T> withRemoteFolder(account: Account, key: String, tab: MailTab, action: (FolderScope, IMAPFolder) -> T): T =
    withMailStore(account.address, key) { store ->
        val entries = store.defaultFolder.list("*").map { folder ->
            FolderEntry(folder.fullName, (folder as IMAPFolder).attributes.orEmpty().toList())
        }
        val path = resolveFolderPath(tab, entries)
        val folder = store.getFolder(path) as IMAPFolder
        folder.open(Folder.READ_ONLY)
        try {
            val validity = folder.uidValidity
            if (validity !in 1L..0xffffffffL || folder.getUIDNotSticky() || folder.mode != Folder.READ_ONLY) changed()
            action(FolderScope(account, tab, path, validity), folder)
        } finally { val _ = runCatching { folder.close(false) } }
    }

internal fun decodedHeader(value: String): String = runCatching { MimeUtility.decodeText(value) }.getOrDefault(value).trim()

private fun Message.folderLetter(tab: MailTab, slot: Int, uid: Long): Letter {
    val outgoing = tab == MailTab.SENT || tab == MailTab.DRAFTS
    val address = if (outgoing) getRecipients(Message.RecipientType.TO)?.firstOrNull() ?: allRecipients?.firstOrNull()
                  else from?.firstOrNull()
    val display = (address as? InternetAddress)?.toUnicodeString() ?: address?.toString()
    return Letter(uid, display ?: if (outgoing) "未填写收件人" else "未知发件人",
        subject?.takeIf { it.isNotBlank() } ?: "无主题", sentDate?.time ?: receivedDate?.time ?: 0L,
        !isSet(Flags.Flag.SEEN), isSet(Flags.Flag.FLAGGED), slot = slot,
        messageId = (this as? IMAPMessage)?.messageID.orEmpty(),
        rawSize = size.toLong().takeIf { it > 0L }, rawSizeApprox = false)
}

internal fun loadFolderPage(ctx: Context, cache: Cache, account: Account, tab: MailTab, limit: Int, cursor: String?): FolderPage {
    tab.role()
    require(limit in 1..500)
    val key = cache.folderCredentials(account)
    if (account.oauth) return googleFolderPage(verifiedGoogle(ctx, account), account, tab, limit, cursor)
    return withRemoteFolder(account, key, tab) { scope, folder ->
        val anchor = scope.token(cursor)?.let { it.toLongOrNull()?.takeIf { uid -> uid in 1L..0xffffffffL } ?: changed() }
        val (messages, start) = folder.envelopePage(anchor, limit)
        val items = messages.reversed().map { message ->
            val uid = folder.getUID(message)
            if (uid !in 1L..0xffffffffL || (anchor != null && uid >= anchor)) changed()
            scope.item(message.folderLetter(tab, account.slot, uid), uid.toString())
        }
        FolderPage(items, if (start > 1) scope.cursor(items.last().mail.uid.toString()) else null)
    }
}

internal fun loadFolderBody(ctx: Context, cache: Cache, account: Account, tab: MailTab, item: FolderMessage): MailBody? {
    val role = tab.role()
    val key = cache.folderCredentials(account)
    if (account.oauth) {
        val gid = FolderScope(account, tab, role.label).id(item)
        return verifiedGoogle(ctx, account).folderBody(gid, role.label)
    }
    return withRemoteFolder(account, key, tab) { scope, folder ->
        val uid = item.mail.uid
        if (uid !in 1L..0xffffffffL || scope.id(item) != uid.toString()) changed()
        imapFolderBody(folder.getMessageByUID(uid) ?: changed())
    }
}

internal fun googleFolderPage(api: GoogleMail, account: Account, tab: MailTab, limit: Int, cursor: String?): FolderPage {
    val label = tab.role().label
    val scope = FolderScope(account, tab, label)
    val (rows, next) = api.folderHeaders(label, account.slot, limit, scope.token(cursor))
    return FolderPage(rows.map { (gid, mail) -> scope.item(mail, gid) }, next?.let(scope::cursor))
}

private fun <T> withWritableFolder(account: Account, key: String, tab: MailTab, action: (FolderScope, IMAPFolder) -> T): T =
    withMailStore(account.address, key) { store ->
        val entries = store.defaultFolder.list("*").map { folder ->
            FolderEntry(folder.fullName, (folder as IMAPFolder).attributes.orEmpty().toList())
        }
        val path = resolveFolderPath(tab, entries)
        val folder = store.getFolder(path) as IMAPFolder
        folder.open(Folder.READ_WRITE)
        try {
            val validity = folder.uidValidity
            if (validity !in 1L..0xffffffffL || folder.getUIDNotSticky() || folder.mode != Folder.READ_WRITE) changed()
            action(FolderScope(account, tab, path, validity), folder)
        } finally { val _ = runCatching { folder.close(false) } }
    }

internal data class FolderResult(val failed: Set<String>, val reason: String)

internal enum class FolderServerAction { READ, UNREAD, STAR, UNSTAR, TRASH, DELETE, RESTORE, UNSPAM }

internal fun runFolderAction(
    ctx: Context, stores: Accounts, accounts: List<Account>, tab: MailTab,
    items: List<FolderMessage>, action: FolderAction, progress: (Int) -> Unit
): FolderResult = runFolderServerAction(ctx, stores, accounts, tab, items, when (action) {
    FolderAction.READ -> FolderServerAction.READ
    FolderAction.UNREAD -> FolderServerAction.UNREAD
    FolderAction.STAR -> FolderServerAction.STAR
    FolderAction.UNSTAR -> FolderServerAction.UNSTAR
    FolderAction.TRASH -> FolderServerAction.TRASH
    FolderAction.DELETE -> FolderServerAction.DELETE
    FolderAction.RESTORE -> FolderServerAction.RESTORE
    FolderAction.UNSPAM -> FolderServerAction.UNSPAM
}, progress)

internal fun runFolderServerAction(
    ctx: Context, stores: Accounts, accounts: List<Account>, tab: MailTab,
    items: List<FolderMessage>, action: FolderServerAction, progress: (Int) -> Unit
): FolderResult {
    if (items.isEmpty()) return FolderResult(emptySet(), "")
    if (action == FolderServerAction.RESTORE && tab != MailTab.TRASH)
        return FolderResult(items.mapTo(mutableSetOf()) { it.key }, "请从回收站还原邮件")
    if (action == FolderServerAction.UNSPAM && tab != MailTab.SPAM)
        return FolderResult(items.mapTo(mutableSetOf()) { it.key }, "请从垃圾箱移回收件箱")
    val failed = mutableSetOf<String>()
    var reason = ""
    var done = 0
    for ((slot, group) in items.groupBy { it.mail.slot }) {
        fun failAll(message: String) {
            group.forEach { failed.add(it.key) }
            if (reason.isEmpty()) reason = message
        }
        val account = accounts.singleOrNull { it.slot == slot }
        if (account == null) { failAll("账户已变化，请刷新后重试"); continue }
        try {
            if (account.oauth) {
                val api = verifiedGoogle(ctx, account)
                val label = tab.role().label
                for (item in group) {
                    try {
                        val gid = FolderScope(account, tab, label).id(item)
                        when (action) {
                            FolderServerAction.READ -> api.setFlags(gid, unread = false, star = null)
                            FolderServerAction.UNREAD -> api.setFlags(gid, unread = true, star = null)
                            FolderServerAction.STAR -> api.setFlags(gid, unread = null, star = true)
                            FolderServerAction.UNSTAR -> api.setFlags(gid, unread = null, star = false)
                            FolderServerAction.TRASH -> api.trash(gid)
                            FolderServerAction.DELETE -> api.deleteForever(gid)
                            FolderServerAction.RESTORE -> api.untrash(gid)
                            FolderServerAction.UNSPAM -> api.notSpam(gid)
                        }
                        done++; progress(done)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failed.add(item.key); if (reason.isEmpty()) reason = e.folderHint() }
                }
            } else {
                val key = stores.db(slot).folderCredentials(account)
                withWritableFolder(account, key, tab) { scope, folder ->
                    for (item in group) {
                        try {
                            val id = scope.id(item)
                            val uid = id.toLongOrNull() ?: changed()
                            when (action) {
                                FolderServerAction.READ, FolderServerAction.UNREAD ->
                                    folder.setUidFlag(uid, Flags.Flag.SEEN, action == FolderServerAction.READ)
                                FolderServerAction.STAR, FolderServerAction.UNSTAR ->
                                    folder.setUidFlag(uid, Flags.Flag.FLAGGED, action == FolderServerAction.STAR)
                                FolderServerAction.TRASH ->
                                    folder.prepareMove(MoveTarget(MoveKind.TRASH, "", "回收站"))(uid)
                                FolderServerAction.DELETE -> folder.deleteUid(uid)
                                FolderServerAction.RESTORE, FolderServerAction.UNSPAM ->
                                    folder.moveUidTo(uid, "INBOX")
                            }
                            done++; progress(done)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failed.add(item.key); if (reason.isEmpty()) reason = e.folderHint() }
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failAll(e.folderHint()) }
    }
    return FolderResult(failed, reason)
}
