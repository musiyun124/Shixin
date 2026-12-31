package app.shixin.mail

private fun result(completed: Int, total: Int, failure: GoogleFailure? = null) = GoogleResult(
    signature = "sig", subject = "主题", body = "正文",
    completed = completed, total = total, chunks = emptyMap(), failure = failure
)

fun main() {
    // Translating wins while running; progress only appears when total chunks are known.
    val runningNoResult = googleStatusModel(true, null, "", true, true)
    check(runningNoResult.phase == GoogleStatusPhase.TRANSLATING)
    check(runningNoResult.label == "正在翻译…")
    check(runningNoResult.progress.isEmpty())
    check(runningNoResult.action == "取消" && runningNoResult.actionEnabled)

    val runningProgress = googleStatusModel(true, result(2, 5), "", true, true)
    check(runningProgress.phase == GoogleStatusPhase.TRANSLATING)
    check(runningProgress.progress == "已完成 2/5 块")
    check(runningProgress.action == "取消" && runningProgress.actionEnabled)

    val runningZeroTotal = googleStatusModel(true, result(0, 0), "", true, true)
    check(runningZeroTotal.phase == GoogleStatusPhase.TRANSLATING)
    check(runningZeroTotal.progress.isEmpty())

    // Complete requires complete == true and no local error.
    val complete = googleStatusModel(false, result(3, 3), "", false, true)
    check(complete.phase == GoogleStatusPhase.COMPLETE)
    check(complete.label == "翻译完成")
    check(complete.progress.isEmpty())
    check(complete.action.isEmpty() && !complete.actionEnabled)
    check(googleStatusModel(false, result(3, 3), "", false, null).phase == GoogleStatusPhase.COMPLETE)

    // Partial results without failure and a local error on a complete result are failures.
    val partial = googleStatusModel(false, result(1, 3), "", true, true)
    check(partial.phase == GoogleStatusPhase.FAILED)
    check(partial.label == "翻译失败")
    check(partial.action == "重试" && partial.actionEnabled)

    val completeWithError = googleStatusModel(false, result(3, 3), "存储失败", true, true)
    check(completeWithError.phase == GoogleStatusPhase.FAILED)
    check(completeWithError.action == "重试")

    val failedResult = googleStatusModel(false, result(1, 3, GoogleFailure.RATE), "", true, true)
    check(failedResult.phase == GoogleStatusPhase.FAILED)
    check(failedResult.label == "翻译失败")
    check(failedResult.action == "重试")

    val localError = googleStatusModel(false, null, "无法连接 Google", true, true)
    check(localError.phase == GoogleStatusPhase.FAILED)
    check(localError.action == "重试")

    // Retry/continue require consent. While a request waits for consent, never flash paused.
    check(!googleStatusModel(false, null, "错误", false, null).actionEnabled)
    check(googleStatusModel(false, null, "错误", false, true).actionEnabled)
    val waiting = googleStatusModel(false, null, "", true, null)
    check(waiting.phase == GoogleStatusPhase.TRANSLATING)
    check(waiting.action == "取消" && waiting.actionEnabled)
    check(googleStatusModel(false, null, "", true, true).phase == GoogleStatusPhase.TRANSLATING)
    val denied = googleStatusModel(false, null, "", true, false)
    check(denied.phase == GoogleStatusPhase.NEEDS_CONSENT)
    check(denied.label == "请先在邮件翻译设置中启用 Google 在线翻译")
    check(denied.action == "前往设置" && denied.actionEnabled)
    check(googleStatusModel(false, null, "错误", false, false) == denied)
    check(googleStatusModel(false, null, "", false, false) == denied)
    check(!googleRequestAllowed(true, true, false))
    check(!googleRequestAllowed(true, true, null))
    check(googleRequestAllowed(true, true, true))

    val paused = googleStatusModel(false, null, "", false, true)
    check(paused.phase == GoogleStatusPhase.PAUSED)
    check(paused.label == "已暂停")
    check(paused.action == "继续翻译" && paused.actionEnabled)
    check(!googleStatusModel(false, null, "", false, null).actionEnabled)

    // AI status: running progress, skipped hint, complete, partial failure and pause.
    val aiRunning = aiStatusModel(true, false, 2, 5, "", true, false, "简体中文")
    check(aiRunning.phase == GoogleStatusPhase.TRANSLATING)
    check(aiRunning.label == "正在翻译…")
    check(aiRunning.progress == "已完成 2/5")
    check(aiRunning.action == "取消" && aiRunning.actionEnabled)
    val aiInitial = aiStatusModel(false, false, 0, 0, "", true, false, "简体中文")
    check(aiInitial.phase == GoogleStatusPhase.TRANSLATING && aiInitial.action == "取消")
    val aiSkipped = aiStatusModel(false, false, 0, 0, "", true, true, "简体中文")
    check(aiSkipped.phase == GoogleStatusPhase.SKIPPED)
    check(aiSkipped.label == "原文已是简体中文，无需翻译")
    check(aiSkipped.action == "关闭" && aiSkipped.actionEnabled)
    val aiComplete = aiStatusModel(false, true, 5, 5, "", true, false, "简体中文")
    check(aiComplete.phase == GoogleStatusPhase.COMPLETE)
    check(aiComplete.label == "翻译完成")
    check(aiComplete.action.isEmpty() && !aiComplete.actionEnabled)
    val aiFailed = aiStatusModel(false, false, 3, 5, "网络错误", true, false, "简体中文")
    check(aiFailed.phase == GoogleStatusPhase.FAILED)
    check(aiFailed.label == "部分失败，保留原文")
    check(aiFailed.progress == "已完成 3/5")
    check(aiFailed.action == "补译" && aiFailed.actionEnabled)
    val aiPaused = aiStatusModel(false, false, 0, 0, "", false, false, "简体中文")
    check(aiPaused.phase == GoogleStatusPhase.PAUSED)
    check(aiPaused.label == "已暂停")
    check(aiPaused.action == "继续翻译" && aiPaused.actionEnabled)

    println("Google status bar: phases, progress, consent and request gating OK")
}
