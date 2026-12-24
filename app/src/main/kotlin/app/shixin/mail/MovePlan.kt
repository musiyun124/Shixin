package app.shixin.mail

internal enum class MoveKind { ARCHIVE, TRASH, FOLDER }
internal data class MoveTarget(val kind: MoveKind, val id: String, val title: String)
internal data class FolderEntry(val path: String, val attributes: List<String>)
internal class MoveProblem(val hint: String) : Exception(hint)
internal val archiveTarget = MoveTarget(MoveKind.ARCHIVE, "", "归档")
internal val trashTarget = MoveTarget(MoveKind.TRASH, "", "回收站")

private val nonTargets = setOf("\\noselect", "\\nonexistent", "\\inbox", "\\drafts", "\\sent", "\\junk", "\\flagged", "\\important")
private val reservedNames = setOf("sent", "sent items", "sent mail", "drafts", "junk", "spam", "已发送", "已发出", "草稿箱", "垃圾邮件")
private val trashNames = setOf("trash", "deleted items", "deleted messages", "已删除", "已删除邮件", "废纸篓", "垃圾箱")
private val archiveNames = setOf("archive", "archives", "归档", "归档邮件", "邮件归档")

internal fun usableFolderName(name: String) = name.isNotBlank() && name.none {
    it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
}

// Prefer server roles. Only fall back to complete, well-known mailbox names.
// A subfolder such as Work/Trash must never be selected as the system trash.
internal fun imapTargets(entries: List<FolderEntry>): List<MoveTarget> {
    val typed = entries.mapNotNull { (path, attrs) ->
        val name = path.lowercase()
        val flags = attrs.map { it.lowercase() }.toSet()
        if (!usableFolderName(path) || name == "inbox" || flags.any { it in nonTargets }) return@mapNotNull null
        val trash = "\\trash" in flags
        val archive = "\\archive" in flags
        if (trash && archive) return@mapNotNull null
        val role = when {
            trash -> MoveKind.TRASH
            archive -> MoveKind.ARCHIVE
            "\\all" in flags || name in reservedNames -> return@mapNotNull null
            name in trashNames -> MoveKind.TRASH
            name in archiveNames -> MoveKind.ARCHIVE
            else -> MoveKind.FOLDER
        }
        MoveTarget(role, path, path) to (trash || archive)
    }
    val special = typed.filter { it.second }.map { it.first.kind }.toSet()
    return typed.filter { it.second || it.first.kind !in special }.map { it.first }.distinct()
}

internal data class GoogleChange(val trash: Boolean, val add: List<String>, val remove: List<String>)
internal fun googleChange(target: MoveTarget): GoogleChange = when (target.kind) {
    MoveKind.ARCHIVE -> GoogleChange(false, emptyList(), listOf("INBOX"))
    MoveKind.TRASH -> GoogleChange(true, emptyList(), emptyList())
    MoveKind.FOLDER -> {
        require(target.id.isNotBlank() && target.id !in setOf("INBOX", "TRASH", "SPAM"))
        GoogleChange(false, listOf(target.id), listOf("INBOX"))
    }
}

internal fun googleMoveConfirmed(target: MoveTarget, labels: Set<String>): Boolean {
    if ("INBOX" in labels || "SPAM" in labels) return false
    return when (target.kind) {
        MoveKind.TRASH -> "TRASH" in labels
        MoveKind.ARCHIVE -> "TRASH" !in labels
        MoveKind.FOLDER -> target.id in labels && "TRASH" !in labels
    }
}

internal fun checkMoveOwner(account: Account, mail: Letter, slot: Int, user: String, oauth: Boolean, generation: String? = null) {
    if (slot != account.slot || mail.slot != slot || mail.uid !in 1L..0xffffffffL ||
        !account.address.equals(user, true) || user.isBlank() || account.oauth != oauth ||
        (generation != null && generation != account.generation) ||
        account.messages.none { it == mail }) throw MoveProblem("账户或邮件已变化，请返回收件箱刷新")
}

internal fun moveAndCommit(remote: () -> Unit, local: () -> Unit) {
    remote()
    try { local() } catch (_: Exception) {
        throw MoveProblem("服务器已移动邮件，本地缓存未更新，请刷新后核对")
    }
}
