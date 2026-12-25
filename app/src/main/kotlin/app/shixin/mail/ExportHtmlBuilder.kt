package app.shixin.mail

internal data class ExportHeader(val subject: String, val sender: String, val time: String)

private const val EXPORT_CSP = "default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:"

private fun exportBaseCss(): String {
    val base = readerMobileStyle(16, dark = false)
    return base + """
html,body{background:#fff!important;background-color:#fff!important}
body{margin:0!important;padding:0!important;color:#202124;font-size:16px;line-height:1.55;font-family:sans-serif}
.sx-export-body{margin:0;padding:0;background:#fff;color:#202124;font-size:16px;line-height:1.55}
html body div.sx-export-header{display:block!important;box-sizing:border-box!important;margin:0 0 14px 0!important;padding:0 0 10px 0!important;border:0!important;border-bottom:1px solid #DCE3EB!important;background:transparent!important;text-align:left!important;direction:ltr!important;width:auto!important;max-width:none!important;color:#202124!important;font-family:sans-serif!important;line-height:1.4!important;position:static!important;float:none!important}
html body div.sx-export-header div.sx-export-subject{display:block!important;margin:0 0 6px 0!important;padding:0!important;border:0!important;background:transparent!important;font-size:18px!important;font-weight:700!important;color:#202124!important;line-height:1.4!important;text-align:left!important;letter-spacing:normal!important;text-transform:none!important;float:none!important;width:auto!important}
html body div.sx-export-header div.sx-export-sender{display:block!important;margin:0 0 2px 0!important;padding:0!important;border:0!important;background:transparent!important;font-size:13px!important;font-weight:400!important;color:#5F6368!important;line-height:1.4!important;text-align:left!important;text-transform:none!important;float:none!important;width:auto!important}
html body div.sx-export-header div.sx-export-time{display:block!important;margin:0!important;padding:0!important;border:0!important;background:transparent!important;font-size:12px!important;font-weight:400!important;color:#80868B!important;line-height:1.4!important;text-align:left!important;text-transform:none!important;float:none!important;width:auto!important}
html body div.sx-export-header .sx-export-sender:empty,html body div.sx-export-header .sx-export-time:empty{display:none!important}
html body div.sx-export-divider{display:block!important;box-sizing:border-box!important;margin:18px 0 12px 0!important;padding:6px 0!important;border:0!important;border-top:1px solid #DCE3EB!important;border-bottom:1px solid #DCE3EB!important;background:transparent!important;font-size:13px!important;font-weight:600!important;color:#5F6368!important;line-height:1.4!important;text-align:left!important}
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

private fun wrapExportDocument(headerHtml: String, bodyContentHtml: String): String =
    "<!doctype html><html><head><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=${ExportMetrics.CSS_WIDTH},initial-scale=1\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"$EXPORT_CSP\">" +
        "</head><body><style>${exportBaseCss()}</style>" +
        headerHtml +
        bodyContentHtml +
        "</body></html>"

/**
 * 生成内容列（仅邮件内容，不含卡片边框/圆角/内边距/Logo）的独立 HTML 文档。
 * BILINGUAL 为「原文 → 译文分隔 → 译文」且页头只出现一次；缺少译文时降级 ORIGINAL。
 */
internal fun buildExportHtml(
    config: ExportConfig, header: ExportHeader,
    bodyHtml: String?, plainText: String?, translation: ExportTranslationContent?,
): String {
    val original = exportOriginalBody(bodyHtml, plainText)
    val translated = translation?.translatedBodyHtml?.takeIf { it.isNotBlank() }
    return when (config.content) {
        ExportContent.ORIGINAL -> wrapExportDocument(
            exportHeaderHtml(header.subject, header.sender, header.time),
            "<div class=\"sx-export-body\">$original</div>",
        )
        ExportContent.BILINGUAL -> {
            if (translated == null) {
                wrapExportDocument(
                    exportHeaderHtml(header.subject, header.sender, header.time),
                    "<div class=\"sx-export-body\">$original</div>",
                )
            } else {
                wrapExportDocument(
                    exportHeaderHtml(header.subject, header.sender, header.time),
                    "<div class=\"sx-export-body\">$original</div>" +
                        "<div class=\"sx-export-divider\">译文</div>" +
                        "<div class=\"sx-export-body sx-export-translation\">$translated</div>",
                )
            }
        }
        ExportContent.TRANSLATED -> {
            if (translated == null) {
                wrapExportDocument(
                    exportHeaderHtml(header.subject, header.sender, header.time),
                    "<div class=\"sx-export-body\">$original</div>",
                )
            } else {
                val title = translation?.subject?.takeIf { it.isNotBlank() } ?: header.subject
                wrapExportDocument(
                    exportHeaderHtml(title, header.sender, header.time),
                    "<div class=\"sx-export-body\">$translated</div>",
                )
            }
        }
    }
}
