package app.shixin.mail

import java.util.Base64
import org.json.JSONObject

// Offline fixtures only. The JVM harness injects an in-memory database and a Gson adapter.
fun main() {
    System.loadLibrary("shixin")
    val a = Account(0,"first@example.org",false,0,emptyList())
    val b = a.copy(slot=1,address="second@example.org")
    val vault = LocalVault()
    val old = parseDraft("old", """{"to":"user@example.org","subject":"旧版","body":"旧正文"}""")
    check(old.files.isEmpty() && old.body=="旧正文" && !old.uncertain)
    val payload = ByteArray(2*192*1024+19) { (it%233).toByte() }
    val first = MailFile(FileSpec("旅行照片.jpg","image/jpeg",payload.size),payload)
    val second = MailFile(FileSpec("旅行照片.jpg","image/jpeg",2),byteArrayOf(1,2))
    val draft = Draft(to="user@example.org",body="附件测试")
    val next = draft.copy(files=listOf(first.spec,second.spec))
    vault.changeDraftFiles(a,draft,next,listOf(first,second))
    check(vault.drafts(a).single().draft == next)
    check(vault.refs(a.owner,next.fileKind).size == 4)
    check(vault.loadDraftFiles(a,next).first().bytes.contentEquals(payload))
    check(vault.drafts(b).isEmpty())
    check(runCatching { vault.loadDraftFiles(b,next) }.exceptionOrNull() is FileUnavailable)
    vault.changeDraftFiles(b,draft,next,listOf(first,second))
    val reduced = next.copy(files=listOf(second.spec))
    vault.changeDraftFiles(a,next,reduced,emptyList())
    check(vault.refs(a.owner,next.fileKind).size==1)
    check(vault.loadDraftFiles(a,reduced).single().bytes.contentEquals(byteArrayOf(1,2)))
    vault.delete(a.owner,reduced.fileKind,vault.refs(a.owner,reduced.fileKind).single())
    check(runCatching { vault.loadDraftFiles(a,reduced) }.exceptionOrNull() is FileUnavailable)
    vault.dropDraft(a,reduced)
    check(vault.drafts(a).isEmpty())
    check(vault.loadDraftFiles(b,next).first().bytes.contentEquals(payload))
    vault.dropDraft(b,next)
    check(vault.refs(b.owner,next.fileKind).isEmpty() && vault.drafts(b).isEmpty())
    println("Draft files: legacy, chunk round-trip, same names, removal, missing block and per-account isolation OK (mock vault)")

    // Cross-account compose switch: move draft content and attachments atomically.
    val c = Account(3,"move-source@example.org",false,0,emptyList())
    val d = Account(4,"move-target@example.org",false,0,emptyList())
    val movedDraft = Draft(to="user@example.org",cc="cc@example.org",bcc="bcc@example.org",
        subject="迁移主题",body="迁移正文",parent="<message@example.org>",uncertain=true)
    val storedFile = MailFile(FileSpec("已存附件.txt","text/plain",5),"hello".toByteArray())
    val pendingFile = MailFile(FileSpec("待存附件.bin","application/octet-stream",4),byteArrayOf(1,2,3,4))
    val storedOnly = movedDraft.copy(files=listOf(storedFile.spec))
    vault.changeDraftFiles(c,movedDraft,storedOnly,listOf(storedFile))
    val fullDraft = storedOnly.copy(files=listOf(storedFile.spec,pendingFile.spec))
    vault.moveDraft(c,d,fullDraft,listOf(pendingFile))
    check(vault.drafts(c).isEmpty() && vault.refs(c.owner,fullDraft.fileKind).isEmpty())
    check(vault.drafts(d).single().draft==fullDraft)
    check(vault.refs(d.owner,fullDraft.fileKind).size==2)
    check(vault.loadDraftFiles(d,fullDraft).map { it.bytes.toList() }
        ==listOf(storedFile.bytes.toList(),pendingFile.bytes.toList()))
    check(runCatching { vault.loadDraftFiles(c,fullDraft) }.exceptionOrNull() is FileUnavailable)

    // Missing source block rolls back completely: old draft/files stay, target stays clean.
    val e = Account(5,"move-source2@example.org",false,0,emptyList())
    val f = Account(6,"move-target2@example.org",false,0,emptyList())
    val failBase = Draft(to="x@example.org",body="失败不丢失")
    val big = MailFile(FileSpec("大附件.bin","application/octet-stream",192*1024+7),
        ByteArray(192*1024+7){ (it%17).toByte() })
    val failDraft = failBase.copy(files=listOf(big.spec))
    vault.changeDraftFiles(e,failBase,failDraft,listOf(big))
    val sourceRefs = vault.refs(e.owner,failDraft.fileKind)
    check(sourceRefs.size==2)
    vault.delete(e.owner,failDraft.fileKind,sourceRefs.last())
    check(runCatching { vault.moveDraft(e,f,failDraft) }.exceptionOrNull() is FileUnavailable)
    check(vault.drafts(e).single().draft==failDraft)
    check(vault.refs(e.owner,failDraft.fileKind).single()==sourceRefs.first())
    check(vault.drafts(f).isEmpty() && vault.refs(f.owner,failDraft.fileKind).isEmpty())

    // Moving an emptied draft cleans both owners instead of leaving an orphan copy.
    val g = Account(7,"blank-source@example.org",false,0,emptyList())
    val h = Account(8,"blank-target@example.org",false,0,emptyList())
    val blankBase = Draft(to="x@example.org",body="将被清空")
    val blankFile = MailFile(FileSpec("清理.bin","application/octet-stream",2),byteArrayOf(7,8))
    val blankStored = blankBase.copy(files=listOf(blankFile.spec))
    vault.changeDraftFiles(g,blankBase,blankStored,listOf(blankFile))
    val blankDraft = blankBase.copy(to="",body="",files=emptyList())
    check(blankDraft.blank)
    vault.moveDraft(g,h,blankDraft)
    check(vault.drafts(g).isEmpty() && vault.refs(g.owner,blankStored.fileKind).isEmpty())
    check(vault.drafts(h).isEmpty() && vault.refs(h.owner,blankStored.fileKind).isEmpty())

    // A failed account switch restores the pre-switch stored draft and files,
    // even when the edited draft was blank or contained pending attachments.
    val rSource = Account(9,"rollback-source@example.org",false,0,emptyList())
    val rTarget = Account(10,"rollback-target@example.org",false,0,emptyList())
    val rOriginal = Draft(to="keep@example.org",subject="原稿",body="原始正文")
    val rBytes = "原附件".toByteArray()
    val rStored = MailFile(FileSpec("原附件.txt","text/plain",rBytes.size),rBytes)
    val rStoredDraft = rOriginal.copy(files=listOf(rStored.spec))
    vault.changeDraftFiles(rSource,rOriginal,rStoredDraft,listOf(rStored))
    val backupData = vault.read(rSource.owner,LocalVault.DRAFT,rStoredDraft.id)
    check(backupData!=null)
    val backupDraft = parseDraft(rStoredDraft.id,backupData!!)
    val backupFiles = vault.loadDraftFiles(rSource,backupDraft)
    val blankSnapshot = rOriginal.copy(to="",subject="",body="")
    check(blankSnapshot.blank)
    vault.moveDraft(rSource,rTarget,blankSnapshot)
    check(vault.drafts(rSource).isEmpty() && vault.refs(rSource.owner,blankSnapshot.fileKind).isEmpty())
    check(vault.drafts(rTarget).isEmpty() && vault.refs(rTarget.owner,blankSnapshot.fileKind).isEmpty())
    vault.commitDraft(rSource,emptyList(),backupDraft,backupFiles)
    vault.dropDraft(rTarget,blankSnapshot)
    check(vault.drafts(rSource).single().draft==rStoredDraft)
    check(vault.loadDraftFiles(rSource,rStoredDraft).single().bytes.contentEquals(rBytes))
    check(vault.drafts(rTarget).isEmpty() && vault.refs(rTarget.owner,rStoredDraft.fileKind).isEmpty())

    val rPending = MailFile(FileSpec("待存.bin","application/octet-stream",3),byteArrayOf(1,2,3))
    val editedSnapshot = rStoredDraft.copy(body="编辑中",files=listOf(rStored.spec,rPending.spec))
    vault.moveDraft(rSource,rTarget,editedSnapshot,listOf(rPending))
    check(vault.drafts(rTarget).single().draft==editedSnapshot)
    vault.commitDraft(rSource,emptyList(),backupDraft,backupFiles)
    vault.dropDraft(rTarget,editedSnapshot)
    check(vault.drafts(rSource).single().draft==rStoredDraft)
    check(vault.refs(rSource.owner,rStoredDraft.fileKind).size==1)
    check(vault.loadDraftFiles(rSource,rStoredDraft).single().bytes.contentEquals(rBytes))
    check(vault.drafts(rTarget).isEmpty() && vault.refs(rTarget.owner,editedSnapshot.fileKind).isEmpty())

    val inline = byteArrayOf(-5,-1,0,5)
    val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(inline)
    val root=JSONObject("""{"mimeType":"multipart/mixed","parts":[
      {"mimeType":"text/plain","body":{"size":3,"data":"YWJj"}},
      {"mimeType":"multipart/related","parts":[{"filename":"说明.txt","mimeType":"text/plain","body":{"size":4,"data":"$encoded"}}]},
      {"mimeType":"application/pdf","filename":"资料.pdf","body":{"attachmentId":"g-one","size":987}},
      {"mimeType":"application/octet-stream","headers":[{"name":"Content-Disposition","value":"attachment"}],"body":{"size":0}}
    ]}""")
    val rows = googleFiles(root,"message1")
    check(rows.size==3 && rows[0].path==listOf(1,0))
    check(rows[1].partId=="g-one" && rows[1].size==987L)
    check(rows[2].name.isNotBlank())
    val content=inlineGoogleFile(root,"message1",rows.first())
    check(decodeGoogleFile(content,4,4).contentEquals(inline))
    check(runCatching{ inlineGoogleFile(root,"message2",rows.first()) }.exceptionOrNull() is FileUnavailable)
    check(runCatching{ inlineGoogleFile(root,"message1",rows[1]) }.exceptionOrNull() is FileUnavailable)
    check(runCatching{ decodeGoogleFile(content,4,3) }.exceptionOrNull() is FileLimit)
    check(runCatching{ decodeGoogleFile(content,5,20) }.exceptionOrNull() is FileUnavailable)
    check(decodeGoogleFile(inlineGoogleFile(root,"message1",rows[2]),0,16).isEmpty())
    check("data" !in attachmentFields() && "attachmentId" in attachmentFields())
    println("Gmail file fixtures: nested, separate ID, inline URL-safe data, zero-length, size mismatch and source isolation OK")
}
