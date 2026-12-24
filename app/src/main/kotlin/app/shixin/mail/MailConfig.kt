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

internal data class EmailProvider(
    val label:String, val domains:List<String>,
    val imapHost:String, val smtpHost:String,
    val cert:Boolean=true, // true: SSL/TLS 993/465; false: STARTTLS 143/587
    val passwordHint:String="授权码"
)
internal val EMAIL_PROVIDERS=listOf(
    EmailProvider("QQ 邮箱",listOf("qq.com"),"imap.qq.com","smtp.qq.com",passwordHint="授权码"),
    EmailProvider("Foxmail",listOf("foxmail.com"),"imap.qq.com","smtp.qq.com",passwordHint="授权码"),
    EmailProvider("网易 163",listOf("163.com"),"imap.163.com","smtp.163.com",passwordHint="授权码"),
    EmailProvider("网易 126",listOf("126.com"),"imap.126.com","smtp.126.com",passwordHint="授权码"),
    EmailProvider("网易 188 财富邮",listOf("188.com"),"imap.188.com","smtp.188.com",passwordHint="授权码"),
    EmailProvider("网易 Yeah",listOf("yeah.net"),"imap.yeah.net","smtp.yeah.net",passwordHint="授权码"),
    EmailProvider("网易 VIP",listOf("163vip.com","vip163.com","126vip.com"),"imap.vip.163.com","smtp.vip.163.com",passwordHint="授权码"),
    EmailProvider("中国移动 139",listOf("139.com"),"imap.139.com","smtp.139.com",passwordHint="授权码"),
    EmailProvider("中国电信 189",listOf("189.cn"),"imap.189.cn","smtp.189.cn",passwordHint="授权码"),
    EmailProvider("阿里企业邮箱",listOf("aliyun.com"),"imap.aliyun.com","smtp.aliyun.com",passwordHint="密码"),
    EmailProvider("新浪邮箱",listOf("sina.com","sina.cn"),"imap.sina.com","smtp.sina.com",passwordHint="授权码"),
    EmailProvider("搜狐邮箱",listOf("sohu.com"),"imap.sohu.com","smtp.sohu.com",passwordHint="授权码"),
    EmailProvider("21CN 邮箱",listOf("21cn.com"),"imap.21cn.com","smtp.21cn.com",passwordHint="密码"),
    EmailProvider("263 邮箱",listOf("263.net"),"imap.263.net","smtp.263.net",passwordHint="密码"),
    EmailProvider("Tom 邮箱",listOf("tom.com"),"imap.tom.com","smtp.tom.com",passwordHint="密码"),
    EmailProvider("完美邮箱",listOf("88.com","111.com"),"imap.88.com","smtp.88.com",passwordHint="授权码"),
    EmailProvider("189 邮箱",listOf("189.com"),"imap.189.cn","smtp.189.cn",passwordHint="授权码"),
    EmailProvider("Gmail",listOf("gmail.com","googlemail.com"),"imap.gmail.com","smtp.gmail.com",passwordHint="应用专用密码"),
    EmailProvider("Outlook / Hotmail",listOf("outlook.com","hotmail.com","live.com","msn.com","outlook.cn"),"outlook.office365.com","smtp-mail.outlook.com",cert=false,passwordHint="应用密码或账户密码"),
    EmailProvider("iCloud",listOf("icloud.com","me.com","mac.com"),"imap.mail.me.com","smtp.mail.me.com",passwordHint="App 专用密码"),
    EmailProvider("Yahoo",listOf("yahoo.com","yahoo.co.jp","ymail.com","rocketmail.com"),"imap.mail.yahoo.com","smtp.mail.yahoo.com",passwordHint="应用密码"),
    EmailProvider("AOL",listOf("aol.com"),"imap.aol.com","smtp.aol.com",passwordHint="应用密码"),
    EmailProvider("Zoho",listOf("zoho.com","zohomail.com"),"imap.zoho.com","smtp.zoho.com",passwordHint="应用专用密码"),
    EmailProvider("Yandex",listOf("yandex.com","yandex.ru","ya.ru"),"imap.yandex.com","smtp.yandex.com",passwordHint="应用密码"),
    EmailProvider("Fastmail",listOf("fastmail.com","fastmail.fm"),"imap.fastmail.com","smtp.fastmail.com",passwordHint="应用密码"),
    EmailProvider("GMX",listOf("gmx.com","gmx.net"),"imap.gmx.com","mail.gmx.com",passwordHint="密码"),
    EmailProvider("Proton Mail",listOf("proton.me","protonmail.com"),"127.0.0.1","127.0.0.1",passwordHint="Bridge 密码"),
    EmailProvider("Mail.com",listOf("mail.com"),"imap.mail.com","smtp.mail.com",passwordHint="密码"),
    EmailProvider("Tutanota",listOf("tuta.com","tuta.io","tutanota.com"),"imap.tuta.com","smtp.tuta.com",passwordHint="密码"),
    EmailProvider("Mail.ru",listOf("mail.ru","inbox.ru","list.ru","bk.ru"),"imap.mail.ru","smtp.mail.ru",passwordHint="应用密码"),
    EmailProvider("Comcast",listOf("comcast.net"),"imap.comcast.net","smtp.comcast.net",passwordHint="密码"),
    EmailProvider("Verizon",listOf("verizon.net"),"imap.verizon.net","smtp.verizon.net",passwordHint="密码")
)
internal fun providerFor(address:String):EmailProvider?{
    val d=AccountSettings.domain(address)
    return EMAIL_PROVIDERS.firstOrNull{p->p.domains.any{it.equals(d,true)}}
}
internal val EMAIL_SUFFIXES=EMAIL_PROVIDERS.flatMap{it.domains}.distinct()
internal fun suffixSuggestions(input:String):List<String>{
    val at=input.indexOf('@')
    if(at<0)return EMAIL_SUFFIXES
    val q=input.substring(at+1).lowercase()
    return EMAIL_SUFFIXES.filter{it.startsWith(q)}
}
internal data class AccountSettings(
    val accountName: String = "",
    val senderNick: String = "",
    val bccSelf: Boolean = false,
    val autoCache: Boolean = true,
    val notifyNewMail: Boolean = true,
    val syncMode: String = SyncMode.MANUAL.key,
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
            .put("notifyNewMail", notifyNewMail)
            .put("syncMode", SyncMode.of(syncMode).key)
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
            val p=providerFor(address)
            val sec=if(p!=null && !p.cert) MailSecurity.STARTTLS else MailSecurity.SSL
            return AccountSettings(imapHost = p?.imapHost.orEmpty(), imapPort = defaultImapPort(sec), imapSecurity = sec,
                smtpHost = p?.smtpHost.orEmpty(), smtpPort = defaultSmtpPort(sec), smtpSecurity = sec)
        }
        fun from(meta: JSONObject, address: String, oauth: Boolean): AccountSettings {
            val d = defaults(address)
            return AccountSettings(
                accountName = meta.optString("accountName"),
                senderNick = meta.optString("senderNick"),
                bccSelf = meta.optBoolean("bccSelf"),
                autoCache = if(meta.has("autoCache")) meta.optBoolean("autoCache") else true,
                notifyNewMail = if(meta.has("notifyNewMail")) meta.optBoolean("notifyNewMail") else true,
                syncMode = SyncMode.of(meta.optString("syncMode")).key,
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
