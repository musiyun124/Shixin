package app.shixin.mail

import org.jsoup.Jsoup

internal data class ExportHeader(val subject: String, val sender: String, val time: String)

internal const val EXPORT_BASE_URL = "https://mail.invalid/"
private const val EXPORT_CSP = "default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:"

private fun exportBaseCss(): String {
    val base = readerMobileStyle(16, dark = false)
    return base + """
html,body{background:#fff!important;background-color:#fff!important}
html{-webkit-text-size-adjust:100%!important;text-size-adjust:100%!important;scrollbar-width:none}
html::-webkit-scrollbar,body::-webkit-scrollbar{display:none!important;width:0!important;height:0!important}
body{margin:0!important;padding:0!important;color:#202124;font-size:16px;line-height:1.55;font-family:sans-serif}
.sx-export-body{margin:0;padding:0;background:#fff;color:#202124;font-size:16px;line-height:1.55}
html body div.sx-export-header{display:block!important;box-sizing:border-box!important;margin:0 0 14px 0!important;padding:0 0 10px 0!important;border:0!important;border-bottom:1px solid #DCE3EB!important;background:transparent!important;text-align:left!important;direction:ltr!important;width:auto!important;max-width:none!important;color:#202124!important;font-family:sans-serif!important;line-height:1.4!important;position:static!important;float:none!important}
html body div.sx-export-header div.sx-export-subject{display:block!important;margin:0 0 6px 0!important;padding:0!important;border:0!important;background:transparent!important;font-size:18px!important;font-weight:700!important;color:#202124!important;line-height:1.4!important;text-align:left!important;letter-spacing:normal!important;text-transform:none!important;float:none!important;width:auto!important}
html body div.sx-export-header div.sx-export-sender{display:block!important;margin:0 0 2px 0!important;padding:0!important;border:0!important;background:transparent!important;font-size:13px!important;font-weight:400!important;color:#5F6368!important;line-height:1.4!important;text-align:left!important;text-transform:none!important;float:none!important;width:auto!important}
html body div.sx-export-header div.sx-export-time{display:block!important;margin:0!important;padding:0!important;border:0!important;background:transparent!important;font-size:12px!important;font-weight:400!important;color:#80868B!important;line-height:1.4!important;text-align:left!important;text-transform:none!important;float:none!important;width:auto!important}
html body div.sx-export-header .sx-export-sender:empty,html body div.sx-export-header .sx-export-time:empty{display:none!important}
html body div.sx-export-divider{display:block!important;box-sizing:border-box!important;margin:18px 0 12px 0!important;padding:6px 0!important;border:0!important;border-top:1px solid #DCE3EB!important;border-bottom:1px solid #DCE3EB!important;background:transparent!important;font-size:13px!important;font-weight:600!important;color:#5F6368!important;line-height:1.4!important;text-align:left!important}
html body div.sx-export-notice{display:block!important;box-sizing:border-box!important;margin:0!important;padding:12px 0!important;color:#5F6368!important;background:#fff!important;font-size:14px!important;line-height:1.5!important;font-weight:400!important}
html body.sx-export-no-header{margin-top:0!important;padding-top:0!important}
html body.sx-export-no-header > .sx-export-body:first-child{margin-top:0!important}
html body.sx-export-no-header > .sx-export-body:first-child > :first-child{margin-top:0!important}
html body.sx-export-no-header > .sx-export-body:first-child > :first-child::before{margin-top:0!important}
"""
}

private fun exportHeaderHtml(subject: String, sender: String, time: String): String {
    val subjectText = exportEscapeHtml(subject.ifBlank { "（无主题）" })
    return buildString {
        append("<div class=\"sx-export-header\">")
        append("<div class=\"sx-export-subject\">").append(subjectText).append("</div>")
        append("<div class=\"sx-export-sender\">").append(exportEscapeHtml(sender)).append("</div>")
        append("<div class=\"sx-export-time\">").append(exportEscapeHtml(time)).append("</div>")
        append("</div>")
    }
}

private fun exportOriginalBody(bodyHtml: String?, plainText: String?): String =
    if (!bodyHtml.isNullOrBlank()) bodyHtml else exportPlainParagraphs(plainText.orEmpty())

private fun wrapExportDocument(headerHtml: String, bodyContentHtml: String, bodyOnly: Boolean): String {
    val bodyClass = if (bodyOnly) " class=\"sx-export-no-header\"" else ""
    return "<!doctype html><html><head><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=${ExportMetrics.CSS_WIDTH}\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"$EXPORT_CSP\">" +
        "</head><body$bodyClass><style>${exportBaseCss()}</style>" +
        headerHtml +
        bodyContentHtml +
        "</body></html>"
}

internal data class ExportBuiltHtml(
    val html: String,
    val warning: String? = null,
    val content: ExportContent = ExportContent.ORIGINAL,
)

/**
 * 校验 B 提供的逐段配对 HTML：必须非空，且所有 [data-sx-pair] 均为严格递增的正整数 id。
 * 无配对容器或标记损坏视为配对不可靠，绝不回退整篇原文。
 */
internal fun isReliableBilingualHtml(bilingualHtml: String?): Boolean {
    if (bilingualHtml.isNullOrBlank()) return false
    if (!bilingualHtml.contains("data-sx-pair")) return false
    val doc = runCatching { Jsoup.parseBodyFragment(bilingualHtml) }.getOrNull() ?: return false
    val els = doc.select("[data-sx-pair]")
    if (els.isEmpty()) return false
    var lastId = 0
    for (el in els) {
        val raw = el.attr("data-sx-pair").trim()
        if (!raw.all { it in '0'..'9' } || raw.length > 9) return false
        val id = raw.toIntOrNull() ?: return false
        if (id <= 0 || id <= lastId) return false
        if (el.select("[data-sx-pair]").any { it !== el }) return false
        lastId = id
    }
    return true
}

internal fun buildExportHtmlWithWarning(
    config: ExportConfig,
    header: ExportHeader,
    bodyHtml: String?,
    plainText: String?,
    translation: ExportTranslationContent?,
): ExportBuiltHtml {
    val bodyOnly = config.scope == ExportScope.BODY
    val headerHtml = if (bodyOnly) "" else exportHeaderHtml(header.subject, header.sender, header.time)
    return when (config.content) {
        ExportContent.ORIGINAL -> {
            val original = exportOriginalBody(bodyHtml, plainText)
            ExportBuiltHtml(
                wrapExportDocument(headerHtml, "<div class=\"sx-export-body\">$original</div>", bodyOnly),
                null,
                ExportContent.ORIGINAL,
            )
        }

        ExportContent.BILINGUAL -> {
            val bi = translation?.bilingualBodyHtml
            if (isReliableBilingualHtml(bi)) {
                ExportBuiltHtml(
                    wrapExportDocument(
                        headerHtml,
                        "<div class=\"sx-export-body sx-export-bilingual\">$bi</div>",
                        bodyOnly,
                    ),
                    null,
                    ExportContent.BILINGUAL,
                )
            } else {
                val reason = when {
                    bi.isNullOrBlank() -> EXPORT_BILINGUAL_UNAVAILABLE_REASON
                    else -> EXPORT_BILINGUAL_UNPAIRED_REASON
                }
                ExportBuiltHtml(
                    wrapExportDocument(
                        headerHtml,
                        "<div class=\"sx-export-notice\">${exportEscapeHtml(reason)}</div>",
                        bodyOnly,
                    ),
                    reason,
                    ExportContent.BILINGUAL,
                )
            }
        }

        ExportContent.TRANSLATED -> {
            val translated = translation?.translatedBodyHtml?.takeIf { it.isNotBlank() }
            if (translated != null) {
                val title = translation.subject?.takeIf { it.isNotBlank() } ?: header.subject
                val trHeader = if (bodyOnly) "" else exportHeaderHtml(title, header.sender, header.time)
                ExportBuiltHtml(
                    wrapExportDocument(trHeader, "<div class=\"sx-export-body\">$translated</div>", bodyOnly),
                    null,
                    ExportContent.TRANSLATED,
                )
            } else {
                ExportBuiltHtml(
                    wrapExportDocument(
                        headerHtml,
                        "<div class=\"sx-export-notice\">${exportEscapeHtml(EXPORT_TRANSLATED_UNAVAILABLE_REASON)}</div>",
                        bodyOnly,
                    ),
                    EXPORT_TRANSLATED_UNAVAILABLE_REASON,
                    ExportContent.TRANSLATED,
                )
            }
        }
    }
}

/**
 * 生成内容列（仅邮件内容，不含卡片边框/圆角/内边距/Logo）的独立 HTML 文档。
 * BILINGUAL 直接使用逐段配对 bilingualBodyHtml，绝不回退整篇原文；缺失/不可靠时仅输出警示说明。
 * scope == BODY 时从生成阶段完全省略页头且去掉正文首元素上边距。
 */
internal fun buildExportHtml(
    config: ExportConfig, header: ExportHeader,
    bodyHtml: String?, plainText: String?, translation: ExportTranslationContent?,
): String = buildExportHtmlWithWarning(config, header, bodyHtml, plainText, translation).html
