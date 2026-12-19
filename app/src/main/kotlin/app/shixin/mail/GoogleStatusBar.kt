package app.shixin.mail

internal enum class GoogleStatusPhase { TRANSLATING, COMPLETE, FAILED, PAUSED }

internal data class GoogleStatusModel(
    val phase: GoogleStatusPhase,
    val label: String,
    val progress: String,
    val action: String,
    val actionEnabled: Boolean
)

/**
 * Single-row reader status for Google translation. Only one phase is shown at a time;
 * [running] wins so progress is visible, then a complete cached result, then failures/pauses.
 */
internal fun googleStatusModel(
    running: Boolean,
    result: GoogleResult?,
    localError: String,
    requested: Boolean,
    consent: Boolean?
): GoogleStatusModel {
    val retryEnabled = consent != null
    return when {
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
            label = "已翻译 ✓ 完成",
            progress = "",
            action = "查看原文 >",
            actionEnabled = true
        )
        result?.failure != null || (result != null && !result.complete) || localError.isNotEmpty() ->
            GoogleStatusModel(
                phase = GoogleStatusPhase.FAILED,
                label = "翻译失败",
                progress = "",
                action = "重试",
                actionEnabled = retryEnabled
            )
        requested && consent != false -> GoogleStatusModel(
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
