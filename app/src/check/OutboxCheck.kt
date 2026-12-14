package app.shixin.mail
import java.util.Properties
import java.util.Base64
import javax.mail.Session
import javax.mail.Message.RecipientType
import javax.mail.internet.MimeMessage
fun main(){
    val draft=Draft(to="reader@example.org；user@example.com", cc="member@example.org",bcc="other@example.org",subject="试试中文",body="早上好！\n第二行。", parent="<message123@example.org>")
    val from="sender@example.org"
    val s=Session.getInstance(Properties())
    check(addresses(draft.to).size==2)
    check(replyAddress("\"Test Team\" <test@example.org>")=="test@example.org")
    check(replyAddress("first@example.org,second@example.org")=="")
    check(subjectFor("Re: 原文",false)=="Re: 原文")
    check(subjectFor("原文",true)=="Fwd: 原文")
    check(runCatching { draft.copy(to="someone").checked() }.isFailure)
    check(runCatching { draft.copy(subject="标题\r\nX-Extra: 1").checked() }.isFailure)
    check(runCatching { draft.copy(bcc="MEMBER@example.org").checked() }.isFailure)
    check(runCatching { draft.copy(body="   ").checked() }.isFailure)
    val msg=composeMime(s,from,draft);val recipients=msg.allRecipients
    check(recipients.size==4);msg.removeHeader("Bcc");check(msg.getHeader("Bcc")==null)
    check(msg.getHeader("In-Reply-To").single()==draft.parent)
    val json=String(gmailPayload(from,draft), Charsets.US_ASCII)
    val encoded=json.removePrefix("{\"raw\":\"").removeSuffix("\"}")
    val decoded=MimeMessage(s,Base64.getUrlDecoder().decode(encoded).inputStream())
    check(decoded.subject==draft.subject)
    check(decoded.getRecipients(RecipientType.BCC).single().toString()==draft.bcc)
    check((decoded.content as String).replace("\r\n","\n").trim()==draft.body)
    println("Outbox 15 checks OK (local only)")
}
