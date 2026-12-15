package app.shixin.mail

import androidx.compose.runtime.Composable

@Composable
internal fun MoveDialogs(
    account: Account, mail: Letter, options: List<MoveTarget>, pending: MoveTarget?,
    dismiss: () -> Unit, select: (MoveTarget) -> Unit, confirm: (MoveTarget) -> Unit
) {
    if (options.isNotEmpty()) {
        MailChoices(true, if (account.oauth) "移动到 Gmail 标签" else "移动到文件夹",
            options.map { it.title }, null, dismiss) { i -> select(options[i]) }
    }
    if (pending == null) return
    val subject = oneLine(mail.title).ifBlank { "无主题" }.take(96)
    val (title, detail, button) = when (pending.kind) {
        MoveKind.ARCHIVE -> Triple("归档这封邮件？",
            if (account.oauth) "从收件箱移出，仍可在 Gmail 的所有邮件中找到。" else "将邮件移到服务器的归档文件夹。", "归档")
        MoveKind.TRASH -> Triple("移入回收站？", "邮件将按邮箱服务商的保留期限自动清理。", "移入回收站")
        MoveKind.FOLDER -> Triple("移动这封邮件？",
            if (account.oauth) "添加标签「${pending.title}」并从收件箱移出。" else "移动到服务器文件夹「${pending.title}」。", "移动")
    }
    Confirm(title, "${account.address}\n$subject\n\n$detail", button, dismiss) { confirm(pending) }
}
