package app.shixin.mail

import com.sun.mail.smtp.SMTPSSLTransport
import com.sun.mail.smtp.SMTPTransport
import java.util.Properties
import javax.mail.Session
import javax.mail.URLName

// Test a candidate account configuration before saving: IMAP login + SMTP auth (no mail sent).
internal fun testAccountSettings(address:String,password:String,cfg:AccountSettings,checkSmtp:Boolean=true){
    require(validServerHost(cfg.imapHost)){"请填写收件服务器"}
    require(cfg.imapPort in 1..65535){"请填写正确的收件端口"}
    if(checkSmtp){
        require(validServerHost(cfg.smtpHost)){"请填写发件服务器"}
        require(cfg.smtpPort in 1..65535){"请填写正确的发件端口"}
    }
    // Pass the candidate settings explicitly instead of temporarily publishing them to
    // MailRouting, where background watchers could pick up unverified servers or clobber it.
    withMailStore(address,password,cfg){ store-> store.getFolder("INBOX") }
        if(checkSmtp){
            val host=cfg.smtpHost
            val ssl=cfg.smtpSecurity==MailSecurity.SSL
            val prefix=if(ssl) "mail.smtps" else "mail.smtp"
            val session=Session.getInstance(Properties().apply {
                setProperty("$prefix.ssl.checkserveridentity","true")
                setProperty("$prefix.ssl.protocols","TLSv1.3 TLSv1.2")
                setProperty("$prefix.auth","true")
                setProperty("$prefix.connectiontimeout","15000");setProperty("$prefix.timeout","20000")
                if(!ssl){setProperty("mail.smtp.starttls.enable","true");setProperty("mail.smtp.starttls.required","true")}
            })
            val secret=if(cfg.smtpKey.isNotBlank()) cfg.smtpKey else password
            val transport:SMTPTransport=if(ssl) SMTPSSLTransport(session,URLName("smtps",host,cfg.smtpPort,null,null,null))
                else SMTPTransport(session,URLName("smtp",host,cfg.smtpPort,null,null,null))
            try{ transport.connect(host,cfg.smtpPort,address,secret) } finally { val _ = runCatching { transport.close() } }
        }
}

// Persist account preferences into the account's encrypted metadata.
internal fun Cache.saveAccountSettings(address:String,cfg:AccountSettings,oauth:Boolean,expectedGeneration:String?=null){
    val encoded=cfg.encode(oauth,address)
    updateMeta{ meta ->
        // A deleted (or replaced) account must not be resurrected as a settings-only row.
        val ident=accountIdentity(meta)
        if(!settingsIdentityMatches(ident,address,oauth,expectedGeneration)) throw AccountChanged()
        for(key in encoded.keys()){ meta.put(key,encoded.opt(key)) }
    }
    MailRouting.put(address,AccountSettings.from(info(),address,oauth))
}

// Apply one typed UI field patch to the latest metadata so a delayed save can
// never overwrite credentials, sync cursors, or concurrent manual server edits.
// previous/current are captured inside the same slot lock as the write; the
// caller publishes the result to MailRouting as a post-save side effect.
internal fun Cache.saveAccountSettingsPatch(address:String,patch:SettingsPatch,oauth:Boolean,expectedGeneration:String?=null):SettingsPersisted{
    var previous:AccountSettings?=null
    var current:AccountSettings?=null
    updateMeta{ meta ->
        val ident=accountIdentity(meta)
        if(!settingsIdentityMatches(ident,address,oauth,expectedGeneration)) throw AccountChanged()
        val before=AccountSettings.from(meta,address,oauth)
        previous=before
        patch.writeTo(meta)
        current=AccountSettings.from(meta,address,oauth)
    }
    val latest=current ?: throw AccountChanged()
    return SettingsPersisted(previous ?: latest,latest,MailDataBus.version.value)
}
