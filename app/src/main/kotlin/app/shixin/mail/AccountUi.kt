package app.shixin.mail

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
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
    openInbox: (Int) -> Unit, add: () -> Unit, update: (Account) -> Unit, remove: (Account) -> Unit
) {
    val palette = CouiPageDefaults.themeColors()
    var removing by remember { mutableStateOf<Account?>(null) }
    if (accounts.isNotEmpty()) {
        Group {
            Item(modifier = Modifier.semantics { selected = selectedSlot < 0 }, enabled = enabled,
                onClick = { openInbox(-1) }, trailing = {
                    Text(text = "${accounts.size} 个邮箱", kind = CouiTextKind.ItemValue, color = palette.summary)
                    PreferenceArrow()
                }) {
                Text(text = "统一收件箱", kind = CouiTextKind.ItemTitle,
                    color = if (selectedSlot < 0) colors.accentOnSurface else palette.title)
            }
        }
        Group(title = "我的邮箱") {
            accounts.forEachIndexed { index, account ->
                key(account.slot, account.address) {
                    if (index > 0) Divider()
                    val current = selectedSlot == account.slot
                    val unread = remember(account.messages) { account.messages.count { it.unread } }
                    val last = remember(account.last) {
                        if (account.last > 0) "上次刷新 ${stamp(account.last)}" else "尚未刷新"
                    }
                    Item(modifier = Modifier.semantics { selected = current }, enabled = enabled,
                        onClick = { openInbox(account.slot) },
                        summary = {
                            Text(text = "$unread 封未读 · $last", kind = CouiTextKind.ItemSummary,
                                color = palette.summary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        },
                        trailing = {
                            MailboxMenu(account, enabled, onUpdate = { update(account) },
                                onRemove = { removing = account })
                        }) {
                        Text(text = account.address, kind = CouiTextKind.ItemTitle,
                            color = if (current) colors.accentOnSurface else palette.title,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    Group(footer = if (accounts.isEmpty()) "支持 QQ 邮箱、网易 163 和 Gmail。" else null) {
        Item(enabled = enabled, onClick = add, icon = {
            Icon(Modifier.size(24.dp), imageVector = remember { composeIcon() },
                contentDescription = null, tint = palette.title)
        }, trailing = { PreferenceArrow() }) {
            Text(text = "添加邮箱", kind = CouiTextKind.ItemTitle, color = palette.title)
        }
    }
    removing?.let { target ->
        if (enabled && accounts.matchingAccount(target) != null) {
            Confirm("移除账户？", "${target.address}\n仅清除此账户在本机的邮件、登录信息、草稿和译文。服务器上的邮件不受影响。",
                "确认移除", { removing = null }) {
                if (removing === target) {
                    removing = null
                    remove(target)
                }
            }
        }
    }
}

@Composable internal fun AccountSetup(
    target: AccountFormTarget, busy: Boolean, status: String,
    google: () -> Unit, submit: (String, String) -> Unit
) {
    var address by remember(target) { mutableStateOf(target.fixedAddress.orEmpty()) }
    var code by remember(target) { mutableStateOf("") }
    val gmail = address.trim().endsWith("@gmail.com", true)
    val palette = CouiPageDefaults.themeColors()
    if (target.isNew) {
        Group {
            Item(enabled = !busy, onClick = { code = ""; google() }, trailing = { PreferenceArrow() },
                summary = { Text(text = "授权后读取 Gmail 邮件", kind = CouiTextKind.ItemSummary, color = palette.summary) }) {
                Text(text = "使用 Google 账号", kind = CouiTextKind.ItemTitle, color = palette.title)
            }
        }
    }
    MailForm(title = if (target.isNew) "使用授权码或应用密码" else null,
        footer = when {
            gmail -> "请使用 Google 的 16 位应用专用密码。"
            target.isNew -> "QQ 和网易 163 邮箱请使用 IMAP 授权码。"
            else -> null
        }) {
        if (target.isNew) {
            Field("邮箱地址", address, !busy, keyboard = KeyboardType.Email) { address = it; code = "" }
        } else {
            Item(summary = { Text(text = address, kind = CouiTextKind.ItemSummary, color = palette.summary) }) {
                Text(text = "邮箱地址", kind = CouiTextKind.ItemTitle, color = palette.title)
            }
            Divider()
        }
        Field(if (gmail) "Google 应用专用密码" else "IMAP 授权码", code, !busy, password = true) { code = it }
        FormActions {
            Action(if (busy) "处理中…" else if (target.isNew) "添加并收信" else "保存并收信",
                enabled = !busy && address.isNotBlank() && code.isNotBlank(), primary = true,
                modifier = Modifier.fillMaxWidth()) { submit(address, code) }
        }
    }
    if (status.isNotBlank()) {
        Text(text = status, kind = CouiTextKind.ItemSummary, color = palette.summary,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp), maxLines = 5)
    }
}
