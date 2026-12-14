package app.shixin.mail

import java.util.Base64
import java.util.Properties
import java.io.ByteArrayOutputStream
import javax.mail.Session
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMultipart

fun main() {
    System.loadLibrary("shixin")
    val mb=1024*1024
    check(AttachmentPolicy.incomingLimit()==12*mb)
    check(AttachmentPolicy.remaining(7L*mb,9,1)==mb)
    check(AttachmentPolicy.remaining(0,10,1)<0)
    check(AttachmentPolicy.remaining(8L*mb,1,0)==0)
    check(AttachmentPolicy.remaining(Long.MAX_VALUE,1,0)<0)
    val text="早上好！\nThis is an attachment. 🍃".toByteArray()
    val binary=ByteArray(500001){ (it % 251).toByte() }
    val files=listOf(MailFile(FileSpec("问候.txt","text/plain",text.size),text),
        MailFile(FileSpec("notes.dat","application/octet-stream",binary.size),binary),
        MailFile(FileSpec("notes.dat","application/octet-stream",0),byteArrayOf()))
    check(fileLabel("../目录/测试.png")=="测试.png")
    check(fileLabel("C:\\docs\\my\nnotes.txt")=="my_notes.txt")
    check(fileLabel("..")=="附件.bin")
    check(fileType("TEXT/PLAIN; charset=utf-8")=="text/plain")
    check(fileType("text/plain\nxyz")=="application/octet-stream")
    check(fileLabel("长".repeat(100)+".pdf").endsWith(".pdf"))
    check(binary.inputStream().use { it.readCapped(binary.size) }.contentEquals(binary))
    check(runCatching { binary.inputStream().use{it.readCapped(binary.size-1)} }.exceptionOrNull() is FileLimit)
    check(byteArrayOf().inputStream().readCapped(0).isEmpty())
    val s=Session.getInstance(Properties())
    val draft=Draft(to="r@example.org",bcc="b@example.org",subject="附件测试",files=files.map { it.spec })
    val from="sender@example.org"
    check(!Draft(files=draft.files).blank)
    check(runCatching{composeMime(s,from,draft)}.isFailure)
    check(runCatching{composeMime(s,from,draft,files.reversed())}.isFailure)
    check(runCatching{draft.copy(files=List(11){FileSpec("a.txt","text/plain",1)}).checked()}.isFailure)
    check(runCatching{draft.copy(files=listOf(FileSpec("a.txt","text/plain",8*mb+1))).checked()}.isFailure)
    val mime=composeMime(s,from,draft,files)
    check(mime.allRecipients.size==2)
    mime.removeHeader("Bcc")
    val bytes=ByteArrayOutputStream().also { mime.writeTo(it) }.toByteArray()
    val received=MimeMessage(s,bytes.inputStream())
    check(received.getHeader("Bcc")==null)
    val targets=imapFiles(received,"boxA")
    check(targets.map { it.name }==files.map { it.spec.name })
    check(targets.map { it.path }.toSet().size==3)
    for(i in files.indices) check(imapFileBytes(received,targets[i],"boxA",mb).contentEquals(files[i].bytes))
    check(runCatching{imapFileBytes(received,targets[0],"boxB",mb)}.isFailure)
    check(runCatching{imapFileBytes(received,targets[1],"boxA",mb/4)}.exceptionOrNull() is FileLimit)
    val gmailJson=String(gmailPayload(from,draft,files),Charsets.US_ASCII)
    check(gmailJson.startsWith("{\"raw\":\"") && gmailJson.endsWith("\"}"))
    val encoded=gmailJson.substringAfter(":\"").substringBefore('"')
    val gmail=MimeMessage(s,Base64.getUrlDecoder().decode(encoded).inputStream())
    check(gmail.getHeader("Bcc")!=null)
    check(imapFiles(gmail,"boxG").map { it.name }==targets.map { it.name })
    val nested=MimeMultipart("mixed").apply {
        addBodyPart(MimeBodyPart().apply { setContent(mime.content as MimeMultipart) })
    }
    val message=MimeMessage(s).apply { setContent(nested);saveChanges() }
    check(imapFiles(message,"A").map { it.path }==listOf(listOf(0,1),listOf(0,2),listOf(0,3)))
    println("Attachments OK: Rust/JNI, size limits, filenames, nested MIME, SMTP/Bcc and Gmail payload, byte round trips")
}
