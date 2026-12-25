package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

internal const val EXPORT_NO_TRANSLATION_REASON = "此邮件尚无可用译文，请先在阅读页翻译"

/** 从阅读页内存状态传入的可选快照；没有可传 null。 */
internal data class ExportTranslationMemory(
    val engine: String = "google",           // "google" | "ai"
    val aiPlan: TextPlan? = null,
    val aiValues: List<String>? = null,
    val aiComplete: Boolean = false,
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

/** 纯函数：内存 AI 完整译文快照是否可直接复用。 */
internal fun exportMemoryAiData(
    memory: ExportTranslationMemory?, source: String, html: String?,
): ExportTranslationData.Ai? {
    if (memory == null || !memory.aiComplete) return null
    val plan = memory.aiPlan ?: return null
    val values = memory.aiValues ?: return null
    if (values.isEmpty()) return null
    val expected = runCatching { TextPlan.make(source, html).originals.size }.getOrNull() ?: return null
    if (plan.originals.size != expected || values.size != expected) return null
    return ExportTranslationData.Ai(plan, values)
}

/** 纯函数：Google 缓存译文仅完整且非空时可用。 */
internal fun exportGoogleData(plan: GooglePlan, result: GoogleResult?): ExportTranslationAvailability =
    if (result != null && result.complete && result.chunks.isNotEmpty()) {
        ExportTranslationAvailability(ExportTranslationData.Google(plan, result), "")
    } else {
        ExportTranslationAvailability(null, EXPORT_NO_TRANSLATION_REASON)
    }

/** 纯函数：解析 AI 缓存 JSON 数组并校验数量；解析失败/数量不符返回 null。 */
internal fun decodeAiExportValues(plan: TextPlan, raw: String?): List<String>? {
    if (raw == null) return null
    return runCatching {
        val arr = org.json.JSONArray(raw)
        val values = List(arr.length()) { i ->
            val item = arr.opt(i)
            if (item !is String) throw IllegalArgumentException("非字符串译文")
            item
        }
        values.takeIf { values.isNotEmpty() && values.size == plan.originals.size }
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
            val displaySubject = googleDisplaySubject(title, plan, result)
            val subject = displaySubject.takeIf { it.isNotBlank() && it != title }
            val translatedPlain = runCatching { googleDisplayPlain(plain, plan, result) }.getOrDefault(plain)
            val translatedBody: String? = when {
                sourceHtml.isBlank() -> null
                plan.nodeCount == null -> exportPlainParagraphs(translatedPlain).ifBlank { null }
                else -> {
                    val out = googleTranslatedHtml(sourceHtml, plan, result)
                    // 切片结构对不上时回退到纯文本译文段落，避免「仅译文」静默退回原文。
                    if (out == sourceHtml && translatedPlain != plain) exportPlainParagraphs(translatedPlain) else out
                }
            }
            val bilingualBody: String? = when {
                sourceHtml.isBlank() -> null
                plan.nodeCount != null -> googleBilingualHtml(sourceHtml, plan, result).ifBlank { null }
                else -> exportBilingualPlainHtml(plain, translatedPlain)
            }
            ExportTranslationContent(subject, translatedBody, bilingualBody)
        }
        is ExportTranslationData.Ai -> {
            val plan = data.plan
            val values = data.values
            if (values.isEmpty() || values.size != plan.originals.size) {
                return ExportTranslationContent(null, null, null)
            }
            val translatedPlain = runCatching { aiDisplayPlain(plain, plan, values) }.getOrDefault(plain)
            val translatedBody: String? = when {
                sourceHtml.isBlank() -> null
                plan.rich -> aiTranslatedHtml(sourceHtml, plan, values).ifBlank { null }
                else -> exportPlainParagraphs(translatedPlain).ifBlank { null }
            }
            val bilingualBody: String? = when {
                sourceHtml.isBlank() -> null
                plan.rich -> aiBilingualHtml(sourceHtml, plan, values).ifBlank { null }
                else -> runCatching {
                    exportPlainParagraphs(plan.plain(values, true)).ifBlank { null }
                }.getOrNull()
            }
            // AI 只翻译正文（TextPlan 不含标题），译文标题保持原标题。
            ExportTranslationContent(null, translatedBody, bilingualBody)
        }
    }
}

private fun exportBilingualPlainHtml(original: String, translated: String): String? {
    if (original.isBlank() && translated.isBlank()) return null
    val origHtml = exportPlainParagraphs(original)
    val transHtml = exportPlainParagraphs(translated)
    if (origHtml.isEmpty() || transHtml.isEmpty()) return origHtml.ifEmpty { transHtml }.ifBlank { null }
    return origHtml + transHtml
}

/**
 * AI 版「原文+译文」HTML：基于 baseContent 的映射文本节点，译文与原文字间插入 <br> 再写译文
 * （对齐 TextPlan.styled(values, dual=true) 的语义）；结构不匹配时返回 baseContent。
 */
internal fun aiBilingualHtml(baseContent: String, plan: TextPlan?, values: List<String>?): String {
    if (baseContent.isEmpty() || plan == null || values == null) return baseContent
    if (values.size != plan.originals.size) return baseContent
    val mapping = plan.incrementalNodeIndices ?: return baseContent
    val nodeCount = plan.domNodeCount ?: return baseContent
    if (mapping.size != plan.originals.size) return baseContent
    val doc = Jsoup.parseBodyFragment(baseContent)
    doc.outputSettings().prettyPrint(false)
    val nodes = domTextNodes(doc.body())
    if (nodes.size != nodeCount) return baseContent
    // 严格校验节点数与源文本一致，任何偏差都不改动原文。
    for (i in plan.originals.indices) {
        val nodeIndex = mapping[i]
        if (nodeIndex !in nodes.indices) return baseContent
        if (nodes[nodeIndex].wholeText != plan.originals[i]) return baseContent
    }
    var changed = false
    for (i in plan.originals.indices) {
        val old = plan.originals[i]
        val value = values[i]
        if (value.isBlank() || value.trim() == old.trim()) continue
        val node = nodes[mapping[i]]
        val text = old.takeWhile { it.isWhitespace() } + value.trim() + old.takeLastWhile { it.isWhitespace() }
        val br = Element("br")
        node.after(br)
        br.after(TextNode(text))
        changed = true
    }
    return if (changed) doc.body().html() else baseContent
}
