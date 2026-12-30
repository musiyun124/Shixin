package app.shixin.mail

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.icon.Icon
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text

private enum class MailboxAction { Update, Remove }

// COUI DemoPopupSamples: the popup shares a Box with its trigger, not the full list row.
@Composable private fun MailboxMenu(
    account: Account, enabled: Boolean, onUpdate: () -> Unit, onRemove: () -> Unit
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    val actions = remember(account.updateLabel) {
        listOf(CouiMenuItem(MailboxAction.Update, account.updateLabel),
            CouiMenuItem(MailboxAction.Remove, "移除账户", dividerBefore = true))
    }
    Box {
        Button(modifier = Modifier.size(44.dp), style = CouiButtonStyle.Transparent,
            enabled = enabled, onClick = { expanded = true }, contentPadding = PaddingValues(0.dp)) {
            Icon(Modifier.size(24.dp), imageVector = remember { readerIcon(3, false) },
                contentDescription = "管理 ${account.address}", tint = colors.onSurfaceVariant)
        }
        Menu(expanded = expanded, onDismissRequest = { expanded = false }, items = actions,
            offset = DpOffset(0.dp, 4.dp), onItemClick = { item ->
                if (enabled && expanded) {
                    expanded = false
                    when (item.value) {
                        MailboxAction.Update -> onUpdate()
                        MailboxAction.Remove -> onRemove()
                    }
                }
            })
    }
}

@Composable internal fun AccountList(
    accounts: List<Account>, selectedSlot: Int, enabled: Boolean,
    onOpen: (Int) -> Unit, add: () -> Unit, onReorder: (List<Account>) -> Unit
) {
    val palette = CouiPageDefaults.themeColors()
    var ordered by remember { mutableStateOf(accounts) }
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(accounts) {
        if (dragging == null) ordered = accounts
        else ordered = orderedAccounts(accounts, ordered.map { it.orderKey })
    }
    val heights = remember { mutableMapOf<Int, Int>() }
    val latestReorder by rememberUpdatedState(onReorder)
    fun move(slot: Int, direction: Int): Boolean {
        val current = ordered
        val from = current.indexOfFirst { it.slot == slot }
        val to = from + direction
        if (!enabled || from < 0 || to !in current.indices) return false
        ordered = current.toMutableList().apply { add(to, removeAt(from)) }
        return true
    }
    fun finishDrag() {
        dragging = null
        dragOffset = 0f
        latestReorder(ordered)
    }
    if (ordered.isNotEmpty()) {
        Group {
            ordered.forEachIndexed { index, account ->
                key(account.slot, account.address) {
                    Column(Modifier.onSizeChanged { heights[account.slot] = it.height }
                        .zIndex(if (dragging == account.slot) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging == account.slot) dragOffset else 0f }) {
                    if (index > 0) Divider()
                    val unread = remember(account.messages) { account.messages.count { it.unread } }
                    val last = remember(account.last) {
                        if (account.last > 0) "上次刷新 ${stamp(account.last)}" else "尚未刷新"
                    }
                    Item(enabled = enabled, onClick = { if (enabled && dragging == null) onOpen(account.slot) },
                        trailing = {
                            Box(Modifier.size(48.dp)
                                .semantics {
                                    contentDescription = "拖拽排序，${account.accountName.ifBlank { account.address }}"
                                    customActions = buildList {
                                        if (enabled && index > 0) add(CustomAccessibilityAction("上移") {
                                            move(account.slot, -1).also { if (it) latestReorder(ordered) }
                                        })
                                        if (enabled && index < ordered.lastIndex) add(CustomAccessibilityAction("下移") {
                                            move(account.slot, 1).also { if (it) latestReorder(ordered) }
                                        })
                                    }
                                }
                                .pointerInput(account.slot, enabled) {
                                    if (enabled) detectDragGestures(
                                        onDragStart = { dragging = account.slot; dragOffset = 0f },
                                        onDragEnd = { finishDrag() },
                                        onDragCancel = { finishDrag() }
                                    ) { change, delta ->
                                        change.consume()
                                        dragOffset += delta.y
                                        // Use actual row heights, including wrapping text and font scale.
                                        while (true) {
                                            val current = ordered
                                            val from = current.indexOfFirst { it.slot == account.slot }
                                            val direction = if (dragOffset > 0f) 1 else -1
                                            val to = from + direction
                                            if (from < 0 || to !in current.indices) break
                                            val ownHeight = heights[account.slot]?.toFloat() ?: break
                                            val neighborHeight = heights[current[to].slot]?.toFloat() ?: break
                                            val distance = (ownHeight + neighborHeight) / 2f
                                            if (kotlin.math.abs(dragOffset) < distance) break
                                            if (!move(account.slot, direction)) break
                                            dragOffset -= direction * neighborHeight
                                            // Avoid oscillating back across the same midpoint.
                                            if (dragOffset * direction < 0f) break
                                        }
                                    }
                                }, contentAlignment = Alignment.Center) {
                                Icon(Modifier.size(22.dp), imageVector = remember {
                                    androidx.compose.ui.graphics.vector.ImageVector.Builder("ReorderMailbox", 24.dp, 24.dp, 24f, 24f).addPath(
                                        pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString("M5 7H19M5 12H19M5 17H19").toNodes(),
                                        stroke = SolidColor(androidx.compose.ui.graphics.Color.Black), strokeLineWidth = 1.8f,
                                        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round
                                    ).build()
                                }, contentDescription = null, tint = palette.summary)
                            }
                        },
                        summary = {
                            Text(text = "$unread 封未读 · $last", kind = CouiTextKind.ItemSummary,
                                color = palette.summary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }) {
                        Text(text = account.accountName.ifBlank { account.address }, kind = CouiTextKind.ItemTitle,
                            color = palette.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    }
                }
            }
        }
    }
    Group {
        Item(enabled = enabled, onClick = add, icon = {
            Icon(Modifier.size(24.dp), imageVector = remember { composeIcon() },
                contentDescription = null, tint = palette.title)
        }, trailing = { PreferenceArrow() }) {
            Text(text = "添加邮箱", kind = CouiTextKind.ItemTitle, color = palette.title)
        }
    }
}

// The group title already says "输入邮箱地址"; keep the input borderless and compact.
@Composable private fun AccountEmailInput(
    value: String, enabled: Boolean, change: (String) -> Unit
) {
    val focusManager = LocalFocusManager.current
    val textColor = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .6f)
    BasicTextField(
        value = value,
        onValueChange = { next ->
            if (next.length <= 254 || next.length < value.length) change(next)
        },
        enabled = enabled,
        singleLine = true,
        textStyle = TextStyle(fontSize = 17.sp, color = textColor),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
            autoCorrectEnabled = false
        ),
        keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
        cursorBrush = SolidColor(colors.accentOnSurface),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "输入邮箱地址" },
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) { innerTextField() }
        }
    )
}

@Composable internal fun AccountSetup(
    target: AccountFormTarget, busy: Boolean, status: String,
    google: () -> Unit, submit: (String, String, AccountSettings) -> Unit,
    verifying: Boolean = false, cancelVerify: () -> Unit = {}
) {
    var address by remember(target) { mutableStateOf(target.fixedAddress.orEmpty()) }
    var code by remember(target) { mutableStateOf("") }
    var imapHost by remember(target) { mutableStateOf("") }
    var imapPort by remember(target) { mutableStateOf("") }
    var imapSec by remember(target) { mutableStateOf(MailSecurity.SSL) }
    var smtpHost by remember(target) { mutableStateOf("") }
    var smtpPort by remember(target) { mutableStateOf("") }
    var smtpSec by remember(target) { mutableStateOf(MailSecurity.SSL) }
    var seeded by remember(target) { mutableStateOf(false) }
    val provider = providerFor(address)
    val known = provider != null
    LaunchedEffect(address) {
        if (provider != null) {
            imapHost = provider.imapHost; smtpHost = provider.smtpHost
            val sec = if (provider.cert) MailSecurity.SSL else MailSecurity.STARTTLS
            imapSec = sec; smtpSec = sec
            imapPort = AccountSettings.defaultImapPort(sec).toString()
            smtpPort = AccountSettings.defaultSmtpPort(sec).toString()
            seeded = true
        } else if (!seeded) {
            val d = AccountSettings.defaults(address)
            if (imapHost.isBlank() && d.imapHost.isNotEmpty()) { imapHost = d.imapHost; imapPort = d.imapPort.toString(); imapSec = d.imapSecurity }
            if (smtpHost.isBlank() && d.smtpHost.isNotEmpty()) { smtpHost = d.smtpHost; smtpPort = d.smtpPort.toString(); smtpSec = d.smtpSecurity }
        }
    }
    val palette = CouiPageDefaults.themeColors()
    val passwordLabel = provider?.passwordHint ?: "授权码"
    val shape = RoundedCornerShape(16.dp)
    val suggestions = when {
        !target.isNew || known -> emptyList()
        address.isBlank() || address.any{it.isWhitespace()} -> emptyList()
        '@' !in address -> EMAIL_SUFFIXES
        else -> suffixSuggestions(address).filter { it.isNotEmpty() }
    }
    if (target.isNew) {
        Group {
            Item(enabled = !busy, onClick = { code = ""; google() }, trailing = { PreferenceArrow() },
                summary = { Text(text = "授权后读取 Gmail 邮件", kind = CouiTextKind.ItemSummary, color = palette.summary) }) {
                Text(text = "使用 Google 账号", kind = CouiTextKind.ItemTitle, color = palette.title)
            }
        }
    }
    MailForm(title = if (target.isNew) "输入邮箱地址" else null) {
        if (target.isNew) {
            AccountEmailInput(address, !busy) { address = it; code = "" }
            if (suggestions.isNotEmpty()) {
                MailForm {
                    suggestions.take(48).forEachIndexed { index, suffix ->
                        if (index > 0) Divider()
                        Item(enabled = !busy, onClick = {
                            val prefix = address.substringBefore('@').trim()
                            address = if (prefix.isEmpty()) "" else "$prefix@$suffix"
                        }) {
                            val preview = address.substringBefore('@').trim() + "@" + suffix
                            Text(text = preview, kind = CouiTextKind.ItemTitle, color = palette.title, maxLines = 1)
                        }
                    }
                }
            }
        } else {
            Item(summary = { Text(text = address, kind = CouiTextKind.ItemSummary, color = palette.summary) }) {
                Text(text = "邮箱地址", kind = CouiTextKind.ItemTitle, color = palette.title)
            }
            Divider()
        }
        if (!target.isNew || known) {
            Field(passwordLabel, code, !busy, password = true) { code = it }
        }
    }
    if (target.isNew && address.isNotBlank() && '@' in address && !known) {
        MailForm(title = "手动配置（未收录的服务商）") {
            Field("收件服务器", imapHost, !busy) { imapHost = it }
            Field("收件端口", imapPort, !busy, limit = 5, keyboard = KeyboardType.Number) { imapPort = it.filter(Char::isDigit) }
            AnchorMenuRow("收件安全类型", MailSecurity.entries.map{it.label}, imapSec.ordinal, !busy) { idx ->
                val old = imapSec; imapSec = MailSecurity.entries[idx]
                if (imapPort == AccountSettings.defaultImapPort(old).toString()) imapPort = AccountSettings.defaultImapPort(imapSec).toString()
            }
            Field("发件服务器", smtpHost, !busy) { smtpHost = it }
            Field("发件端口", smtpPort, !busy, limit = 5, keyboard = KeyboardType.Number) { smtpPort = it.filter(Char::isDigit) }
            AnchorMenuRow("发件安全类型", MailSecurity.entries.map{it.label}, smtpSec.ordinal, !busy) { idx ->
                val old = smtpSec; smtpSec = MailSecurity.entries[idx]
                if (smtpPort == AccountSettings.defaultSmtpPort(old).toString()) smtpPort = AccountSettings.defaultSmtpPort(smtpSec).toString()
            }
            Field(passwordLabel, code, !busy, password = true) { code = it }
        }
    }
    val validAddress = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(address.trim())
    val validCfg = known || (imapHost.isNotBlank() && smtpHost.isNotBlank() &&
        (imapPort.toIntOrNull() ?: 0) in 1..65535 && (smtpPort.toIntOrNull() ?: 0) in 1..65535)
    FormActions {
        Action(if (busy) "处理中…" else if (target.isNew) "添加并收信" else "保存并收信",
            enabled = !busy && validAddress && code.isNotBlank() && validCfg, primary = true,
            modifier = Modifier.fillMaxWidth()) {
            val base = if (known) AccountSettings.defaults(address) else AccountSettings(imapHost = imapHost.trim(), imapPort = imapPort.toIntOrNull() ?: 0,
                imapSecurity = imapSec, smtpHost = smtpHost.trim(), smtpPort = smtpPort.toIntOrNull() ?: 0, smtpSecurity = smtpSec)
            val cfg = if (known) AccountSettings(
                imapHost = imapHost.ifBlank { base.imapHost }, imapPort = imapPort.toIntOrNull() ?: base.imapPort, imapSecurity = imapSec,
                smtpHost = smtpHost.ifBlank { base.smtpHost }, smtpPort = smtpPort.toIntOrNull() ?: base.smtpPort, smtpSecurity = smtpSec
            ) else base
            submit(address.trim(), code, cfg)
        }
        if (verifying) {
            Action("取消验证", enabled = true, primary = false,
                modifier = Modifier.fillMaxWidth()) { cancelVerify() }
        }
    }
    if (status.isNotBlank()) {
        Text(text = status, kind = CouiTextKind.ItemSummary, color = palette.summary,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp), maxLines = 5)
    }
}
