package app.shixin.mail

import com.sun.mail.smtp.SMTPSSLTransport
import com.sun.mail.smtp.SMTPTransport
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
        val cfg=MailRouting.of(from)
        val nick=cfg.senderNick.trim()
        setFrom(if (nick.isNotEmpty()) InternetAddress(addresses(from).single(),nick,"UTF-8") else InternetAddress(addresses(from).single(),true))
        setRecipients(RecipientType.TO, d.to)
        if (d.cc.isNotEmpty()) setRecipients(RecipientType.CC,d.cc)
        val bcc=when{ d.bcc.isEmpty() && !cfg.bccSelf -> ""; d.bcc.isEmpty() -> from; cfg.bccSelf -> d.bcc+","+from; else -> d.bcc }
        if (bcc.isNotEmpty()) setRecipients(RecipientType.BCC,bcc)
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
    smtpSendWith(from,password,from,draft,attachments,MailRouting.of(from))
}

internal fun smtpSendWith(from:String,password:String,login:String,draft:Draft,attachments:List<MailFile>,cfg:AccountSettings){
    val host=cfg.smtpHost.ifBlank{AccountSettings.defaults(from).smtpHost.ifBlank{error("Unsupported mail provider")}}
    val ssl=cfg.smtpSecurity==MailSecurity.SSL
    val prefix=if(ssl) "mail.smtps" else "mail.smtp"
    val session=Session.getInstance(Properties().apply {
        setProperty("$prefix.ssl.checkserveridentity","true")
        setProperty("$prefix.ssl.protocols","TLSv1.3 TLSv1.2")
        setProperty("$prefix.auth","true")
        setProperty("$prefix.connectiontimeout","15000");setProperty("$prefix.timeout","30000")
        setProperty("$prefix.writetimeout","30000");setProperty("$prefix.quitwait","false")
        setProperty("$prefix.sendpartial","false")
        if(!ssl){setProperty("mail.smtp.starttls.enable","true");setProperty("mail.smtp.starttls.required","true")}
    })
    val mail=composeMime(session,from,draft,attachments)
    val envelope=mail.allRecipients
    mail.removeHeader("Bcc")
    val secret=if(cfg.smtpKey.isNotBlank()) cfg.smtpKey else password
    val transport:SMTPTransport=if(ssl) SMTPSSLTransport(session,URLName("smtps",host,cfg.smtpPort,null,null,null))
        else SMTPTransport(session,URLName("smtp",host,cfg.smtpPort,null,null,null))
    try { transport.connect(host,cfg.smtpPort,login,secret); transport.sendMessage(mail,envelope) }
    finally { runCatching { transport.close() } }
}
