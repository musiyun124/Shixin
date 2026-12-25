package app.shixin.mail

internal const val EXPORT_NO_TRANSLATION_REASON = "此邮件尚无可用译文，请先在阅读页翻译"

/** 从阅读页内存状态传入的可选快照；没有可传 null。 */
internal data class ExportTranslationMemory(
    val engine: String = "google",           // "google" | "ai"
    val aiPlan: TextPlan? = null,
    val aiValues: List<String>? = null,
    val aiComplete: Boolean = false,
    val language: String = "",
)

internal sealed class ExportTranslationData {
    data class Google(val plan: GooglePlan, val result: GoogleResult) : ExportTranslationData()
    data class Ai(val plan: TextPlan, val values: List<String>) : ExportTranslationData()
}

internal data class ExportTranslationContent(
    val subject: String?,
    val translatedBodyHtml: String?,
    val bilingualBodyHtml: String?,
)

internal data class ExportTranslationAvailability(
    val data: ExportTranslationData?,
    val reason: String,
)

internal fun exportEscapeHtml(value: String): String = buildString(value.length + 16) {
    for (ch in value) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(ch)
        }
    }
}

internal fun exportPlainParagraphs(plainText: String): String {
    val normalized = plainText.replace("\r\n", "\n").replace('\r', '\n')
    if (normalized.isBlank()) return ""
    return normalized.split(Regex("\n{2,}")).mapNotNull { block ->
        if (block.isBlank()) null else "<p>${exportEscapeHtml(block).replace("\n", "<br>")}</p>"
    }.joinToString("")
}

internal fun bilingualAiValuesValid(plan: TextPlan, values: List<String>): Boolean {
    if (values.isEmpty() || values.size != plan.originals.size) return false
    val translatedIndices = runCatching { plan.batches().flatten() }.getOrNull() ?: return false
    return translatedIndices.all { values[it].isNotBlank() }
}

/** 纯函数：内存 AI 完整译文快照是否可直接复用（引擎、原文逐条、语言与完成状态一致）。 */
internal fun exportMemoryAiData(
    memory: ExportTranslationMemory?, source: String, html: String?,
    language: String = "",
): ExportTranslationData.Ai? {
    if (memory == null || memory.engine != "ai" || !memory.aiComplete) return null
    val plan = memory.aiPlan ?: return null
    val values = memory.aiValues ?: return null
    if (!bilingualAiValuesValid(plan, values)) return null
    if (language.isNotBlank() &&
        (memory.language.isBlank() || !bilingualLanguageMatches(memory.language, language))
    ) return null
    // Rebuild the exact plan for current (source, html): rejects same-count different source text,
    // rich/plain downgrades (TextPlan.make fallback) and long-line split differences.
    val current = runCatching { TextPlan.make(source, html) }.getOrNull() ?: return null
    if (current.originals != plan.originals || current.rich != plan.rich) return null
    return ExportTranslationData.Ai(plan, values)
}

/** 纯函数：Google 缓存译文仅完整且非空时可用。 */
internal fun exportGoogleData(plan: GooglePlan, result: GoogleResult?): ExportTranslationAvailability =
    if (result != null && bilingualGoogleComplete(plan, result)) {
        ExportTranslationAvailability(ExportTranslationData.Google(plan, result), "")
    } else {
        ExportTranslationAvailability(null, EXPORT_NO_TRANSLATION_REASON)
    }

/** 纯函数：解析 AI 缓存 JSON 数组并校验数量与已译原文非空；解析失败/数量不符返回 null。 */
internal fun decodeAiExportValues(plan: TextPlan, raw: String?): List<String>? {
    if (raw == null) return null
    return runCatching {
        val arr = org.json.JSONArray(raw)
        val values = List(arr.length()) { i ->
            val item = arr.opt(i)
            if (item !is String) throw IllegalArgumentException("非字符串译文")
            item
        }
        values.takeIf { bilingualAiValuesValid(plan, values) }
    }.getOrNull()
}

/** 把译文数据应用到已渲染正文上；baseContent 为空时用 plainText 生成段落 HTML。 */
internal fun buildExportTranslation(
    data: ExportTranslationData, baseContent: String?, plainText: String?,
    title: String, language: String,
): ExportTranslationContent {
    val plain = plainText.orEmpty()
    val sourceHtml = baseContent?.takeIf { it.isNotBlank() } ?: exportPlainParagraphs(plain)
    return when (data) {
        is ExportTranslationData.Google -> {
            val plan = data.plan
            val result = data.result
            if (!bilingualGoogleComplete(plan, result)) {
                return ExportTranslationContent(null, null, null)
            }
            val displaySubject = googleDisplaySubject(title, plan, result)
            val subject = displaySubject.takeIf { it.isNotBlank() && it != title }
            // Validate target language consistency when language label/code is supplied.
            val langOk = language.isBlank() || bilingualLanguageMatches(
                googleLanguageCode(language), plan.targetLanguage
            ) || googleLanguageCode(language) == plan.targetLanguage ||
                language.trim() == plan.targetLanguage.trim()
            val translatedPlain = runCatching { googleDisplayPlain(plain, plan, result) }.getOrNull()
            val translatedBody: String? = when {
                sourceHtml.isBlank() -> null
                plan.nodeCount != null && googleTranslatedHtmlValid(sourceHtml, plan, result) -> {
                    googleTranslatedHtml(sourceHtml, plan, result)
                }
                plan.nodeCount == null && translatedPlain != null -> {
                    val rebuilt = runCatching { googleTextPlan(title, plain, null, plan.targetLanguage).body }.getOrNull()
                    if (rebuilt != null && rebuilt.map { it.text } == plan.body.map { it.text }) {
                        exportPlainParagraphs(translatedPlain).ifBlank { null }
                    } else null
                }
                else -> null
            }
            val bilingualBody: String? = when {
                !langOk || sourceHtml.isBlank() -> null
                plan.nodeCount != null -> googleBilingualDocumentHtml(sourceHtml, plan, result)
                else -> googleBilingualPlainHtml(plain, plan, result)
            }
            ExportTranslationContent(subject, translatedBody, bilingualBody)
        }
        is ExportTranslationData.Ai -> {
            val plan = data.plan
            val values = data.values
            if (!bilingualAiValuesValid(plan, values)) {
                return ExportTranslationContent(null, null, null)
            }
            val plainPlanMatches = !plan.rich && runCatching { TextPlan.make(plain, null).originals }.getOrNull() == plan.originals
            val translatedPlain = if (plainPlanMatches) runCatching { plan.plain(values, false) }.getOrNull() else null
            val translatedBody: String? = when {
                sourceHtml.isBlank() -> null
                plan.rich -> {
                    // aiTranslatedHtml returns baseContent unchanged on structural mismatch.
                    val out = aiTranslatedHtml(sourceHtml, plan, values)
                    if (out == sourceHtml && hasChangedAiNode(plan, values)) null else out.ifBlank { null }
                }
                translatedPlain != null -> exportPlainParagraphs(translatedPlain).ifBlank { null }
                else -> null
            }
            val bilingualBody: String? = when {
                sourceHtml.isBlank() -> null
                plan.rich -> aiBilingualDocumentHtml(sourceHtml, plan, values)
                else -> aiBilingualPlainHtml(plain, plan, values, complete = true)
            }
            // AI 只翻译正文（TextPlan 不含标题），译文标题保持原标题。
            ExportTranslationContent(null, translatedBody, bilingualBody)
        }
    }
}

private fun hasChangedAiNode(plan: TextPlan, values: List<String>): Boolean =
    values.indices.any { plan.originals[it].trim() != values[it].trim() }

/**
 * AI 版「原文+译文」HTML（保留旧返回类型供纯映射测试）：严格配对成功返回带 data-sx-pair 的 HTML，
 * 否则原样返回 baseContent。导出双语字段请使用 aiBilingualDocumentHtml（失败为 null）。
 */
internal fun aiBilingualHtml(baseContent: String, plan: TextPlan?, values: List<String>?): String =
    aiBilingualDocumentHtml(baseContent, plan, values) ?: baseContent
