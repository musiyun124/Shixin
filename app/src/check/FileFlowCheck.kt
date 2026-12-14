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
