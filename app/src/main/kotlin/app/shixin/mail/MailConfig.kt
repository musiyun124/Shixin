package app.shixin.mail

import org.json.JSONObject

// Per-account mail server configuration and preferences, stored inside the account's
// encrypted metadata (Cache.info) and published to MailRouting for the mail workers.
internal enum class MailSecurity(val id: String, val label: String) {
    SSL("ssl", "SSL/TLS"), STARTTLS("starttls", "STARTTLS");
    companion object {
        fun from(id: String?): MailSecurity = entries.firstOrNull { it.id == id } ?: SSL
    }
}

internal data class AccountSettings(
    val accountName: String = "",
    val senderNick: String = "",
    val bccSelf: Boolean = false,
    val autoCache: Boolean = true,
    val imapHost: String = "",
    val imapPort: Int = 0,
    val imapSecurity: MailSecurity = MailSecurity.SSL,
    val imapPrefix: String = "",
    val smtpHost: String = "",
    val smtpPort: Int = 0,
    val smtpSecurity: MailSecurity = MailSecurity.SSL,
    val smtpKey: String = ""
) {
    fun encode(oauth: Boolean, address: String): JSONObject {
        val d = defaults(address)
        return JSONObject()
            .put("accountName", accountName.trim())
            .put("senderNick", senderNick.trim())
            .put("bccSelf", bccSelf)
            .put("autoCache", autoCache)
            .put("imapHost", imapHost.ifBlank { d.imapHost })
            .put("imapPort", imapPort.takeIf { it in 1..65535 } ?: defaultImapPort(imapSecurity))
            .put("imapSecurity", imapSecurity.id)
            .put("imapPrefix", imapPrefix.trim())
            .put("smtpHost", smtpHost.ifBlank { d.smtpHost })
            .put("smtpPort", smtpPort.takeIf { it in 1..65535 } ?: defaultSmtpPort(smtpSecurity))
            .put("smtpSecurity", smtpSecurity.id)
            .put("smtpKey", if (oauth) "" else smtpKey.trim())
    }

    companion object {
        fun defaultImapPort(sec: MailSecurity) = if (sec == MailSecurity.SSL) 993 else 143
        fun defaultSmtpPort(sec: MailSecurity) = if (sec == MailSecurity.SSL) 465 else 587
        fun domain(address: String) = address.substringAfterLast('@').lowercase()
        fun defaults(address: String): AccountSettings {
            val imap: String
            val smtp: String
            when (domain(address)) {
                "qq.com" -> { imap = "imap.qq.com"; smtp = "smtp.qq.com" }
                "163.com" -> { imap = "imap.163.com"; smtp = "smtp.163.com" }
                "gmail.com" -> { imap = "imap.gmail.com"; smtp = "smtp.gmail.com" }
                else -> { imap = ""; smtp = "" }
            }
            return AccountSettings(imapHost = imap, imapPort = 993, imapSecurity = MailSecurity.SSL,
                smtpHost = smtp, smtpPort = 465, smtpSecurity = MailSecurity.SSL)
        }
        fun from(meta: JSONObject, address: String, oauth: Boolean): AccountSettings {
            val d = defaults(address)
            return AccountSettings(
                accountName = meta.optString("accountName"),
                senderNick = meta.optString("senderNick"),
                bccSelf = meta.optBoolean("bccSelf"),
                autoCache = if(meta.has("autoCache")) meta.optBoolean("autoCache") else true,
                imapHost = meta.optString("imapHost").ifBlank { d.imapHost },
                imapPort = meta.optString("imapPort").toIntOrNull()?.takeIf { it in 1..65535 } ?: d.imapPort,
                imapSecurity = MailSecurity.from(meta.optString("imapSecurity")),
                imapPrefix = meta.optString("imapPrefix"),
                smtpHost = meta.optString("smtpHost").ifBlank { d.smtpHost },
                smtpPort = meta.optString("smtpPort").toIntOrNull()?.takeIf { it in 1..65535 } ?: d.smtpPort,
                smtpSecurity = MailSecurity.from(meta.optString("smtpSecurity")),
                smtpKey = if (oauth) "" else meta.optString("smtpKey")
            )
        }
    }
}

// Process-wide registry: mail workers resolve server settings by account address.
// Every account load refreshes it from the encrypted metadata.
internal object MailRouting {
    private val map = java.util.concurrent.ConcurrentHashMap<String, AccountSettings>()
    fun put(address: String, cfg: AccountSettings) { map[address.lowercase()] = cfg }
    fun remove(address: String) { map.remove(address.lowercase()) }
    fun of(address: String): AccountSettings = map[address.lowercase()] ?: AccountSettings.defaults(address)
}

internal fun Account.effectiveAutoCache(): Boolean = autoCache

internal fun validServerHost(host:String):Boolean =
    host.isNotBlank() && host.length <= 253 && host.none { it.isWhitespace() || it.isISOControl() } &&
        !host.startsWith("http", true) && host.none { it == '/' }
