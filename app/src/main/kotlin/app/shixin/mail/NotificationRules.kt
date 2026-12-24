package app.shixin.mail

import org.json.JSONObject

// Notification classification and user overrides for the contacts page.
//
// The resolver is pure Kotlin/Java regex logic with no Android dependency. It only
// trusts a single address extracted by contactFrom/replyAddress; list headers,
// groups, control characters and malformed addresses are ignored (and mode()/
// isNotice() return AUTO_NORMAL). The local inbox cache stores only From, subject,
// body/html and Reply-To (no arbitrary headers), so no extra mail headers, AI or
// network calls are used.
//
// Classification is deterministic and explainable:
//  1. Manual override always wins (true = notice, false = normal).
//  2. Automatic stage extracts the domain from the trusted lowercase sender
//     address (never from the display name):
//       - Any valid address whose domain is not a known consumer mailbox
//         provider is AUTO_NOTICE immediately (reason custom_domain), without
//         requiring old keyword/template evidence or a score threshold.
//       - Known consumer providers use exact-or-subdomain matching (for example
//         gmail.com, mail.qq.com and corp.qq.com are personal; notqq.com and
//         qq.com.evil.example are not). They keep the conservative heuristic:
//  3. On personal provider domains, an explicit core local part (noreply /
//     do-not-reply, including separator and +tag variants) is strong evidence
//     for AUTO_NOTICE.
//  4. Otherwise, messages are aggregated by trusted sender address across all
//     accounts. Signals are counted at most once per message:
//       - local-part candidate words with token boundaries (medium, 2 points)
//       - display-name candidates only if the address itself is not a candidate
//         (1 point; never attributes a message to another address)
//       - transactional templates in subject/body (3 points for >=50% of mail,
//         1 point for >=25%)
//       - auto-generated / no-reply declarations (2 points for >=50%, 1 for >=25%)
//       - Reply-To differing from From (weak 1 point, only alongside a
//         transactional template)
//       - a single multi-mail consistency bonus when >=60% (at least two) of the
//         messages are transactional or auto-declared
//     On personal providers AUTO_NOTICE requires at least 4 points. A single
//     ambiguous message or plain marketing mail therefore stays AUTO_NORMAL;
//     repeated/diverse evidence from the same address (including across
//     accounts) can cross the threshold.

internal data class NoticeOverrides(val manual: Map<String, Boolean> = emptyMap())

internal enum class NoticeMode { MANUAL_NOTICE, MANUAL_NORMAL, AUTO_NOTICE, AUTO_NORMAL }

internal const val NOTICE_OVERRIDES_KIND = "notice_overrides"
internal const val NOTICE_OVERRIDES_REF = "overrides"
internal const val NOTICE_OVERRIDES_VERSION = 1
internal const val NOTICE_OVERRIDES_MAX_ENTRIES = 2000
internal const val NOTICE_OVERRIDES_MAX_BYTES = 200_000
internal const val NOTICE_SCORE_THRESHOLD = 4

private val noticeUnsafeChars = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")

// A trusted lowercase email address, or null for blank/group/list/control input.
internal fun noticeAddressKey(raw: String): String? {
    if (raw.isBlank() || raw.length > 4096 || noticeUnsafeChars.containsMatchIn(raw)) return null
    val contact = contactFrom(raw) ?: return null
    val address = contact.address.trim()
    if (address.isEmpty() || address.length > 254) return null
    return address.lowercase()
}

private data class TrustedSender(val key: String, val local: String, val displayName: String)
private data class TrustedMessage(val mail: Letter, val sender: TrustedSender)

private fun trustedSender(raw: String): TrustedSender? {
    if (raw.isBlank() || raw.length > 4096 || noticeUnsafeChars.containsMatchIn(raw)) return null
    val contact = contactFrom(raw) ?: return null
    val address = contact.address.trim()
    if (address.isEmpty() || address.length > 254) return null
    val key = address.lowercase()
    val local = key.substringBefore('@')
    if (local.isEmpty()) return null
    // senderLabel() falls back to the local part/domain for a bare address and
    // deliberately rejects a display name containing '@'. Only a real header
    // display name that is not the address/local part counts as display evidence.
    val display = if (raw.contains('<')) {
        val name = contact.name.trim()
        if (name.isNotEmpty() && '@' !in name &&
            !name.equals(local, ignoreCase = true) &&
            !name.equals(address, ignoreCase = true)
        ) name else ""
    } else ""
    return TrustedSender(key, local, display)
}

private fun senderForKey(key: String): TrustedSender =
    TrustedSender(key, key.substringBefore('@'), "")

// Common consumer mailbox providers. Matching is exact or parent-domain:
// mail.qq.com / corp.qq.com still count as qq.com, while notqq.com and
// qq.com.evil.example remain custom domains.
private val personalEmailProviderDomains = setOf(
    // Mainland China consumer providers
    "qq.com", "foxmail.com", "163.com", "126.com", "yeah.net", "188.com",
    "126.net", "163.net", "sina.com", "sina.cn", "sina.com.cn", "sohu.com",
    "139.com", "189.cn", "wo.cn", "263.net", "21cn.com", "aliyun.com", "tom.com",
    // Google / Microsoft / Apple
    "gmail.com", "googlemail.com",
    "outlook.com", "hotmail.com", "live.com", "msn.com",
    "outlook.co.uk", "outlook.fr", "outlook.de", "outlook.it", "outlook.es",
    "outlook.com.au", "outlook.co.jp",
    "hotmail.co.uk", "hotmail.fr", "hotmail.de", "hotmail.it", "hotmail.es",
    "hotmail.nl", "hotmail.com.au", "hotmail.co.jp",
    "live.co.uk", "live.fr", "live.de", "live.it", "live.es", "live.nl", "live.com.au",
    "icloud.com", "me.com", "mac.com",
    // Yahoo
    "yahoo.com", "ymail.com", "rocketmail.com", "yahoo.co.jp", "yahoo.co.uk",
    "yahoo.ca", "yahoo.com.au", "yahoo.fr", "yahoo.de", "yahoo.co.in",
    "yahoo.com.tw", "yahoo.com.hk", "yahoo.com.cn",
    // Independent encrypted / privacy-oriented providers
    "proton.me", "protonmail.com", "protonmail.ch", "pm.me",
    "fastmail.com", "fastmail.fm",
    "tutanota.com", "tutanota.de", "tuta.com",
    "zoho.com", "zoho.eu", "zohomail.com",
    // Other common global providers
    "mail.ru", "inbox.ru", "list.ru", "bk.ru",
    "yandex.com", "yandex.ru", "ya.ru", "yandex.by", "yandex.kz",
    "aol.com", "gmx.com", "gmx.de", "gmx.net", "web.de", "mail.com",
    "seznam.cz", "wp.pl", "o2.pl", "onet.pl", "interia.pl",
    "rambler.ru", "ukr.net", "free.fr", "orange.fr", "laposte.net",
    "libero.it", "virgilio.it"
)

internal fun isPersonalEmailDomain(rawDomain: String): Boolean {
    val domain = rawDomain.trim().lowercase()
    if (domain.isEmpty() || '.' !in domain) return false
    var candidate = domain
    while (true) {
        if (candidate in personalEmailProviderDomains) return true
        val dot = candidate.indexOf('.')
        if (dot < 0) return false
        candidate = candidate.substring(dot + 1)
    }
}

private fun isCustomDomainKey(key: String): Boolean {
    val at = key.lastIndexOf('@')
    if (at <= 0 || at >= key.lastIndex) return false
    return !isPersonalEmailDomain(key.substring(at + 1))
}

private val coreNoticeLocalParts = setOf("noreply", "donotreply")

private fun coreNoticeLocal(local: String): Boolean {
    val base = local.substringBefore('+')
    if (base.isEmpty()) return false
    val compact = buildString(base.length) {
        for (ch in base) if (ch in 'a'..'z' || ch in '0'..'9') append(ch)
    }
    return compact in coreNoticeLocalParts
}

// Token boundary matching: notify@example.com matches, notifyme/mynotify do not;
// domains are never inspected and +tags are ignored for the base local part.
private val localCandidateTokens = setOf(
    "notify", "notification", "notifications",
    "alert", "alerts",
    "mailer", "daemon", "mailerdaemon", "postmaster",
    "automated", "auto", "system", "robot", "bot",
    "security", "billing", "invoice", "verify", "verification",
    "password", "order", "orders", "account", "accounts"
)
private val localTokenSplit = Regex("[^a-z0-9]+")

private fun localCandidate(local: String): Boolean {
    val base = local.substringBefore('+').lowercase()
    if (base.isEmpty()) return false
    return base.split(localTokenSplit).any { it.isNotEmpty() && it in localCandidateTokens }
}

private val displayCandidateLatin = Regex(
    """(?<![a-z0-9])(?:notify|notifications?|alerts?|mailer|daemon|mailerdaemon|postmaster|automated|auto|system|robot|bot|noreply|no[- ]?reply|do[- ]?not[- ]?reply|donotreply|security|billing|verify|verification|password)(?![a-z0-9])"""
)
private val displayCandidateChinese = Regex(
    "系统通知|系统消息|系统提醒|服务通知|邮件通知|通知|提醒|验证码|安全提醒|自动发送|自动通知|免回复|请勿回复"
)

private fun displayCandidate(displayName: String): Boolean {
    val text = displayName.trim().lowercase()
    if (text.isEmpty()) return false
    return displayCandidateLatin.containsMatchIn(text) || displayCandidateChinese.containsMatchIn(text)
}

private val autoGeneratedChinese = Regex(
    "此邮件(?:由|为|是)?(?:系统)?自动(?:发送|发出|生成)|系统自动(?:发送|发出|生成)|本邮件(?:由|为|是)?(?:系统)?自动(?:发送|生成)|自动生成(?:的)?(?:邮件|消息|通知)|自动发送(?:的)?(?:邮件|消息|通知)|此邮件为自动发送"
)
private val autoGeneratedEnglish = Regex(
    """\bautomatically\s+(?:generated|sent|created)\b|\bauto[- ]?generated\b|\bautomated\s+(?:email|message|notification|response|reply)\b|\bthis\s+(?:is\s+an?\s+)?automated\s+(?:email|message|notification)\b|\bthis\s+(?:email|message)\s+(?:was|is)\s+(?:sent\s+|generated\s+)?automatically\b|\bsystem[- ]generated\s+(?:email|message|notification)\b"""
)
private val noReplyChinese = Regex(
    "请勿回复|请勿直接回复|请勿回覆|无需回复|不要回复|勿回复|此邮箱不接收回复|此地址不接收回复|此邮件无需回复"
)
private val noReplyEnglish = Regex(
    """\bdo\s+not\s+reply\b|\bdon't\s+reply\b|\bdo-not-reply\b|\bno[- ]?reply\b|\bplease\s+do\s+not\s+reply\b|\b(?:email|mailbox|address)\s+(?:is\s+)?(?:not\s+monitored|unattended)\b|\bnot\s+monitored\b"""
)

private val codeTermChinese = Regex("验证码|校验码|动态码|安全码|确认码|激活码")
private val codePhraseChinese = Regex("(?:验证码|校验码|动态码|安全码|确认码|激活码)\\s*(?:是|为|[:：])")
private val codeEnglish = Regex(
    """\b(?:verification|verify|security|confirmation|one[- ]time|login|sign[- ]in|authentication|auth|2fa|two[- ]factor)\s+(?:code|pin|password)\b|\bpasscode\b|\botp\b"""
)
private val digitPattern = Regex("""\d""")

private val securityChinese = Regex(
    "安全提醒|安全警告|安全通知|账号安全|账户安全|异常登录|异地登录|新设备登录|登录提醒|登录通知|登录验证|风险提醒|发现异常|安全验证|双重验证|两步验证|二次验证|身份验证|账号异常|账户异常"
)
private val securityEnglish = Regex(
    """\bsecurity\s+(?:alert|notice|warning|check|verification)\b|\bunusual\s+(?:sign[- ]?in|login|activity)\b|\bnew\s+(?:sign[- ]?in|login|device)\b|\b(?:suspicious|unrecognized)\s+(?:sign[- ]?in|login|activity)\b|\blogin\s+alert\b|\bsign[- ]?in\s+alert\b|\baccount\s+security\b|\btwo[- ]factor\b|\b2fa\b|\btwo[- ]step\s+verification\b|\bidentity\s+verification\b"""
)

private val billingChinese = Regex(
    "账单(?:已|已出|已生成|提醒|通知|明细|待还|出账|支付|还款)|(?:您的|本月|月度|信用卡|电子|手机|本期)账单|电子发票|发票(?:已|开具|通知|信息|详情)|付款成功|支付成功|扣款成功|还款成功|消费提醒|交易提醒|入账通知|到账通知|还款提醒"
)
private val billingEnglish = Regex(
    """\binvoice\b|\bbilling\s+statement\b|\bstatement\s+is\s+(?:ready|available)\b|\byour\s+(?:monthly\s+)?bill\b|\bbill\s+is\s+(?:ready|available|due)\b|\bpayment\s+(?:received|confirmation|successful|complete|completed)\b|\byour\s+receipt\b|\breceipt\s+for\b|\bcharged\s+to\b|\bpayment\s+reminder\b|\bautopay\s+(?:confirmation|receipt)\b"""
)

private val orderChinese = Regex(
    "订单(?:号|编号|已|状态|确认|详情|信息|完成|取消|退款|支付|发货|更新)|发货通知|已发货|物流(?:更新|信息|单号|通知)|配送(?:通知|更新)|快递(?:单号|信息|通知)|签收通知|运单号|收货确认"
)
private val orderEnglish = Regex(
    """\border\s+(?:confirmation|number|status|shipped|has\s+shipped|is\s+on\s+its\s+way|update|was\s+delivered|is\s+ready)\b|\border\s*(?:#|no\.?)\s*\d+\b|\byour\s+order\s+(?:#|no\.?|number|confirmation|status|has\s+shipped|was\s+delivered|is\s+on\s+its\s+way|is\s+ready)\b|\bshipping\s+confirmation\b|\btracking\s+(?:number|id|info|information)\b|\bdelivery\s+(?:update|confirmation|notification)\b|\bpackage\s+(?:delivered|shipped|is\s+on\s+its\s+way)\b|\bout\s+for\s+delivery\b"""
)

private val passwordChinese = Regex(
    "(?:重置|重设|修改|更改|找回|忘记)密码|密码(?:重置|修改|已修改|已更改|找回|变更|恢复)|设置新密码|重设密码"
)
private val passwordEnglish = Regex(
    """\bpassword\s+(?:reset|recovery|change|changed|updated|expired)\b|\breset\s+(?:your\s+)?password\b|\bforgot\s+(?:your\s+)?password\b|\brecover\s+(?:your\s+)?password\b|\bchange\s+(?:your\s+)?password\b|\bupdate\s+(?:your\s+)?password\b|\bset\s+(?:a\s+)?new\s+password\b|\bpassword\s+has\s+been\s+(?:changed|reset)\b"""
)

private val verifyChinese = Regex("验证邮箱|验证您的邮箱|确认邮箱|邮箱验证|激活账户|激活账号|验证账户|验证账号")
private val verifyEnglish = Regex(
    """\bverify\s+(?:your\s+)?email(?:\s+address)?\b|\bconfirm\s+(?:your\s+)?email(?:\s+address)?\b|\bemail\s+verification\b|\bactivate\s+(?:your\s+)?account\b|\bconfirm\s+(?:your\s+)?account\b"""
)

private fun transactionalKinds(text: String): List<String> {
    val kinds = ArrayList<String>(4)
    val verificationCode = codeEnglish.containsMatchIn(text) ||
        (codeTermChinese.containsMatchIn(text) && (digitPattern.containsMatchIn(text) || codePhraseChinese.containsMatchIn(text)))
    if (verificationCode) kinds.add("verification_code")
    if (securityChinese.containsMatchIn(text) || securityEnglish.containsMatchIn(text)) kinds.add("security_alert")
    if (billingChinese.containsMatchIn(text) || billingEnglish.containsMatchIn(text)) kinds.add("billing")
    if (orderChinese.containsMatchIn(text) || orderEnglish.containsMatchIn(text)) kinds.add("order")
    if (passwordChinese.containsMatchIn(text) || passwordEnglish.containsMatchIn(text)) kinds.add("password_reset")
    if (verifyChinese.containsMatchIn(text) || verifyEnglish.containsMatchIn(text)) kinds.add("email_verification")
    return kinds
}

private val htmlRemoveBlocks = Regex("""(?is)<(script|style|head)[^>]*>.*?</\1>""")
private val htmlTag = Regex("""(?s)<[^>]+>""")
private val htmlEntity = Regex("""&(?:nbsp|amp|lt|gt|quot|apos|#\d+|#x[0-9a-f]+);""", RegexOption.IGNORE_CASE)

private fun plainHtml(html: String): String =
    html.replace(htmlRemoveBlocks, " ").replace(htmlTag, " ").replace(htmlEntity, " ")

private fun messageText(mail: Letter): String {
    val builder = StringBuilder(mail.title.length + 64)
    builder.append(mail.title)
    val body = mail.body
    if (!body.isNullOrBlank()) {
        builder.append('\n').append(body)
    } else if (!mail.html.isNullOrBlank()) {
        builder.append('\n').append(plainHtml(mail.html))
    }
    return builder.toString().lowercase().take(16_000)
}

private fun replyToDiffers(mail: Letter, senderKey: String): Boolean {
    if (mail.replyTo.isBlank()) return false
    val reply = noticeAddressKey(mail.replyTo) ?: return false
    return reply != senderKey
}

internal data class NoticeAssessment(val autoNotice: Boolean, val score: Int, val reasons: List<String>)

// Assess all messages from one sender. Only messages whose trusted From resolves
// to the same lowercase address are considered; invalid/list/group headers never
// contribute. A custom (non-provider) domain is AUTO_NOTICE immediately. Personal
// provider domains keep signal aggregation (subject/body matches, local and
// display candidate, auto and no-reply wording each count once per message).
internal fun assessNotice(rawAddress: String, messages: List<Letter>): NoticeAssessment {
    val sender = trustedSender(rawAddress) ?: return NoticeAssessment(false, 0, listOf("invalid_address"))
    val trusted = ArrayList<TrustedMessage>(messages.size)
    for (mail in messages) {
        val from = trustedSender(mail.from) ?: continue
        if (from.key != sender.key) continue
        trusted.add(TrustedMessage(mail, from))
    }
    return assessNotice(sender, trusted)
}

private fun assessNotice(sender: TrustedSender, messages: List<TrustedMessage>): NoticeAssessment {
    if (isCustomDomainKey(sender.key)) {
        val reasons = ArrayList<String>(2)
        reasons.add("custom_domain")
        if (messages.isNotEmpty()) reasons.add("messages=${messages.size}")
        return NoticeAssessment(true, 0, reasons)
    }
    val core = coreNoticeLocal(sender.local)
    val localCand = localCandidate(sender.local)
    var displayCount = 0
    var txCount = 0
    var autoCount = 0
    var autoGeneratedAny = false
    var noReplyAny = false
    var replyCount = 0
    val templateKinds = sortedSetOf<String>()
    for (item in messages) {
        val mail = item.mail
        val text = messageText(mail)
        val kinds = transactionalKinds(text)
        val autoGenerated = autoGeneratedChinese.containsMatchIn(text) || autoGeneratedEnglish.containsMatchIn(text)
        val noReply = noReplyChinese.containsMatchIn(text) || noReplyEnglish.containsMatchIn(text)
        if (item.sender.displayName.isNotEmpty() && displayCandidate(item.sender.displayName)) displayCount++
        if (kinds.isNotEmpty()) {
            txCount++
            templateKinds.addAll(kinds)
        }
        if (autoGenerated || noReply) {
            autoCount++
            if (autoGenerated) autoGeneratedAny = true
            if (noReply) noReplyAny = true
        }
        if (replyToDiffers(mail, sender.key)) replyCount++
    }
    val count = messages.size
    val reasons = ArrayList<String>(6)
    var score = 0
    if (core) reasons.add("core_noreply")

    val candidateScore = when {
        localCand -> 2
        count > 0 && displayCount * 2 >= count -> 1
        else -> 0
    }
    if (localCand) reasons.add("local_candidate")
    else if (candidateScore > 0) reasons.add("display_candidate")
    score += candidateScore

    val txScore = when {
        txCount == 0 -> 0
        txCount * 2 >= count -> 3
        txCount * 4 >= count -> 1
        else -> 0
    }
    if (txScore > 0) reasons.add("transactional:" + templateKinds.joinToString(","))
    score += txScore

    val autoScore = when {
        autoCount == 0 -> 0
        autoCount * 2 >= count -> 2
        autoCount * 4 >= count -> 1
        else -> 0
    }
    if (autoScore > 0) {
        if (autoGeneratedAny) reasons.add("auto_generated")
        if (noReplyAny) reasons.add("no_reply_declaration")
    }
    score += autoScore

    // Different Reply-To is deliberately weak: it only corroborates a
    // transactional template and never creates a notice on its own.
    val replyScore = if (replyCount > 0 && replyCount * 2 >= count && txCount > 0) 1 else 0
    if (replyScore > 0) reasons.add("reply_to_diff")
    score += replyScore

    val bonus = if (count >= 2 && (
            (txCount >= 2 && txCount * 10 >= count * 6) ||
                (autoCount >= 2 && autoCount * 10 >= count * 6)
            )) 1 else 0
    if (bonus > 0) reasons.add("multi_mail_ratio")
    score += bonus

    val autoNotice = core || score >= NOTICE_SCORE_THRESHOLD
    reasons.add("score=$score")
    if (count > 0) reasons.add("messages=$count")
    return NoticeAssessment(autoNotice, score, reasons)
}

internal class NoticeResolver internal constructor(
    private val manual: Map<String, Boolean>,
    private val auto: Map<String, NoticeAssessment>
) {
    val noticeAddresses: Set<String> = buildSet {
        val keys = LinkedHashSet<String>()
        keys.addAll(auto.keys)
        keys.addAll(manual.keys)
        for (key in keys) {
            val mode = modeForKey(key)
            if (mode == NoticeMode.MANUAL_NOTICE || mode == NoticeMode.AUTO_NOTICE) add(key)
        }
    }

    fun manualValue(raw: String): Boolean? {
        val sender = trustedSender(raw) ?: return null
        return manual[sender.key]
    }

    fun mode(raw: String): NoticeMode {
        val sender = trustedSender(raw) ?: return NoticeMode.AUTO_NORMAL
        return modeForKey(sender.key)
    }

    fun isNotice(raw: String): Boolean = when (mode(raw)) {
        NoticeMode.MANUAL_NOTICE, NoticeMode.AUTO_NOTICE -> true
        NoticeMode.MANUAL_NORMAL, NoticeMode.AUTO_NORMAL -> false
    }

    private fun modeForKey(key: String): NoticeMode {
        manual[key]?.let { value ->
            return if (value) NoticeMode.MANUAL_NOTICE else NoticeMode.MANUAL_NORMAL
        }
        val autoNotice = auto[key]?.autoNotice == true ||
            isCustomDomainKey(key) ||
            coreNoticeLocal(key.substringBefore('@'))
        return if (autoNotice) NoticeMode.AUTO_NOTICE else NoticeMode.AUTO_NORMAL
    }
}

internal fun buildNoticeResolver(accounts: List<Account>, overrides: NoticeOverrides): NoticeResolver {
    val manual = LinkedHashMap<String, Boolean>()
    for ((rawKey, value) in overrides.manual.entries.sortedBy { it.key }) {
        val key = noticeAddressKey(rawKey) ?: continue
        manual[key] = value
    }
    val grouped = LinkedHashMap<String, MutableList<TrustedMessage>>()
    for (account in accounts) {
        for (mail in account.messages) {
            val sender = trustedSender(mail.from) ?: continue
            grouped.getOrPut(sender.key) { ArrayList() }.add(TrustedMessage(mail, sender))
        }
    }
    val auto = LinkedHashMap<String, NoticeAssessment>()
    for ((key, messages) in grouped) {
        auto[key] = assessNotice(senderForKey(key), messages)
    }
    return NoticeResolver(manual, auto)
}

private fun cleanManualForSave(manual: Map<String, Boolean>): Map<String, Boolean> {
    val result = LinkedHashMap<String, Boolean>(manual.size)
    for ((rawKey, value) in manual.entries.sortedBy { it.key }) {
        val key = noticeAddressKey(rawKey) ?: throw ContactValidationException("邮箱地址格式不正确")
        val existing = result[key]
        if (existing != null && existing != value) throw ContactValidationException("通知设置存在冲突")
        if (existing == null && result.size >= NOTICE_OVERRIDES_MAX_ENTRIES) {
            throw ContactValidationException("通知设置数量已达上限")
        }
        result[key] = value
    }
    return result
}

// Pure update rule used by ContactStore.setNotice: true = manual notice,
// false = manual normal, null = restore automatic classification.
internal fun NoticeOverrides.withNotice(rawAddress: String, value: Boolean?): NoticeOverrides {
    val key = noticeAddressKey(rawAddress) ?: throw ContactValidationException("邮箱地址格式不正确")
    val next = LinkedHashMap(cleanManualForSave(manual))
    if (value == null) {
        next.remove(key)
    } else {
        if (key !in next && next.size >= NOTICE_OVERRIDES_MAX_ENTRIES) {
            throw ContactValidationException("通知设置数量已达上限")
        }
        next[key] = value
    }
    return NoticeOverrides(next)
}

private fun encodeNoticeOverrides(manual: Map<String, Boolean>): String {
    val entries = JSONObject()
    for ((key, value) in manual.entries.sortedBy { it.key }) entries.put(key, value)
    return JSONObject()
        .put("version", NOTICE_OVERRIDES_VERSION)
        .put("manual", entries)
        .toString()
}

private fun decodeNoticeOverrides(raw: String): NoticeOverrides {
    val root = try {
        JSONObject(raw)
    } catch (e: Exception) {
        throw ContactStorageException("通知设置数据已损坏", e)
    }
    val version = root.opt("version")
    if (version !is Int || version != NOTICE_OVERRIDES_VERSION) {
        throw ContactStorageException("通知设置版本不受支持")
    }
    if (!root.has("manual") || root.isNull("manual")) {
        throw ContactStorageException("通知设置数据已损坏")
    }
    val manualObj = root.opt("manual") as? JSONObject
        ?: throw ContactStorageException("通知设置数据已损坏")
    val result = LinkedHashMap<String, Boolean>()
    val keys = manualObj.keys()
    while (keys.hasNext()) {
        val rawKey = keys.next()
        val value = manualObj.opt(rawKey)
        if (value !is Boolean) throw ContactStorageException("通知设置数据已损坏")
        val key = noticeAddressKey(rawKey) ?: throw ContactStorageException("通知设置数据已损坏")
        val existing = result[key]
        if (existing != null && existing != value) {
            throw ContactStorageException("通知设置数据已损坏")
        }
        if (existing == null && result.size >= NOTICE_OVERRIDES_MAX_ENTRIES) {
            throw ContactStorageException("通知设置数量超出上限")
        }
        result[key] = value
    }
    return NoticeOverrides(result)
}

// Independent encrypted LocalVault row under the same owner as the contact book.
// A corrupt/unsupported payload throws; callers must keep ready=false and must not
// replace or delete the stored row.
internal fun loadNoticeOverrides(vault: LocalVault): NoticeOverrides {
    val raw = try {
        vault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF)
    } catch (e: Exception) {
        throw ContactStorageException("读取通知设置失败", e)
    } ?: return NoticeOverrides()
    if (raw.toByteArray(Charsets.UTF_8).size >= NOTICE_OVERRIDES_MAX_BYTES) {
        throw ContactStorageException("通知设置数据过大")
    }
    return try {
        decodeNoticeOverrides(raw)
    } catch (e: ContactStorageException) {
        throw e
    } catch (e: Exception) {
        throw ContactStorageException("通知设置数据已损坏", e)
    }
}

internal fun saveNoticeOverrides(vault: LocalVault, overrides: NoticeOverrides) {
    val clean = cleanManualForSave(overrides.manual)
    val payload = encodeNoticeOverrides(clean)
    if (payload.toByteArray(Charsets.UTF_8).size >= NOTICE_OVERRIDES_MAX_BYTES) {
        throw ContactValidationException("通知设置数据过大，无法保存")
    }
    try {
        vault.atomic {
            vault.write(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF, payload)
        }
    } catch (e: ContactStorageException) {
        throw e
    } catch (e: Exception) {
        throw ContactStorageException("保存通知设置失败", e)
    }
}
