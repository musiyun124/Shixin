package app.shixin.mail

import java.util.Locale

/**
 * Local-only metadata display model for the original-email option.
 * Built exclusively from already-loaded [Letter] fields and MIME filename rules; never triggers a fetch.
 * Unknown size is never fabricated — callers render [EML_SIZE_UNKNOWN_LABEL].
 */
internal data class EmlInfo(
    val subject: String,
    val sender: String,
    val timeText: String,
    val format: String,
    val fileName: String,
    val sizeBytes: Long? = null,
    val sizeApprox: Boolean = false,
)

internal const val EML_SIZE_UNKNOWN_LABEL = "保存时获取"

internal fun buildEmlInfo(
    subjectRaw: String,
    senderDisplay: String,
    timeText: String,
    sizeBytes: Long? = null,
    sizeApprox: Boolean = false,
): EmlInfo = EmlInfo(
    subject = subjectRaw.trim().ifBlank { "（无主题）" },
    sender = senderDisplay.ifBlank { "未知发件人" },
    timeText = timeText.ifBlank { "时间未知" },
    format = "EML（message/rfc822）",
    fileName = emlFileName(subjectRaw),
    sizeBytes = sizeBytes?.takeIf { it > 0L },
    sizeApprox = sizeApprox,
)

internal fun emlSizeLabel(info: EmlInfo): String {
    val size = info.sizeBytes?.takeIf { it > 0L } ?: return EML_SIZE_UNKNOWN_LABEL
    val text = formatExportFileSize(size)
    return if (info.sizeApprox) "约 $text" else text
}

internal fun emlInfoRows(info: EmlInfo): List<Pair<String, String>> = listOf(
    "主题" to info.subject,
    "发件人" to info.sender,
    "时间" to info.timeText,
    "格式" to info.format,
    "大小" to emlSizeLabel(info),
    "建议文件名" to info.fileName,
)
