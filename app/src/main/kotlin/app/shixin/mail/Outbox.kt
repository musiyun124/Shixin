package app.shixin.mail

import com.sun.mail.smtp.SMTPSSLTransport
import java.io.ByteArrayOutputStream
import java.util.Date
import java.util.Properties
import java.util.UUID
import javax.mail.Message.RecipientType
import javax.mail.Session
import javax.mail.URLName
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource
import javax.activation.DataHandler
import javax.mail.Part

internal data class Draft(
    val id:String = UUID.randomUUID().toString(), val to:String="", val cc:String="", val bcc:String="",
    val subject:String="", val body:String="", val parent:String="", val uncertain:Boolean=false,
    val files:List<FileSpec> = emptyList()
) {
    val blank get() = files.isEmpty() && listOf(to,cc,bcc,subject,body).all { it.isBlank() }
}
private val separators = Regex("[,;，；]")
private val unsafeHeader = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")
private val mailbox = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:[.][A-Za-z0-9-]+)+")
internal fun addresses(raw:String):List<String> {
    require(!unsafeHeader.containsMatchIn(raw))
    if(raw.isBlank()) return emptyList()
    return raw.split(separators).map { part ->
        val s=part.trim(); require(s.length<=254 && mailbox.matches(s))
        InternetAddress(s,true).validate(); s
    }
}
internal fun Draft.checked():Draft {
    require(!unsafeHeader.containsMatchIn(subject) && subject.length<=300 && (body.isNotBlank() || files.isNotEmpty()))
    if (files.isNotEmpty()) validateFiles(files)
    val tos=addresses(to);val copies=addresses(cc);val hidden=addresses(bcc)
    val all=tos+copies+hidden
    require(tos.isNotEmpty() && all.size<=50 && all.distinctBy { it.lowercase() }.size==all.size)
    return copy(to=tos.joinToString(", "),cc=copies.joinToString(", "),bcc=hidden.joinToString(", "),subject=subject.trim())
}
internal fun replyAddress(raw:String):String = runCatching {
    val single = InternetAddress.parseHeader(raw,true).single()
    require(!single.isGroup); addresses(single.address).single()
}.getOrDefault("")
internal fun subjectFor(title:String, forward:Boolean):String {
    val s=title.replace(unsafeHeader," ").trim()
    val prefix=if(forward)"Fwd:" else "Re:"
    return (if(s.startsWith(prefix,true))s else "$prefix $s").take(300)
}
internal fun composeMime(session:Session,from:String,draft:Draft,attachments:List<MailFile> = emptyList()):MimeMessage {
    val d=draft.checked()
    require(attachments.map { it.spec } == d.files)
    return MimeMessage(session).apply {
        setFrom(InternetAddress(addresses(from).single(),true))
        setRecipients(RecipientType.TO, d.to)
        if (d.cc.isNotEmpty()) setRecipients(RecipientType.CC,d.cc)
        if (d.bcc.isNotEmpty()) setRecipients(RecipientType.BCC,d.bcc)
        setSubject(d.subject,"UTF-8")
        if (Regex("<[!-~]{1,240}@[!-~]{1,240}>").matches(d.parent) && d.parent.count{it=='<'}==1 && d.parent.count{it=='>'}==1) {
            setHeader("In-Reply-To", d.parent);setHeader("References", d.parent)
        }
        sentDate=Date()
        if (attachments.isEmpty()) setText(d.body,"UTF-8") else {
            val parts = MimeMultipart("mixed")
            parts.addBodyPart(MimeBodyPart().apply { setText(d.body,"UTF-8") })
            attachments.forEach { file ->
                parts.addBodyPart(MimeBodyPart().apply {
                    dataHandler = DataHandler(ByteArrayDataSource(file.bytes, file.spec.mime))
                    disposition = Part.ATTACHMENT
                    fileName = file.spec.name
                    setHeader("Content-Transfer-Encoding", "base64")
                })
            }
            setContent(parts)
        }
        saveChanges()
    }
}
internal fun gmailPayload(from:String,draft:Draft,attachments:List<MailFile> = emptyList()):ByteArray {
    val mime=composeMime(Session.getInstance(Properties()),from,draft,attachments)
    // Gmail derives its envelope from the To, Cc and Bcc headers of the raw message.
    val out = ByteArrayOutputStream()
    out.write("{\"raw\":\"".toByteArray())
    java.util.Base64.getUrlEncoder().withoutPadding().wrap(out).use { mime.writeTo(it) }
    out.write("\"}".toByteArray())
    return out.toByteArray()
}
internal fun smtpSend(from:String,password:String,draft:Draft,attachments:List<MailFile> = emptyList()){
    val host=when(from.substringAfterLast('@').lowercase()){
        "qq.com"->"smtp.qq.com"; "163.com"->"smtp.163.com"; "gmail.com"->"smtp.gmail.com"; else->error("Unsupported mail provider")
    }
    val session=Session.getInstance(Properties().apply {
        setProperty("mail.smtps.ssl.checkserveridentity","true")
        setProperty("mail.smtps.ssl.protocols","TLSv1.3 TLSv1.2")
        setProperty("mail.smtps.auth","true")
        setProperty("mail.smtps.connectiontimeout","15000");setProperty("mail.smtps.timeout","30000")
        setProperty("mail.smtps.writetimeout","30000");setProperty("mail.smtps.quitwait","false")
        setProperty("mail.smtps.sendpartial","false")
    })
    val mail=composeMime(session,from,draft,attachments)
    val envelope=mail.allRecipients
    mail.removeHeader("Bcc")
    val transport=SMTPSSLTransport(session,URLName("smtps",host,465,null,null,null))
    try { transport.connect(host,465,from,password); transport.sendMessage(mail,envelope) }
    finally { runCatching { transport.close() } }
}
