package app.shixin.mail

/** Composition-scoped only. No saved state, disk cache, pending click, or resume trigger. */
internal data class AiSummaryOutput(val text: String, val service: String)

internal data class AiSummarySession(
    val sequence: Int = 0,
    val running: Boolean = false,
    val requestService: String? = null,
    val output: AiSummaryOutput? = null,
) {
    /** Called only by the generate/retry button. A disabled click is discarded, never queued. */
    fun begin(active: Boolean, ready: Boolean, service: String): AiSummarySession =
        if (!active || !ready || running) this
        else AiSummarySession(sequence + 1, true, service)

    fun complete(token: Int, text: String): AiSummarySession =
        if (token != sequence || !running || text.isBlank()) this
        else copy(running = false, output = AiSummaryOutput(text.trim(), requireNotNull(requestService)))

    fun finish(token: Int): AiSummarySession =
        if (token == sequence) copy(running = false) else this

    fun cancel(discard: Boolean = false): AiSummarySession =
        copy(sequence = sequence + 1, running = false, requestService = null,
            output = if (discard) null else output)
}

internal fun aiSummaryDisclosure(session: AiSummarySession, configuredService: String?): String {
    val output = session.output
    return if (output != null) "由${output.service}生成 · 请核对原文"
    else "将主题与正文发送至${session.requestService ?: configuredService ?: "所选 AI 服务"}，不含附件。"
}

internal const val AI_REPLY_DRAFT_SCOPE = "仅使用当前草稿主题与正文，不包含未提供的原邮件。"
internal const val AI_REPLY_SOURCE_SCOPE = "使用本封原邮件的主题与正文、当前草稿正文，不包含附件或其他邮件。"

/** The parent supplies the actual scope, including an existing reply draft when applicable. */
internal fun aiReplyDisclosure(service: String?, contextDescription: String): String {
    // Preserve the parent's exact scope: a reply sends the original subject, not the draft subject.
    val attachmentExclusion = if ("附件" in contextDescription) "" else "不含附件；"
    return "$contextDescription\n生成时将上述内容、回复意图和选项发送至${service ?: "所选 AI 服务"}；${attachmentExclusion}不会自动发送。"
}

internal data class AiReplySnapshot(
    val contextKey: String,
    val subject: String,
    val body: String,
    val intent: String,
    val options: AiTaskOptions,
)

/** Used both after async configuration checks and immediately before applying a result. */
internal fun aiReplySnapshotMatches(expected: AiReplySnapshot, current: AiReplySnapshot): Boolean =
    expected == current

/** No changes to recipients, attachment references, reply parent, or draft identity. */
internal fun insertAiReply(current: Draft, expected: Draft, suggestion: String): Draft? {
    if (current != expected || current.uncertain) return null
    val clean = suggestion.trim()
    if (clean.isEmpty() || clean.length > AI_MAIL_MAX_OUTPUT_CHARS) return null
    val body = if (current.body.isBlank()) clean else "$clean\n\n${current.body}"
    if (body.length > 140000) return null
    return current.copy(body = body)
}
