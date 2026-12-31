package app.shixin.mail

import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

// Only entries loaded from the vault (or a successful commit) have a stored source.
internal data class EditDraft(val account: Account, val draft: Draft, val persisted: Boolean = false)
internal fun Draft.serialize():String = JSONObject().put("to",to).put("cc",cc).put("bcc",bcc)
    .put("subject",subject).put("body",body).put("parent",parent).put("pending",uncertain)
    .put("files", org.json.JSONArray().apply {
        files.forEach { file -> put(JSONObject().put("id",file.id).put("name",file.name)
            .put("mime",file.mime).put("size",file.size)) }
    }).toString()
internal fun parseDraft(id:String,data:String):Draft {
    val o=JSONObject(data)
    val attachments=if(o.has("files")) o.getJSONArray("files") else org.json.JSONArray()
    val files=List(attachments.length()) { index ->
        val f=attachments.getJSONObject(index)
        FileSpec(f.getString("name"),f.getString("mime"),f.getInt("size"),f.getString("id"))
    }
    return Draft(id,o.optString("to"),o.optString("cc"),o.optString("bcc"),o.optString("subject"),
        o.optString("body"),o.optString("parent"),o.optBoolean("pending"),files)
}
internal fun LocalVault.drafts(account:Account) = refs(account.owner, LocalVault.DRAFT).mapNotNull { id ->
    val data=read(account.owner,LocalVault.DRAFT,id) ?: return@mapNotNull null
    EditDraft(account, parseDraft(id, data), persisted = true)
}
internal fun LocalVault.storeDraft(account:Account,d:Draft) {
    write(account.owner, LocalVault.DRAFT,d.id,d.serialize())
}
internal fun LocalVault.dropDraft(account:Account,d:Draft) {
    atomic {
        removeKind(account.owner, d.fileKind)
        delete(account.owner,LocalVault.DRAFT,d.id)
    }
}
internal fun respond(mail:Letter,forward:Boolean): Draft {
    val text=mail.body.orEmpty()
    val title=subjectFor(mail.title,forward)
    if(forward) return Draft(subject=title,body="\n\n-------- 转发的邮件 --------\n发件人：${mail.from}\n主题：${mail.title}\n\n$text")
    // Older cache entries only carry From. Always show the resolved destination before sending.
    val to=replyAddress(mail.replyTo.ifBlank { mail.from })
    val quote=if(text.isBlank()) "" else "\n\n${oneLine(mail.from)} 写道：\n"+text.lineSequence().joinToString("\n"){"> $it"}
    return Draft(to=to,subject=title,body=quote,parent=mail.messageId)
}
internal class SendRejected(val status:Int):Exception()
internal fun sendGoogle(account:Account,token:String,d:Draft,attachments:List<MailFile>) {
    require(account.oauth && GoogleMail(token).address().equals(account.address,true))
    val payload=gmailPayload(account.address,d,attachments)
    val c=URL("https://gmail.googleapis.com/gmail/v1/users/me/messages/send").openConnection() as HttpsURLConnection
    try {
        c.instanceFollowRedirects=false; c.useCaches=false; c.connectTimeout=15000; c.readTimeout=30000
        c.requestMethod="POST"; c.doOutput=true; c.setFixedLengthStreamingMode(payload.size)
        c.setRequestProperty("Content-Type","application/json; charset=utf-8")
        c.setRequestProperty("Authorization","Bearer $token")
        c.outputStream.use { it.write(payload) }
        if (c.responseCode !in 200..299) throw SendRejected(c.responseCode)
    } finally { c.disconnect() }
}
