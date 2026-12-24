package app.shixin.mail

private fun noticeLetter(
    uid: Long,
    from: String,
    title: String,
    body: String? = null,
    html: String? = null,
    replyTo: String = "",
    time: Long = uid
) = Letter(
    uid = uid,
    from = from,
    title = title,
    time = time,
    unread = true,
    star = false,
    body = body,
    html = html,
    replyTo = replyTo
)

private fun noticeAccount(slot: Int, address: String, messages: List<Letter>) =
    Account(slot = slot, address = address, more = false, last = 0L, messages = messages)

private fun expectNoticeValidation(block: () -> Unit): String {
    try {
        block()
    } catch (e: ContactValidationException) {
        return e.message.orEmpty()
    }
    error("expected ContactValidationException")
}

private fun expectNoticeStorage(block: () -> Unit): String {
    try {
        block()
    } catch (e: ContactStorageException) {
        return e.message.orEmpty()
    }
    error("expected ContactStorageException")
}

fun main() {
    fun resolver(accounts: List<Account>, manual: Map<String, Boolean> = emptyMap()) =
        buildNoticeResolver(accounts, NoticeOverrides(manual))

    fun modeOf(
        accounts: List<Account>,
        raw: String,
        manual: Map<String, Boolean> = emptyMap()
    ) = resolver(accounts, manual).mode(raw)

    val badHeaders = listOf(
        "",
        "   ",
        "bad",
        "noreply@",
        "@example.com",
        "a@example.com, b@example.org",
        "Group: a@example.com;",
        "a@example.com\r\nBcc: b@example.org",
        "a@example.com\n",
        "a@example.com\u0000",
        "a@example.com\u200B",
        "x".repeat(4097)
    )

    // Manual overrides have the highest priority and are independent of mail evidence.
    val empty = resolver(emptyList())
    check(empty.mode("noreply@gmail.com") == NoticeMode.AUTO_NOTICE)
    check(empty.isNotice("noreply@gmail.com"))
    check(empty.mode("notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(!empty.isNotice("notify@gmail.com"))
    check(empty.mode("notify@example.com") == NoticeMode.AUTO_NOTICE)
    check(empty.isNotice("ordinary@company.example"))
    check(empty.manualValue("noreply@gmail.com") == null)
    check(empty.noticeAddresses.isEmpty())

    val manualResolver = resolver(
        emptyList(),
        mapOf(
            "Noreply@Example.COM" to false,
            "alice@example.com" to true,
            "notify@example.com" to false
        )
    )
    check(manualResolver.mode("noreply@example.com") == NoticeMode.MANUAL_NORMAL)
    check(!manualResolver.isNotice("noreply@example.com"))
    check(manualResolver.manualValue("noreply@example.com") == false)
    check(manualResolver.manualValue("NO-REPLY@EXAMPLE.COM") == null)
    check(manualResolver.mode("ALICE@example.com") == NoticeMode.MANUAL_NOTICE)
    check(manualResolver.isNotice("Alice <ALICE@EXAMPLE.COM>"))
    check(manualResolver.manualValue("Alice <alice@example.com>") == true)
    check(manualResolver.mode("notify@example.com") == NoticeMode.MANUAL_NORMAL)
    check(manualResolver.noticeAddresses == setOf("alice@example.com"))

    // Manual true overrides a personal provider, manual false overrides a custom
    // domain; same-domain addresses remain independent and null restores auto.
    val domainManual = resolver(
        emptyList(),
        mapOf(
            "notify@gmail.com" to true,
            "notify@example.com" to false,
            "boss@company.example" to false
        )
    )
    check(domainManual.mode("notify@gmail.com") == NoticeMode.MANUAL_NOTICE)
    check(domainManual.mode("notify@example.com") == NoticeMode.MANUAL_NORMAL)
    check(domainManual.mode("boss@company.example") == NoticeMode.MANUAL_NORMAL)
    check(domainManual.noticeAddresses == setOf("notify@gmail.com"))
    val restoredManual = NoticeOverrides(
        mapOf(
            "notify@gmail.com" to true,
            "notify@example.com" to false
        )
    )
    check(resolver(emptyList(), restoredManual.withNotice("notify@gmail.com", null).manual)
        .mode("notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(resolver(emptyList(), restoredManual.withNotice("notify@example.com", null).manual)
        .mode("notify@example.com") == NoticeMode.AUTO_NOTICE)

    val noticeMail = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "Shop <notify@shop.example>", "您的验证码", "验证码 123456"))
        )
    )
    val autoNotice = resolver(noticeMail)
    check(autoNotice.mode("notify@shop.example") == NoticeMode.AUTO_NOTICE)
    check(autoNotice.noticeAddresses == setOf("notify@shop.example"))
    val manualNormal = resolver(noticeMail, mapOf("notify@shop.example" to false))
    check(manualNormal.mode("notify@shop.example") == NoticeMode.MANUAL_NORMAL)
    check(!manualNormal.isNotice("notify@shop.example"))
    check(manualNormal.manualValue("notify@shop.example") == false)
    check(manualNormal.noticeAddresses.isEmpty())
    val manualNotice = resolver(emptyList(), mapOf("plain@example.com" to true))
    check(manualNotice.mode("plain@example.com") == NoticeMode.MANUAL_NOTICE)
    check(manualNotice.isNotice("Plain <plain@example.com>"))
    check(manualNotice.noticeAddresses == setOf("plain@example.com"))

    for (bad in badHeaders) {
        check(manualResolver.mode(bad) == NoticeMode.AUTO_NORMAL) { "invalid header should be auto normal: $bad" }
        check(!manualResolver.isNotice(bad))
        check(manualResolver.manualValue(bad) == null)
    }
    val invalidManual = resolver(
        emptyList(),
        mapOf(
            "bad" to true,
            "a@example.com, b@example.org" to true,
            "noreply@example.com\r\nBcc: x@example.com" to true
        )
    )
    check(invalidManual.noticeAddresses.isEmpty())
    check(invalidManual.mode("bad") == NoticeMode.AUTO_NORMAL)

    // Consumer provider set: exact or subdomain matching. Domains outside the
    // static set classify valid addresses as AUTO_NOTICE without old evidence.
    val personalProviderSamples = listOf(
        "qq.com", "foxmail.com", "163.com", "126.com", "yeah.net", "sina.com",
        "sina.cn", "sohu.com", "139.com", "189.cn", "wo.cn", "gmail.com",
        "googlemail.com", "outlook.com", "hotmail.com", "live.com", "msn.com",
        "icloud.com", "me.com", "mac.com", "yahoo.com", "ymail.com",
        "rocketmail.com", "proton.me", "protonmail.com", "pm.me",
        "fastmail.com", "mail.ru", "yandex.com", "yandex.ru", "tutanota.com",
        "tuta.com", "zoho.com"
    )
    for (domain in personalProviderSamples) {
        check(isPersonalEmailDomain(domain)) { "expected personal provider: $domain" }
    }
    for (domain in listOf(
        "GMAIL.COM", "Mail.QQ.COM", "vip.163.com", "corp.qq.com",
        "MAIL.GOOGLEMAIL.COM", "hotmail.co.uk"
    )) {
        check(isPersonalEmailDomain(domain)) { "expected personal provider subdomain: $domain" }
    }
    for (domain in listOf(
        "", "example.com", "company.example", "notqq.com",
        "qq.com.evil.example", "gmail.com.example", "qq.com.cn"
    )) {
        check(!isPersonalEmailDomain(domain)) { "expected custom domain: $domain" }
    }

    // Non-provider domain: a single plain mail (and even many old-threshold
    // non-notice mails) is AUTO_NOTICE immediately; score stays 0.
    val customPlain = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "ordinary@company.example", "周末聚餐", "你好，一起吃饭吗？"),
                noticeLetter(2, "Someone <SOMEONE@COMPANY.EXAMPLE>", "问候", "普通私人邮件")
            )
        )
    )
    val customPlainResolver = resolver(customPlain)
    check(customPlainResolver.mode("ordinary@company.example") == NoticeMode.AUTO_NOTICE)
    check(customPlainResolver.isNotice("Someone <someone@company.example>"))
    check(customPlainResolver.noticeAddresses == setOf(
        "ordinary@company.example",
        "someone@company.example"
    ))
    // Same custom domain keeps separate addresses; manual normal affects only one.
    val customOneNormal = resolver(customPlain, mapOf("ordinary@company.example" to false))
    check(customOneNormal.mode("ordinary@company.example") == NoticeMode.MANUAL_NORMAL)
    check(customOneNormal.mode("someone@company.example") == NoticeMode.AUTO_NOTICE)
    check(customOneNormal.noticeAddresses == setOf("someone@company.example"))
    val customPlainAssess = assessNotice(
        "founder@startup.example",
        listOf(noticeLetter(1, "founder@startup.example", "周末", "普通邮件"))
    )
    check(customPlainAssess.autoNotice && customPlainAssess.score == 0)
    check(customPlainAssess.reasons.contains("custom_domain"))
    check(customPlainAssess.reasons.contains("messages=1"))
    check(assessNotice("founder@startup.example", emptyList()).autoNotice)
    // Custom-domain address not present in inbox still resolves by domain, but is
    // not materialized into the account/manual noticeAddresses set.
    val addressOnly = resolver(emptyList())
    check(addressOnly.mode("founder@startup.example") == NoticeMode.AUTO_NOTICE)
    check(addressOnly.noticeAddresses.isEmpty())
    val customManyPlain = listOf(
        noticeAccount(
            0,
            "self@example.com",
            (1..4).map { noticeLetter(it.toLong(), "promo@company.example", "问候", "周末愉快") }
        )
    )
    check(modeOf(customManyPlain, "promo@company.example") == NoticeMode.AUTO_NOTICE)

    // Personal providers keep the conservative heuristic: ordinary mail from
    // multiple different addresses (even sharing one domain) stays normal;
    // explicit noreply still wins; lookalike domains stay custom.
    val personalPlainMany = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "alice@gmail.com", "周末吃饭", "明天晚上一起吃饭吗？"),
                noticeLetter(2, "bob@gmail.com", "问候", "最近怎么样？"),
                noticeLetter(3, "carol@qq.com", "照片", "发你几张照片")
            )
        )
    )
    val personalPlainResolver = resolver(personalPlainMany)
    check(personalPlainResolver.mode("alice@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(personalPlainResolver.mode("bob@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(personalPlainResolver.mode("carol@qq.com") == NoticeMode.AUTO_NORMAL)
    check(personalPlainResolver.noticeAddresses.isEmpty())
    val personalNoreply = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "noreply@gmail.com", "问候", "普通邮件"),
                noticeLetter(2, "alice@qq.com", "周末", "你好")
            )
        )
    )
    val personalNoreplyResolver = resolver(personalNoreply)
    check(personalNoreplyResolver.mode("noreply@gmail.com") == NoticeMode.AUTO_NOTICE)
    check(personalNoreplyResolver.mode("alice@qq.com") == NoticeMode.AUTO_NORMAL)
    check(personalNoreplyResolver.noticeAddresses == setOf("noreply@gmail.com"))
    val subdomainPersonal = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "one@mail.qq.com", "问候", "普通邮件"),
                noticeLetter(2, "two@corp.qq.com", "问候", "普通邮件"),
                noticeLetter(3, "three@vip.163.com", "问候", "普通邮件")
            )
        )
    )
    check(resolver(subdomainPersonal).noticeAddresses.isEmpty())
    check(empty.mode("alice@notqq.com") == NoticeMode.AUTO_NOTICE)
    check(empty.mode("bob@qq.com.evil.example") == NoticeMode.AUTO_NOTICE)
    // Display name containing a custom domain never overrides the personal address.
    val displayCustom = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "\"boss@company.example\" <alice@gmail.com>", "问候", "普通邮件"))
        )
    )
    val displayCustomResolver = resolver(displayCustom)
    check(displayCustomResolver.mode("alice@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(displayCustomResolver.noticeAddresses.isEmpty())

    // Explicit core noreply/do-not-reply local parts remain strong evidence on
    // personal provider domains (custom domains are already automatic notices).
    val coreTrue = listOf(
        "noreply@gmail.com",
        "NO-REPLY@QQ.COM",
        "do-not-reply@163.com",
        "Do_Not_Reply@outlook.com",
        "donotreply@yahoo.com",
        "no.reply@icloud.com",
        "noreply+tag@proton.me"
    )
    for (address in coreTrue) {
        check(empty.mode(address) == NoticeMode.AUTO_NOTICE) { "expected core notice: $address" }
        check(empty.isNotice(address))
    }
    val coreFalse = listOf(
        "notify@gmail.com",
        "noreply-team@gmail.com",
        "no-replyx@gmail.com",
        "noreply.fan@qq.com",
        "mynoreply@163.com",
        "notno-reply@outlook.com",
        "support@noreply.gmail.com",
        "sender@noreply.gmail.com",
        "user+notify@gmail.com",
        "user+noreply@gmail.com",
        "noreply <user@gmail.com>"
    )
    for (address in coreFalse) {
        check(empty.mode(address) == NoticeMode.AUTO_NORMAL) { "false positive core notice: $address" }
    }
    val coreAccount = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "Service <noreply@163.com>", "系统消息"))
        )
    )
    val coreResolver = resolver(coreAccount)
    check(coreResolver.mode("noreply@163.com") == NoticeMode.AUTO_NOTICE)
    check("noreply@163.com" in coreResolver.noticeAddresses)

    // On personal providers, normal notify address is not enough alone;
    // transactional/auto evidence pushes it over.
    val plainNotify = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notify@gmail.com", "周末有空吗", "普通个人邮件，不是通知。"))
        )
    )
    check(modeOf(plainNotify, "notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    val verificationChinese = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "alerts@qq.com", "您的验证码", "您的验证码是 482913，请勿泄露。"))
        )
    )
    check(modeOf(verificationChinese, "alerts@qq.com") == NoticeMode.AUTO_NOTICE)
    val verificationEnglish = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notify@gmail.com", "Your verification code", "Use code 482913 to verify your email."))
        )
    )
    check(modeOf(verificationEnglish, "notify@gmail.com") == NoticeMode.AUTO_NOTICE)
    val displayCandidateCode = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "系统通知 <user@gmail.com>", "您的验证码", "验证码 123456"))
        )
    )
    check(modeOf(displayCandidateCode, "user@gmail.com") == NoticeMode.AUTO_NOTICE)
    check(modeOf(displayCandidateCode, "系统通知 <user@gmail.com>") == NoticeMode.AUTO_NOTICE)
    val autoGenerated = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notify@gmail.com", "系统消息", "此邮件由系统自动发送，请勿回复。"))
        )
    )
    check(modeOf(autoGenerated, "notify@gmail.com") == NoticeMode.AUTO_NOTICE)
    val noReplyNotice = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notify@gmail.com", "问候", "请勿回复此邮件。"))
        )
    )
    check(modeOf(noReplyNotice, "notify@gmail.com") == NoticeMode.AUTO_NOTICE)
    val taggedNotify = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notify+tag@gmail.com", "您的验证码", "验证码 123456"))
        )
    )
    check(modeOf(taggedNotify, "notify+tag@gmail.com") == NoticeMode.AUTO_NOTICE)

    // Single ambiguous mail and ordinary marketing/personal mail stay normal on
    // personal provider domains.
    val personal = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "alice@qq.com", "周末吃饭", "明天晚上一起吃饭吗？"),
                noticeLetter(2, "alice@qq.com", "照片", "发你几张照片")
            )
        )
    )
    check(modeOf(personal, "alice@qq.com") == NoticeMode.AUTO_NORMAL)
    val friendCode = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "alice@qq.com", "刚才的验证码", "刚才那个验证码是多少？"))
        )
    )
    check(modeOf(friendCode, "alice@qq.com") == NoticeMode.AUTO_NORMAL)
    val marketing = listOf(
        noticeAccount(
            0,
            "self@example.com",
            (1..4).map { noticeLetter(it.toLong(), "news@163.com", "限时优惠", "本周精选好物，点击退订。") }
        )
    )
    check(modeOf(marketing, "news@163.com") == NoticeMode.AUTO_NORMAL)
    val promo = listOf(
        noticeAccount(
            0,
            "self@example.com",
            (1..3).map {
                noticeLetter(it.toLong(), "promo@gmail.com", "会员专享", "优惠活动，请勿回复此邮件，退订请点击。")
            }
        )
    )
    check(modeOf(promo, "promo@gmail.com") == NoticeMode.AUTO_NORMAL)
    val singleOrder = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "shop@gmail.com", "订单确认", "您的订单已发货，订单号 123456。"))
        )
    )
    check(modeOf(singleOrder, "shop@gmail.com") == NoticeMode.AUTO_NORMAL)
    val singleEnglish = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "shop@gmail.com", "Password reset", "Click the link to reset your password."))
        )
    )
    check(modeOf(singleEnglish, "shop@gmail.com") == NoticeMode.AUTO_NORMAL)
    val orderMarketing = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "orders@126.com", "您的订单专享优惠", "订单专享好礼，点击查看。"))
        )
    )
    check(modeOf(orderMarketing, "orders@126.com") == NoticeMode.AUTO_NORMAL)
    val englishMarketing = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "promo@gmail.com", "Your order is waiting", "Complete your purchase today."))
        )
    )
    check(modeOf(englishMarketing, "promo@gmail.com") == NoticeMode.AUTO_NORMAL)

    // Same-address multi-mail and multi-account aggregation with ratio dilution.
    val splitAccounts = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "shop@gmail.com", "安全提醒", "检测到异常登录，请及时处理。"))
        ),
        noticeAccount(
            1,
            "other@example.com",
            listOf(noticeLetter(2, "shop@gmail.com", "账单通知", "您的账单已生成。", time = 2))
        )
    )
    check(modeOf(listOf(splitAccounts[0]), "shop@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(modeOf(listOf(splitAccounts[1]), "shop@gmail.com") == NoticeMode.AUTO_NORMAL)
    val aggregated = resolver(splitAccounts)
    check(aggregated.mode("shop@gmail.com") == NoticeMode.AUTO_NOTICE)
    check("shop@gmail.com" in aggregated.noticeAddresses)

    val twoSameAccount = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "shop@gmail.com", "安全提醒", "异常登录提醒"),
                noticeLetter(2, "shop@gmail.com", "密码重置", "点击重置密码")
            )
        )
    )
    check(modeOf(twoSameAccount, "shop@gmail.com") == NoticeMode.AUTO_NOTICE)

    val diluted = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "shop@gmail.com", "安全提醒", "异常登录提醒"),
                noticeLetter(2, "shop@gmail.com", "问候", "你好"),
                noticeLetter(3, "shop@gmail.com", "问候", "最近怎么样"),
                noticeLetter(4, "shop@gmail.com", "问候", "周末愉快"),
                noticeLetter(5, "shop@gmail.com", "问候", "保重")
            )
        )
    )
    check(modeOf(diluted, "shop@gmail.com") == NoticeMode.AUTO_NORMAL)
    val dilutedNotify = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "notify@gmail.com", "验证码", "验证码 123456"),
                noticeLetter(2, "notify@gmail.com", "问候", "你好"),
                noticeLetter(3, "notify@gmail.com", "问候", "最近怎么样"),
                noticeLetter(4, "notify@gmail.com", "问候", "周末愉快"),
                noticeLetter(5, "notify@gmail.com", "问候", "保重")
            )
        )
    )
    check(modeOf(dilutedNotify, "notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    val consistentRatio = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(1, "shop@gmail.com", "安全提醒", "异常登录提醒"),
                noticeLetter(2, "shop@gmail.com", "账单通知", "您的账单已生成"),
                noticeLetter(3, "shop@gmail.com", "密码重置", "点击重置密码"),
                noticeLetter(4, "shop@gmail.com", "问候", "你好"),
                noticeLetter(5, "shop@gmail.com", "问候", "最近怎么样")
            )
        )
    )
    check(modeOf(consistentRatio, "shop@gmail.com") == NoticeMode.AUTO_NOTICE)

    val caseAggregate = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "Shop <Notify@Outlook.COM>", "您的验证码", "验证码 123456"))
        ),
        noticeAccount(
            1,
            "other@example.com",
            listOf(noticeLetter(2, "NOTIFY@outlook.com", "订单确认", "订单号 998877"))
        )
    )
    val caseResolver = resolver(caseAggregate)
    check(caseResolver.mode("notify@outlook.com") == NoticeMode.AUTO_NOTICE)
    check(caseResolver.noticeAddresses == setOf("notify@outlook.com"))

    // Display-name/substring spoofing and personal provider subdomains never
    // mark a normal personal address as a notice.
    val spoofDomain = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "support@noreply.gmail.com", "问候", "普通邮件"))
        )
    )
    check(modeOf(spoofDomain, "support@noreply.gmail.com") == NoticeMode.AUTO_NORMAL)
    val spoofDomainNotify = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notify@noreply.gmail.com", "问候", "普通邮件"))
        )
    )
    check(modeOf(spoofDomainNotify, "notify@noreply.gmail.com") == NoticeMode.AUTO_NORMAL)
    val spoofDisplayAddress = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "noreply@bank.example <user@gmail.com>", "问候", "普通邮件"))
        )
    )
    val spoofResolver = resolver(spoofDisplayAddress)
    check(spoofResolver.mode("user@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(spoofResolver.noticeAddresses.isEmpty())
    val spoofDisplayWithCode = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "noreply@bank.example <user@gmail.com>", "您的验证码", "验证码 123456"))
        )
    )
    check(modeOf(spoofDisplayWithCode, "user@gmail.com") == NoticeMode.AUTO_NORMAL)
    val spoofDisplayNoReply = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "\"No Reply\" <user@gmail.com>", "问候", "普通邮件"))
        )
    )
    check(modeOf(spoofDisplayNoReply, "user@gmail.com") == NoticeMode.AUTO_NORMAL)
    val spoofDisplayNotify = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "\"notify\" <user@gmail.com>", "问候", "普通邮件"))
        )
    )
    check(modeOf(spoofDisplayNotify, "user@gmail.com") == NoticeMode.AUTO_NORMAL)
    // A custom domain in the display name never marks the personal address, and
    // querying by address is independent from other addresses.
    val spoofDisplayCustom = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "\"boss@company.example\" <user@gmail.com>", "问候", "普通邮件"))
        )
    )
    val spoofDisplayCustomResolver = resolver(spoofDisplayCustom)
    check(spoofDisplayCustomResolver.mode("user@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(spoofDisplayCustomResolver.noticeAddresses.isEmpty())
    val substringNotify = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notifyme@gmail.com", "您的验证码", "验证码 123456"))
        )
    )
    check(modeOf(substringNotify, "notifyme@gmail.com") == NoticeMode.AUTO_NORMAL)
    val substringMyNotify = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "mynotify@gmail.com", "您的验证码", "验证码 123456"))
        )
    )
    check(modeOf(substringMyNotify, "mynotify@gmail.com") == NoticeMode.AUTO_NORMAL)
    val plusTagUser = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "user+notify@gmail.com", "您的验证码", "验证码 123456"))
        )
    )
    check(modeOf(plusTagUser, "user+notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    val domainNoreply = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "alice@notify.gmail.com", "问候", "普通邮件"))
        )
    )
    check(modeOf(domainNoreply, "alice@notify.gmail.com") == NoticeMode.AUTO_NORMAL)

    // Invalid headers and invalid From/Reply-To values never contribute.
    val invalidMessages = listOf(
        "a@example.com, b@example.org",
        "Group: a@example.com;",
        "a@example.com\r\nBcc: b@example.org",
        "bad"
    ).mapIndexed { index, from ->
        noticeLetter((index + 1).toLong(), from, "您的验证码", "验证码 123456")
    } + listOf(noticeLetter(10, "notify@gmail.com", "问候", "普通邮件"))
    val invalidAccount = listOf(noticeAccount(0, "self@example.com", invalidMessages))
    val invalidResolver = resolver(invalidAccount)
    check(invalidResolver.mode("notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(invalidResolver.mode("bad") == NoticeMode.AUTO_NORMAL)
    check(invalidResolver.noticeAddresses.isEmpty())

    val diffReplyNormal = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "notify@gmail.com", "问候", "普通邮件", replyTo = "support@example.com"))
        )
    )
    check(modeOf(diffReplyNormal, "notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    val diffReplyTx = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "shop@gmail.com", "您的验证码", "验证码 123456", replyTo = "support@example.com"))
        )
    )
    check(modeOf(diffReplyTx, "shop@gmail.com") == NoticeMode.AUTO_NOTICE)
    val invalidReply = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "shop@gmail.com", "您的验证码", "验证码 123456", replyTo = "bad, other@example.com"))
        )
    )
    check(modeOf(invalidReply, "shop@gmail.com") == NoticeMode.AUTO_NORMAL)
    val sameReply = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(noticeLetter(1, "shop@gmail.com", "您的验证码", "验证码 123456", replyTo = "SHOP@gmail.com"))
        )
    )
    check(modeOf(sameReply, "shop@gmail.com") == NoticeMode.AUTO_NORMAL)

    // HTML fallback is used only when plain body is blank and strips style/script.
    val htmlFallback = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(
                    1,
                    "notify@gmail.com",
                    "通知",
                    body = "",
                    html = "<html><head><style>.notify{color:red}</style></head><body>您的验证码是 <b>123456</b></body></html>"
                )
            )
        )
    )
    check(modeOf(htmlFallback, "notify@gmail.com") == NoticeMode.AUTO_NOTICE)
    val htmlNoise = listOf(
        noticeAccount(
            0,
            "self@example.com",
            listOf(
                noticeLetter(
                    1,
                    "alice@gmail.com",
                    "问候",
                    body = null,
                    html = "<div class=\"notification\">周末愉快</div>"
                )
            )
        )
    )
    check(modeOf(htmlNoise, "alice@gmail.com") == NoticeMode.AUTO_NORMAL)

    // Same-message signal dedupe and deterministic reasons/score.
    val dedupCode = assessNotice(
        "notify@gmail.com",
        listOf(noticeLetter(1, "notify@gmail.com", "验证码", "验证码 123456 验证码 123456"))
    )
    check(dedupCode.autoNotice && dedupCode.score == 5) { "dedup code score ${dedupCode.score}" }
    check(dedupCode.reasons.contains("local_candidate"))
    check(dedupCode.reasons.any { it.startsWith("transactional:") })
    val dedupAuto = assessNotice(
        "notify@gmail.com",
        listOf(noticeLetter(1, "notify@gmail.com", "系统消息", "此邮件由系统自动发送，请勿回复。"))
    )
    check(dedupAuto.autoNotice && dedupAuto.score == 4) { "dedup auto score ${dedupAuto.score}" }
    val sameCandidate = assessNotice(
        "notify@gmail.com",
        listOf(noticeLetter(1, "Notification <notify@gmail.com>", "问候", "你好"))
    )
    check(!sameCandidate.autoNotice && sameCandidate.score == 2) { "candidate dedupe ${sameCandidate.score}" }
    val plainCandidate = assessNotice(
        "notify@gmail.com",
        listOf(noticeLetter(1, "notify <notify@gmail.com>", "问候", "你好"))
    )
    check(plainCandidate.score == 2)
    val wrongSender = assessNotice(
        "notify@gmail.com",
        listOf(noticeLetter(1, "alice@gmail.com", "您的验证码", "验证码 123456"))
    )
    check(!wrongSender.autoNotice && wrongSender.score == 2)
    val invalidAssessment = assessNotice("bad", listOf(noticeLetter(1, "bad", "验证码", "验证码 123456")))
    check(!invalidAssessment.autoNotice && invalidAssessment.score == 0)
    check(invalidAssessment.reasons.contains("invalid_address"))
    val reversedAccounts = listOf(splitAccounts[1], splitAccounts[0])
    check(resolver(reversedAccounts).mode("shop@gmail.com") == NoticeMode.AUTO_NOTICE)

    // Manual override persistence: independent LocalVault row, versioned JSON,
    // normalization/dedupe, corruption fail-closed and independence from book/VIP/hidden.
    val vault = LocalVault()
    check(loadNoticeOverrides(vault) == NoticeOverrides())
    vault.write("app", "settings", "theme", "dark")
    val book = ContactBook(
        people = listOf(
            SavedContact(id = "p-alice", name = "Alice", emails = listOf("Alice@Example.com"), vip = true),
            SavedContact(id = "p-bob", name = "Bob", emails = listOf("bob@example.com"), vip = false)
        ),
        hidden = setOf("hidden@example.com")
    )
    saveContactBook(vault, book)
    val overrides = NoticeOverrides(
        mapOf(
            "Notify@Example.COM" to true,
            "alice@example.com" to false,
            "noreply@example.com" to true
        )
    )
    saveNoticeOverrides(vault, overrides)
    val loaded = loadNoticeOverrides(vault)
    check(loaded.manual == mapOf(
        "notify@example.com" to true,
        "alice@example.com" to false,
        "noreply@example.com" to true
    ))
    check(loadContactBook(vault) == book)
    check(vault.read("app", "settings", "theme") == "dark")
    check(vault.refs(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND) == listOf(CONTACT_BOOK_REF))
    check(vault.refs(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND) == listOf(NOTICE_OVERRIDES_REF))
    val persistedResolver = buildNoticeResolver(emptyList(), loaded)
    check(persistedResolver.mode("notify@example.com") == NoticeMode.MANUAL_NOTICE)
    check(persistedResolver.mode("alice@example.com") == NoticeMode.MANUAL_NORMAL)
    check(persistedResolver.mode("noreply@example.com") == NoticeMode.MANUAL_NOTICE)
    check(persistedResolver.noticeAddresses == setOf("notify@example.com", "noreply@example.com"))

    // Changing/deleting/hiding/VIP contacts never touches notice overrides, and vice versa.
    val changedBook = book.remove("p-bob").upsert(
        SavedContact(id = "p-alice", name = "Alice VIP", emails = listOf("alice@example.com"), vip = false)
    ).hide("notify@example.com")
    saveContactBook(vault, changedBook)
    check(loadContactBook(vault) == changedBook)
    check(loadNoticeOverrides(vault).manual == loaded.manual)
    saveNoticeOverrides(vault, NoticeOverrides(mapOf("notify@example.com" to false)))
    check(loadNoticeOverrides(vault).manual == mapOf("notify@example.com" to false))
    check(loadContactBook(vault) == changedBook)

    // Duplicate normalized entries with the same value dedupe; conflicting values reject.
    saveNoticeOverrides(vault, NoticeOverrides(mapOf("Notify@Example.COM" to true, "notify@example.com" to true)))
    check(loadNoticeOverrides(vault).manual == mapOf("notify@example.com" to true))
    val beforeInvalidSave = vault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF)
    check(expectNoticeValidation {
        saveNoticeOverrides(vault, NoticeOverrides(mapOf("notify@example.com" to true, "NOTIFY@EXAMPLE.COM" to false)))
    }.contains("冲突"))
    check(vault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF) == beforeInvalidSave)
    check(expectNoticeValidation {
        saveNoticeOverrides(vault, NoticeOverrides(mapOf("bad" to true)))
    }.contains("格式"))
    check(vault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF) == beforeInvalidSave)
    val tooMany = LinkedHashMap<String, Boolean>()
    for (i in 0..NOTICE_OVERRIDES_MAX_ENTRIES) tooMany["u$i@example.com"] = true
    check(expectNoticeValidation {
        saveNoticeOverrides(vault, NoticeOverrides(tooMany))
    }.contains("上限"))
    check(vault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF) == beforeInvalidSave)

    // Corrupt/unsupported/oversized payloads fail closed and keep the stored row intact.
    val corruptVault = LocalVault()
    val badPayloads = listOf(
        "{not json",
        "[]",
        "{}",
        """{"version":2,"manual":{}}""",
        """{"version":1}""",
        """{"version":1,"manual":[]}""",
        """{"version":1,"manual":{"bad":true}}""",
        """{"version":1,"manual":{"a@example.com":"yes"}}""",
        """{"version":1,"manual":{"a@example.com":1}}""",
        """{"version":1,"manual":{"a@example.com":null}}""",
        """{"version":1,"manual":{"A@Example.com":true,"a@example.com":false}}"""
    )
    for (bad in badPayloads) {
        corruptVault.write(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF, bad)
        val message = expectNoticeStorage { loadNoticeOverrides(corruptVault) }
        check(message.isNotEmpty())
        check(message.contains("通知设置") || message.contains("损坏") || message.contains("版本"))
        check(corruptVault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF) == bad)
    }
    val oversized = "x".repeat(NOTICE_OVERRIDES_MAX_BYTES)
    corruptVault.write(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF, oversized)
    check(expectNoticeStorage { loadNoticeOverrides(corruptVault) }.contains("过大"))
    check(corruptVault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF) == oversized)
    val manyJson = buildString {
        append("""{"version":1,"manual":{""")
        for (i in 0..NOTICE_OVERRIDES_MAX_ENTRIES) {
            if (i > 0) append(',')
            append("\"u$i@example.com\":true")
        }
        append("}}")
    }
    corruptVault.write(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF, manyJson)
    check(expectNoticeStorage { loadNoticeOverrides(corruptVault) }.contains("上限"))
    check(corruptVault.read(CONTACT_BOOK_OWNER, NOTICE_OVERRIDES_KIND, NOTICE_OVERRIDES_REF) == manyJson)
    corruptVault.write(
        CONTACT_BOOK_OWNER,
        NOTICE_OVERRIDES_KIND,
        NOTICE_OVERRIDES_REF,
        """{"version":1,"manual":{"Notify@Example.com":true,"notify@example.com":true}}"""
    )
    check(loadNoticeOverrides(corruptVault).manual == mapOf("notify@example.com" to true))
    corruptVault.write(
        CONTACT_BOOK_OWNER,
        NOTICE_OVERRIDES_KIND,
        NOTICE_OVERRIDES_REF,
        """{"version":1,"manual":{}}"""
    )
    check(loadNoticeOverrides(corruptVault) == NoticeOverrides())

    // Pure update rule shared with ContactStore.setNotice.
    val baseOverrides = NoticeOverrides()
    val marked = baseOverrides.withNotice("Notify@Example.COM", true)
    check(marked.manual == mapOf("notify@example.com" to true))
    val manualFalse = marked.withNotice("notify@example.com", false)
    check(manualFalse.manual == mapOf("notify@example.com" to false))
    val restored = manualFalse.withNotice("notify@example.com", null)
    check(restored.manual.isEmpty())
    check(baseOverrides.manual.isEmpty())
    check(marked.withNotice("other@example.com", null).manual == marked.manual)
    check(expectNoticeValidation { baseOverrides.withNotice("bad", true) }.contains("格式"))
    check(expectNoticeValidation { baseOverrides.withNotice("a@example.com, b@example.org", false) }.contains("格式"))
    check(expectNoticeValidation { baseOverrides.withNotice("a@example.com\r\nBcc: x@example.org", true) }.contains("格式"))
    val maxBase = NoticeOverrides((0 until NOTICE_OVERRIDES_MAX_ENTRIES).associate { "u$it@example.com" to true })
    check(expectNoticeValidation { maxBase.withNotice("new@example.com", true) }.contains("上限"))
    check(maxBase.withNotice("u0@example.com", false).manual["u0@example.com"] == false)
    check(maxBase.withNotice("u0@example.com", null).manual.size == NOTICE_OVERRIDES_MAX_ENTRIES - 1)
    check(noticeAddressKey("  Alice@Example.COM  ") == "alice@example.com")
    check(noticeAddressKey("Alice <ALICE@EXAMPLE.COM>") == "alice@example.com")
    for (bad in badHeaders) check(noticeAddressKey(bad) == null) { "invalid key accepted: $bad" }

    // Empty and multi-account resolver sets.
    val emptyResolver = buildNoticeResolver(emptyList(), NoticeOverrides())
    check(emptyResolver.noticeAddresses.isEmpty())
    check(emptyResolver.mode("noreply@gmail.com") == NoticeMode.AUTO_NOTICE)
    check(emptyResolver.mode("notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(emptyResolver.mode("notify@example.com") == NoticeMode.AUTO_NOTICE)
    check(emptyResolver.mode("manual@example.com") == NoticeMode.AUTO_NOTICE)
    val multiResolver = buildNoticeResolver(
        listOf(
            noticeAccount(0, "self@example.com", listOf(noticeLetter(1, "noreply@gmail.com", "x"))),
            noticeAccount(1, "self@example.com", listOf(noticeLetter(2, "notify@gmail.com", "y")))
        ),
        NoticeOverrides(mapOf("plain@example.com" to true))
    )
    check(multiResolver.noticeAddresses == setOf("noreply@gmail.com", "plain@example.com"))
    check(multiResolver.mode("noreply@gmail.com") == NoticeMode.AUTO_NOTICE)
    check(multiResolver.mode("notify@gmail.com") == NoticeMode.AUTO_NORMAL)
    check(multiResolver.mode("plain@example.com") == NoticeMode.MANUAL_NOTICE)
    val customMultiResolver = buildNoticeResolver(
        listOf(
            noticeAccount(
                0,
                "self@example.com",
                listOf(
                    noticeLetter(1, "alice@company.example", "周末", "普通私人邮件"),
                    noticeLetter(2, "Bob <bob@company.example>", "问候", "你好")
                )
            )
        ),
        NoticeOverrides(mapOf("alice@company.example" to false))
    )
    check(customMultiResolver.noticeAddresses == setOf("bob@company.example"))
    check(customMultiResolver.mode("alice@company.example") == NoticeMode.MANUAL_NORMAL)
    check(customMultiResolver.mode("bob@company.example") == NoticeMode.AUTO_NOTICE)

    println("Notification: domain auto-notice (consumer provider set excluded), manual priority, personal-provider noreply/heuristics, aggregation ratios, spoofing/invalid headers, reply-to weakness, JSON roundtrip/corruption fail-closed, book/VIP/hidden independence and store pure rules OK")
}
