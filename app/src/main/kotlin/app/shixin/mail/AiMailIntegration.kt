package app.shixin.mail

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor

/** A click is a one-shot command, not the persistent visibility of the summary card. */
internal data class AiSummaryTrigger(
    val issued: Long = 0,
    val consumed: Long = 0,
    val regenerate: Boolean = false,
) {
    fun issue(regenerate: Boolean = false): AiSummaryTrigger =
        copy(issued = issued + 1, regenerate = regenerate)

    fun consume(): AiSummaryTrigger = copy(consumed = issued)
}

internal enum class AiSummaryDecision { NONE, WAIT, CONSUME, START }

/** Pure gate: lifecycle/config/cache refreshes cannot create an upload command. */
internal fun aiSummaryDecision(
    trigger: AiSummaryTrigger,
    active: Boolean,
    loading: Boolean,
    configured: Boolean,
    hasCache: Boolean,
): AiSummaryDecision = when {
    trigger.issued <= trigger.consumed -> AiSummaryDecision.NONE
    !active -> AiSummaryDecision.CONSUME
    loading -> AiSummaryDecision.WAIT
    !configured -> AiSummaryDecision.CONSUME
    hasCache && !trigger.regenerate -> AiSummaryDecision.CONSUME
    else -> AiSummaryDecision.START
}

/** UI-only state belongs to the settled account/mail/content, never to a pager position.
 * Consumption lives here (outside the disposable pager card), including cancellation/disposal.
 */
internal class ReaderAiState {
    var summaryRequested by mutableStateOf(false)
        private set
    var summaryTrigger by mutableStateOf(AiSummaryTrigger())
        private set
    val replyVisible = mutableStateOf(false)

    fun requestSummary(regenerate: Boolean = false) {
        summaryRequested = true
        summaryTrigger = summaryTrigger.issue(regenerate)
    }

    fun consumeSummary() { summaryTrigger = summaryTrigger.consume() }

    fun closeSummary() {
        consumeSummary()
        summaryRequested = false
    }
}

private val aiMoreIcon: ImageVector by lazy {
    ImageVector.Builder("MailMore", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(
            "M11 5a1 1 0 1 0 2 0a1 1 0 1 0 -2 0 " +
                "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0 " +
                "M11 19a1 1 0 1 0 2 0a1 1 0 1 0 -2 0"
        ).toNodes(), fill = SolidColor(Color.Black)
    ).build()
}

@Composable internal fun ReaderAiMenu(
    enabled: Boolean,
    summaryRequested: Boolean,
    onSummary: () -> Unit,
    onReply: () -> Unit,
) {
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    Box(Modifier.couiMenuAnchor(anchor)) {
        TopIconAction(aiMoreIcon, "更多邮件操作", enabled) {
            if (enabled) anchor.open { expanded = true }
        }
        Menu(
            expanded = enabled && expanded,
            anchor = anchor,
            onDismissRequest = { expanded = false },
            items = listOf(
                CouiMenuItem(0, if (summaryRequested) "收起摘要" else "生成摘要"),
                CouiMenuItem(1, "辅助回复"),
            ),
            onItemClick = { item ->
                expanded = false
                if (enabled) { if (item.value == 0) onSummary() else onReply() }
            },
        )
    }
}

/** No changes to recipients, attachment references, reply parent, or draft identity. */
internal fun insertAiReply(current: Draft, expected: Draft, suggestion: String): Draft? {
    if (current != expected || current.uncertain) return null
    val clean = suggestion.trim()
    if (clean.isEmpty() || clean.length > AI_MAIL_MAX_OUTPUT_CHARS) return null
    val body = if (current.body.isBlank()) clean else "$clean\n\n${current.body}"
    if (body.length > 140000) return null
    return current.copy(body = body)
}
