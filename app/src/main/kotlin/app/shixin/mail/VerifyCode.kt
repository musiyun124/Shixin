package app.shixin.mail

// Reader-only helper: show a code the mail itself names so it can be copied in one tap.
// The text is scanned on the device and never stored, logged or sent to any service.

private val codeKeywords = Regex(
    "验证码|校验码|验证代码|动态码|动态密码|确认码|登录码|安全码|" +
        "verification\\s*code|security\\s*code|login\\s*code|confirmation\\s*code|" +
        "one[-\\s]?time\\s*(?:code|password)|passcode|OTP|code\\s*(?:is|:|：)",
    RegexOption.IGNORE_CASE
)

// "123 456" and "123-456" are one code, not two numbers.
private val numericCode = Regex("(?<![0-9])(?:[0-9]{3}[ \\-][0-9]{3}|[0-9]{4,8})(?![0-9])")
private val mixedCode = Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4,8}(?![A-Za-z0-9])")

// Numbers that end a sentence, mark an amount, a date or a range are not codes.
private const val CODE_UNITS = "年月日号%元块万亿人条次"

private fun normalized(text: String) = text
    .replace('\u3000', ' ')
    .replace("\u200B", "")
    .replace("\uFEFF", "")
    .map { ch -> if (ch in '０'..'９') ('0' + (ch - '０')) else ch }
    .joinToString("")

private fun acceptable(value: String, before: Char?, after: String, contextBefore: String): Boolean {
    val digits = value.count { it.isDigit() }
    if (value.length !in 4..8 || digits == 0) return false
    if (value.count { it.isLetter() } == 0 && value.toSet().size == 1) return false
    if (before != null && before in "¥￥$€+-_/·") return false
    if (before != null && before.lowercaseChar() == 'v') return false
    // "123-4567" inside a phone number must not become a code.
    if (after.startsWith("-") && after.getOrNull(1)?.isDigit() == true) return false
    if (after.startsWith(".") && after.getOrNull(1)?.isDigit() == true) return false
    val next = after.trimStart().firstOrNull()
    if (next != null && next in CODE_UNITS) return false
    // Phone, order and amount wording right before the number means it is not a code.
    if (listOf("电话", "手机", "热线", "客服", "快递", "单号", "订单", "金额", "价格", "运费", "余额")
            .any { contextBefore.contains(it) }) return false
    return true
}

// Shortest window after a keyword, never spanning a blank line.
private fun pick(window: String): String? {
    var best: Triple<Int, Int, String>? = null
    fun consider(range: IntRange, raw: String) {
        val value = raw.filter { it.isDigit() || it.isLetter() }
        if (value.isEmpty()) return
        val letters = value.count { it.isLetter() }
        if (letters > 0 && value.count { it.isDigit() } == 0) return
        if (!acceptable(value, window.getOrNull(range.first - 1), window.substring(range.last + 1),
                window.substring(0, range.first))) return
        val digits = value.count { it.isDigit() }
        val score = when {
            digits == 6 && letters == 0 -> 3
            digits in 5..8 -> 2
            else -> 1
        }
        val current = best
        if (current == null || score > current.first || (score == current.first && range.first < current.second)) {
            best = Triple(score, range.first, value)
        }
    }
    for (match in numericCode.findAll(window)) consider(match.range, match.value)
    for (match in mixedCode.findAll(window)) {
        val value = match.value
        if (value.any { it.isDigit() } && value.any { it.isLetter() }) consider(match.range, value)
    }
    return best?.third
}

// The subject is scanned first: codes there are usually the whole point of the mail.
internal fun verificationCode(vararg parts: String?): String? {
    val text = normalized(parts.filterNotNull().joinToString("\n"))
    if (text.isBlank()) return null
    for (keyword in codeKeywords.findAll(text)) {
        val start = keyword.range.last + 1
        if (start >= text.length) continue
        val window = text.substring(start, minOf(text.length, start + 48)).substringBefore("\n\n")
        pick(window)?.let { return it }
    }
    return null
}
