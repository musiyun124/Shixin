package app.shixin.mail

// Synthetic mails only. Covers keyword variants, separators and the common
// numbers in a real message that must never be offered as a code.
fun main() {
    fun code(vararg parts: String?) = verificationCode(*parts)

    check(code("【演示】您的验证码为 483920，5 分钟内有效") == "483920")
    check(code("验证码：１２３４５６") == "123456")
    check(code("验证码 483 920") == "483920")
    check(code("验证码 483-920") == "483920")
    check(code("Your verification code is 950213") == "950213")
    check(code("Your security code: 8842") == "8842")
    check(code("One-time password 4471") == "4471")
    check(code("登录码 A1B2C3") == "A1B2C3")

    // The subject carries the code even when the body is only boilerplate.
    check(code("验证码 552014", "本邮件由系统发送，请勿回复") == "552014")
    check(code("您的验证码", "123456 是本次登录的校验码") == "123456")

    // Numbers that are not codes: phones, orders, amounts, dates and identifiers.
    check(code("验证码已发送，请拨打 4001234567 咨询") == null)
    check(code("验证码登录遇到问题请拨打 04118886666") == null)
    check(code("订单号 20240506123456 已发出") == null)
    check(code("验证码通知：快递单号 77345678901234 已签收") == null)
    check(code("验证码服务费的金额 1896 元") == null)
    check(code("验证码有效期至 2025年12月31日") == null)
    check(code("验证码说明 v1.25.308 已更新") == null)
    check(code("验证码余额 1234.56 元") == null)
    check(code("验证码 0000 为默认占位") == null)

    // No keyword at all: stay silent instead of guessing.
    check(code("会议改到 2026-03-09 下午三点") == null)
    check(code("会议安排 483920") == null)
    check(code("", null) == null)
    check(code(null) == null)

    // A nearby order number must not shadow the real code.
    check(code("订单号 12345678，验证码 9042", null) == "9042")
    // The keyword must be close to the number; a far away code is not offered.
    check(code("验证码已发送，" + "填".repeat(60) + " 483920") == null)

    println("Verify code: 25 checks OK (keywords, separators, phones, orders, amounts, dates)")
}
