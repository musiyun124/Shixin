package app.shixin.mail

import com.sun.mail.iap.Argument
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.protocol.BASE64MailboxEncoder
import com.sun.mail.imap.protocol.FLAGS
import com.sun.mail.imap.protocol.FetchResponse
import com.sun.mail.imap.protocol.IMAPProtocol
import com.sun.mail.imap.protocol.UID
import javax.mail.Flags
import javax.mail.Folder

private fun IMAPProtocol.destinations(): List<MoveTarget> {
    if (!hasCapability("MOVE")) throw MoveProblem("此邮箱不支持安全移动邮件（IMAP MOVE），请在网页邮箱中操作")
    val entries = list("", "*").orEmpty().mapNotNull { info ->
        val path = info.name ?: return@mapNotNull null
        val attributes = info.attrs.orEmpty().toList()
        if (!info.canOpen || path.isBlank() || attributes.any { it.equals("\\NonExistent", true) }) null
        else FolderEntry(path, attributes)
    }
    return imapTargets(entries)
}

internal fun imapDestinations(user: String, key: String): List<MoveTarget> = withReadInbox(user, key) { inbox ->
    val result = mutableListOf<MoveTarget>()
    inbox.doCommand { protocol -> result.addAll(protocol.destinations()) }
    result
}

private fun List<MoveTarget>.resolve(target: MoveTarget): String {
    val candidates = filter {
        if (target.kind != MoveKind.FOLDER && target.id.isEmpty()) it.kind == target.kind else it == target
    }
    val label = when (target.kind) {
        MoveKind.ARCHIVE -> "归档文件夹"
        MoveKind.TRASH -> "回收站"
        MoveKind.FOLDER -> "所选文件夹"
    }
    if (candidates.isEmpty()) throw MoveProblem("找不到${label}，请刷新后重新选择")
    val path = candidates.singleOrNull()?.id ?: throw MoveProblem("无法唯一确定${label}，请在网页邮箱中操作")
    if (path.isBlank() || path.equals("INBOX", true)) throw MoveProblem("请选择收件箱以外的文件夹")
    return path
}

private fun IMAPProtocol.checkSource(uid: Long): Flags {
    if (uid !in 1L..0xffffffffL) throw MoveProblem("邮件标识无效，请刷新收件箱")
    val items = Argument().writeAtom("UID").writeAtom("FLAGS")
    val responses = command("UID FETCH", Argument().writeNumber(uid).writeArgument(items))
    notifyResponseHandlers(responses)
    handleResult(responses.last())
    val message = responses.filterIsInstance<FetchResponse>().singleOrNull { it.getItem(UID::class.java)?.uid == uid }
        ?: throw MoveProblem("无法在收件箱中确认这封邮件，请刷新后重试")
    val flags = message.getItem(FLAGS::class.java) ?: throw MoveProblem("无法确认邮件状态，请刷新后重试")
    if (flags.contains(Flags.Flag.DELETED)) throw MoveProblem("这封邮件已被标记为删除，请刷新收件箱")
    return flags
}

internal fun IMAPFolder.checkWritableSource(validity: Long) {
    if (validity !in 1L..0xffffffffL || uidValidity != validity || getUIDNotSticky())
        throw MoveProblem("收件箱的邮件标识已变更或无效，请先刷新收件箱")
    if (mode != Folder.READ_WRITE) throw MoveProblem("收件箱为只读，无法修改邮件")
}

private fun IMAPProtocol.moveUid(uid: Long, path: String, remaining: String) {
    if (!hasCapability("MOVE")) throw MoveProblem("此邮箱不支持安全移动邮件（IMAP MOVE），请在网页邮箱中操作")
    val args = Argument().writeNumber(uid)
    if (supportsUtf8()) args.writeString(path, Charsets.UTF_8)
    else args.writeString(BASE64MailboxEncoder.encode(path))
    checkSource(uid)
    simpleCommand("UID MOVE", args)
    // Fetch from the selected mailbox again, bypassing JavaMail's local UID table.
    if (uid in fetchSequenceNumbers(uid, uid)) throw MoveProblem(remaining)
}

internal fun IMAPFolder.prepareMove(target: MoveTarget): (Long) -> Unit {
    val path = doCommand { it.destinations().resolve(target) } as String
    return { uid ->
        doCommand { protocol ->
            // JavaMail's moveUIDMessages returns UID mappings but sends MOVE by sequence number, not UID MOVE.
            protocol.moveUid(uid, path, "邮件仍在收件箱中，未能确认移动成功，请刷新后检查")
            Unit
        }
    }
}

// Move a message out of the currently opened folder to a known mailbox path such as INBOX.
internal fun IMAPFolder.moveUidTo(uid: Long, path: String) {
    if (path.isBlank()) throw MoveProblem("目标文件夹无效，请刷新后重试")
    doCommand { protocol ->
        protocol.moveUid(uid, path, "邮件仍在原文件夹中，未能确认移动成功，请刷新后检查")
    }
}

internal fun IMAPFolder.setUidFlag(uid: Long, flag: Flags.Flag, enabled: Boolean) {
    val name = when (flag) {
        Flags.Flag.SEEN -> "\\Seen"
        Flags.Flag.FLAGGED -> "\\Flagged"
        else -> error("Unsupported flag")
    }
    doCommand { protocol ->
        if (protocol.checkSource(uid).contains(flag) != enabled) {
            val args = Argument().writeNumber(uid).writeAtom(if (enabled) "+FLAGS.SILENT" else "-FLAGS.SILENT")
                .writeArgument(Argument().writeAtom(name))
            protocol.simpleCommand("UID STORE", args)
            if (protocol.checkSource(uid).contains(flag) != enabled)
                throw MoveProblem("未能确认邮件状态，请刷新收件箱核对")
        }
        Unit
    }
}

internal fun imapMove(user: String, key: String, validity: Long, uid: Long, target: MoveTarget) {
    withWriteInbox(user, key) { inbox ->
        inbox.checkWritableSource(validity)
        inbox.prepareMove(target)(uid)
    }
}

internal fun IMAPFolder.deleteUid(uid: Long) {
    val _ = doCommand { protocol -> protocol.deleteTargetUid(uid) }
}

internal fun IMAPProtocol.deleteTargetUid(uid: Long) {
    // Refuse before marking: a mailbox-wide expunge could remove other clients' deleted messages.
    if (!hasCapability("UIDPLUS")) throw MoveProblem("此邮箱不支持定向删除（UIDPLUS），请在网页邮箱中彻底删除")
    val _ = checkSource(uid)
    val args = Argument().writeNumber(uid).writeAtom("+FLAGS.SILENT")
        .writeArgument(Argument().writeAtom("\\Deleted"))
    simpleCommand("UID STORE", args)
    simpleCommand("UID EXPUNGE", Argument().writeNumber(uid))
    if (uid in fetchSequenceNumbers(uid, uid))
        throw MoveProblem("未能确认删除成功，请刷新后检查")
}
