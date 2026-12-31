package app.shixin.mail

internal enum class GoogleStatusPhase { TRANSLATING, COMPLETE, FAILED, PAUSED, SKIPPED, NEEDS_CONSENT }

internal fun googleRequestAllowed(active: Boolean, requested: Boolean, consent: Boolean?): Boolean =
    active && requested && consent == true

internal data class GoogleStatusModel(
    val phase: GoogleStatusPhase,
    val label: String,
    val progress: String,
    val action: String,
    val actionEnabled: Boolean
)

/**
 * Missing consent always leads to settings, never retry or resume. Otherwise show progress,
 * then a complete cached result, then failures/pauses.
 */
internal fun googleStatusModel(
    running: Boolean,
    result: GoogleResult?,
    localError: String,
    requested: Boolean,
    consent: Boolean?
): GoogleStatusModel {
    val retryEnabled = consent == true
    return when {
        consent == false -> GoogleStatusModel(
            phase = GoogleStatusPhase.NEEDS_CONSENT,
            label = "请先在邮件翻译设置中启用 Google 在线翻译",
            progress = "",
            action = "前往设置",
            actionEnabled = true
        )
        running -> GoogleStatusModel(
            phase = GoogleStatusPhase.TRANSLATING,
            label = "正在翻译…",
            progress = if (result != null && result.total > 0) {
                "已完成 ${result.completed.coerceIn(0, result.total)}/${result.total} 块"
            } else "",
            action = "取消",
            actionEnabled = true
        )
        result?.complete == true && localError.isEmpty() -> GoogleStatusModel(
            phase = GoogleStatusPhase.COMPLETE,
            label = "翻译完成",
            progress = "",
            action = "",
            actionEnabled = false
        )
        result?.failure != null || (result != null && !result.complete) || localError.isNotEmpty() ->
            GoogleStatusModel(
                phase = GoogleStatusPhase.FAILED,
                label = "翻译失败",
                progress = "",
                action = "重试",
                actionEnabled = retryEnabled
            )
        requested -> GoogleStatusModel(
            phase = GoogleStatusPhase.TRANSLATING,
            label = "正在翻译…",
            progress = "",
            action = "取消",
            actionEnabled = true
        )
        else -> GoogleStatusModel(
            phase = GoogleStatusPhase.PAUSED,
            label = "已暂停",
            progress = "",
            action = "继续翻译",
            actionEnabled = retryEnabled
        )
    }
}

/**
 * Single-row reader status for AI translation. AI needs no consent; progress reports completed
 * text nodes, skipped results keep the original body with an explicit hint, and failures keep
 * partial translations visible while offering retry.
 */
internal fun aiStatusModel(
    running: Boolean,
    complete: Boolean,
    completed: Int,
    total: Int,
    localError: String,
    requested: Boolean,
    skipped: Boolean,
    language: String
): GoogleStatusModel {
    val progress = if (total > 0) "已完成 ${completed.coerceIn(0, total)}/$total" else ""
    return when {
        running -> GoogleStatusModel(
            phase = GoogleStatusPhase.TRANSLATING,
            label = "正在翻译…",
            progress = progress,
            action = "取消",
            actionEnabled = true
        )
        skipped && localError.isEmpty() -> GoogleStatusModel(
            phase = GoogleStatusPhase.SKIPPED,
            label = "原文已是$language，无需翻译",
            progress = "",
            action = "关闭",
            actionEnabled = true
        )
        complete && localError.isEmpty() -> GoogleStatusModel(
            phase = GoogleStatusPhase.COMPLETE,
            label = "翻译完成",
            progress = "",
            action = "",
            actionEnabled = false
        )
        localError.isNotEmpty() -> {
            // Partial results keep translated nodes and leave the rest as original text.
            val partial = completed in 1 until total
            GoogleStatusModel(
                phase = GoogleStatusPhase.FAILED,
                label = if (partial) "部分失败，保留原文" else "翻译失败",
                progress = if (completed > 0 && total > 0) progress else "",
                action = if (partial) "补译" else "重试",
                actionEnabled = true
            )
        }
        requested -> GoogleStatusModel(
            phase = GoogleStatusPhase.TRANSLATING,
            label = "正在翻译…",
            progress = "",
            action = "取消",
            actionEnabled = true
        )
        else -> GoogleStatusModel(
            phase = GoogleStatusPhase.PAUSED,
            label = "已暂停",
            progress = "",
            action = "继续翻译",
            actionEnabled = true
        )
    }
}
