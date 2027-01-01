package app.shixin.mail

import com.fasterxml.jackson.core.JsonFactoryBuilder
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadFeature
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

// Only entries loaded from the vault (or a successful commit) have a stored source.
internal data class EditDraft(val account: Account, val draft: Draft, val persisted: Boolean = false)
internal fun Draft.serialize():String = JSONObject().put("to",to).put("cc",cc).put("bcc",bcc)
    .put("subject",subject).put("body",body).put("parent",parent).put("pending",uncertain)
    .put("deliveryAttempt",deliveryAttempt).put("accepted",accepted)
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
        o.optString("body"),o.optString("parent"),o.optBoolean("pending") || o.optBoolean("accepted"),files,
        o.optString("deliveryAttempt"),o.optBoolean("accepted"))
}
internal fun LocalVault.drafts(account:Account) = refs(account.owner, LocalVault.DRAFT).mapNotNull { id ->
    val data=read(account.owner,LocalVault.DRAFT,id) ?: return@mapNotNull null
    EditDraft(account, parseDraft(id, data), persisted = true)
}
internal fun LocalVault.storeDraft(account:Account,d:Draft) {
    write(account.owner, LocalVault.DRAFT,d.id,d.serialize())
}
internal fun DraftRows.dropDraft(account:Account,d:Draft) {
    atomic {
        DeliveryClaims.checkEditable(account,d)
        val stored = read(account.owner, LocalVault.DRAFT, d.id) ?: throw DraftVersionChanged()
        if (parseDraft(d.id, stored) != d) throw DraftVersionChanged()
        removeKind(account.owner, d.fileKind)
        delete(account.owner,LocalVault.DRAFT,d.id)
    }
}
internal fun LocalVault.dropDraft(account:Account,d:Draft) = VaultDraftRows(this).dropDraft(account,d)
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

private val deliveryJsonFactory = JsonFactoryBuilder()
    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
    .build()

// A successful HTTP status alone is not a Gmail Message acknowledgement. Proxies,
// empty/truncated bodies and malformed responses must all remain unknown.
internal fun confirmGoogleAcceptance(status: Int, response: () -> String) {
    if (status in setOf(400, 401, 403, 404, 405, 413, 415, 422)) {
        throw DeliveryNotSubmitted(SendRejected(status))
    }
    if (status !in 200..299) throw SendRejected(status)
    deliveryJsonFactory.createParser(response()).use { parser ->
        check(parser.nextToken() == JsonToken.START_OBJECT)
        var hasId = false
        while (true) {
            val token = parser.nextToken()
            if (token == JsonToken.END_OBJECT) break
            check(token == JsonToken.FIELD_NAME)
            val field = parser.currentName()
            val value = checkNotNull(parser.nextToken())
            when (field) {
                "id" -> {
                    check(value == JsonToken.VALUE_STRING && !parser.getText().isNullOrBlank())
                    hasId = true
                }
                "error" -> error("Conflicting Gmail acknowledgement")
                else -> { val _ = parser.skipChildren() }
            }
        }
        check(hasId && parser.nextToken() == null)
    }
}

internal fun sendGoogle(
    account: Account, token: String, d: Draft, attachments: List<MailFile>,
    cfg: AccountSettings = MailRouting.of(account.address), canSubmit: () -> Boolean = { true }
) {
    DeliveryDeadline().use { deadline ->
        val (payload, c) = beforeSubmission {
            require(account.oauth)
            val profile = URL("https://gmail.googleapis.com/gmail/v1/users/me/profile").openConnection() as HttpsURLConnection
            try {
                profile.sslSocketFactory = DeliverySslSocketFactory(deadline)
                profile.instanceFollowRedirects = false
                profile.useCaches = false
                profile.connectTimeout = 15_000
                profile.readTimeout = 30_000
                profile.setRequestProperty("Authorization", "Bearer $token")
                if (profile.responseCode != 200) throw SendRejected(profile.responseCode)
                val data = profile.inputStream.use { String(it.readCapped(64 * 1024), Charsets.UTF_8) }
                require(JSONObject(data).getString("emailAddress").equals(account.address, true))
            } finally { try { profile.disconnect() } catch (_: Exception) { } }
            deadline.check()
            gmailPayload(account.address, d, attachments, cfg) to
                (URL("https://gmail.googleapis.com/gmail/v1/users/me/messages/send").openConnection() as HttpsURLConnection)
        }
        try {
            beforeSubmission {
                c.sslSocketFactory = DeliverySslSocketFactory(deadline)
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty("Authorization", "Bearer $token")
                c.setFixedLengthStreamingMode(payload.size)
                deadline.check()
                if (!canSubmit()) throw SenderChangedException()
            }
            // getOutputStream may already send headers/body. Only an explicit
            // Gmail rejection can prove non-submission after this boundary.
            c.outputStream.use { it.write(payload) }
            confirmGoogleAcceptance(c.responseCode) {
                c.inputStream.use { it.readCapped(64 * 1024).decodeToString(throwOnInvalidSequence = true) }
            }
        } finally { try { c.disconnect() } catch (_: Exception) { } }
    }
}
