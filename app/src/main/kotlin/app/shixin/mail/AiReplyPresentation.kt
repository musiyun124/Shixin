package app.shixin.mail

/** Display-only rules. No saved preferences, requests, or mail content caching. */
internal const val AI_REPLY_INTENT_LIMIT = 1400
private const val AI_REPLY_INTENT_COUNT_THRESHOLD = 1200

internal data class AiReplyQuickIntent(val label: String, val text: String)

// A tap only fills the intent; it never generates or submits a reply.
internal val AI_REPLY_QUICK_INTENTS = listOf(
    AiReplyQuickIntent("确认收到", "确认收到，谢谢。"),
    AiReplyQuickIntent("同意安排", "同意这个安排。"),
    AiReplyQuickIntent("补充信息", "需要更多信息。"),
    AiReplyQuickIntent("稍后答复", "稍后答复。"),
)

internal val AI_REPLY_LENGTHS = listOf(
    "short" to "简短",
    "standard" to "标准",
    "detailed" to "详细",
)

internal val AI_REPLY_TONES = listOf(
    "natural" to "自然",
    "formal" to "正式",
    "friendly" to "友好",
    "concise" to "简洁",
)

internal fun shouldShowAiReplyIntentCount(focused: Boolean, length: Int): Boolean =
    focused || length >= AI_REPLY_INTENT_COUNT_THRESHOLD

internal fun appendAiReplyQuickIntent(intent: String, quick: AiReplyQuickIntent): String = when {
    intent.isBlank() -> quick.text
    intent.contains(quick.text) -> intent
    else -> intent.trimEnd() + "\n" + quick.text
}.take(AI_REPLY_INTENT_LIMIT)

/** Default-visible scope; an unknown caller keeps its complete disclosure rather than guessing. */
internal fun compactAiReplyDisclosure(service: String?, contextDescription: String): String {
    val content = when (contextDescription) {
        AI_REPLY_DRAFT_SCOPE -> "当前草稿主题与正文"
        AI_REPLY_SOURCE_SCOPE -> "原邮件主题与正文、当前草稿正文"
        else -> return aiReplyDisclosure(service, contextDescription)
    }
    return "生成时将$content、回复要求和选项发送至${service ?: "所选 AI 服务"}。\n不含附件，不会自动发送邮件。"
}

/** Unknown/custom values remain visible rather than being mislabelled as the default. */
internal fun aiReplyOptionsSummary(options: AiTaskOptions): String {
    fun label(choices: List<Pair<String, String>>, value: String): String =
        choices.firstOrNull { it.first == value }?.second ?: value.ifBlank { "默认" }
    val language = when (options.language) {
        "跟随原文" -> "跟随原邮件"
        else -> options.language.ifBlank { "默认" }
    }
    return listOf(label(AI_REPLY_LENGTHS, options.length), label(AI_REPLY_TONES, options.tone), language)
        .joinToString(" · ")
}
