package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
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
    onOpen: (Int) -> Unit, add: () -> Unit
) {
    val palette = CouiPageDefaults.themeColors()
    if (accounts.isNotEmpty()) {
        Group {
            accounts.forEachIndexed { index, account ->
                key(account.slot, account.address) {
                    if (index > 0) Divider()
                    val unread = remember(account.messages) { account.messages.count { it.unread } }
                    val last = remember(account.last) {
                        if (account.last > 0) "上次刷新 ${stamp(account.last)}" else "尚未刷新"
                    }
                    Item(enabled = enabled, onClick = { if (enabled) onOpen(account.slot) },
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
    Group {
        Item(enabled = enabled, onClick = add, icon = {
            Icon(Modifier.size(24.dp), imageVector = remember { composeIcon() },
                contentDescription = null, tint = palette.title)
        }, trailing = { PreferenceArrow() }) {
            Text(text = "添加邮箱", kind = CouiTextKind.ItemTitle, color = palette.title)
        }
    }
}

@Composable internal fun AccountSetup(
    target: AccountFormTarget, busy: Boolean, status: String,
    google: () -> Unit, submit: (String, String, AccountSettings) -> Unit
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
        if (known && provider != null) {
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
            val at = address.indexOf('@')
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth().background(colors.card, shape).border(1.dp, colors.outlineVariant, shape)
                    .padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        if (address.isEmpty()) T("输入邮箱地址", 17, c = palette.summary)
                        BasicTextField(value = address, onValueChange = { address = it; code = "" }, enabled = !busy,
                            singleLine = true, textStyle = TextStyle(fontSize = 17.sp, color = colors.onSurface),
                            cursorBrush = SolidColor(colors.accentOnSurface), modifier = Modifier.fillMaxWidth())
                    }
                    if (address.isNotEmpty()) {
                        Box(Modifier.size(36.dp).clickable(enabled = !busy) { address = ""; code = "" }, contentAlignment = Alignment.Center) {
                            T("×", 20, c = palette.summary)
                        }
                    }
                }
            }
            if (suggestions.isNotEmpty()) {
                MailForm {
                    suggestions.take(48).forEachIndexed { index, suffix ->
                        if (index > 0) Divider()
                        Item(enabled = !busy, onClick = {
                            val prefix = address.substringBefore('@').trim()
                            address = if (prefix.isEmpty()) "" else "$prefix@$suffix"
                        }, summary = {
                            Text(text = address.substringBefore('@') + "@" + suffix, kind = CouiTextKind.ItemSummary, color = palette.summary, maxLines = 1)
                        }) {
                            Text(text = "@" + suffix, kind = CouiTextKind.ItemTitle, color = palette.title)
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
    }
    if (status.isNotBlank()) {
        Text(text = status, kind = CouiTextKind.ItemSummary, color = palette.summary,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp), maxLines = 5)
    }
}
