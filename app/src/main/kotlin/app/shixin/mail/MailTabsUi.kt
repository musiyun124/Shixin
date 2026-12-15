package app.shixin.mail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icon.Icon
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu
import com.itos.coui.theme.CouiTheme

@Composable
internal fun MailTabStrip(
    accounts: List<Account>, scopeSlot: Int, selected: MailTab, enabled: Boolean,
    onScope: (Int) -> Unit, onSelect: (MailTab) -> Unit
) {
    val layout = remember(selected) { MailTabLayout(selected) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // The strip can pan under very large font scales; at default size all items fit.
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically) {
            ScopeTab(accounts, scopeSlot, selected == MailTab.ALL, enabled,
                onScope = onScope, onAll = { onSelect(MailTab.ALL) })
            Spacer(Modifier.width(3.dp))
            FilterTab(MailTab.UNREAD.title, selected == MailTab.UNREAD, enabled,
                Modifier.widthIn(min = 42.dp)) {
                onSelect(if (selected == MailTab.UNREAD) MailTab.ALL else MailTab.UNREAD)
            }
            FilterTab(MailTab.STARRED.title, selected == MailTab.STARRED, enabled,
                Modifier.widthIn(min = 42.dp)) {
                onSelect(if (selected == MailTab.STARRED) MailTab.ALL else MailTab.STARRED)
            }
        }
        Spacer(Modifier.width(2.dp))
        MoreCategories(layout, enabled, onSelect)
    }
}

private val TabPressShape = RoundedCornerShape(11.dp)

// Keep the underline in the same centered group as the label. Unselected
// tabs reserve the same 3dp indicator slot so switching never moves the text.
@Composable
private fun TabContent(
    active: Boolean, source: MutableInteractionSource, hoverLocked: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier.clip(TabPressShape)
            .couiButtonFeedback(CouiTheme.isDark, source, true, hoverLocked = hoverLocked)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        content()
        Spacer(Modifier.height(4.dp))
        if (active) Box(Modifier.size(20.dp, 3.dp).pill(colors.accentOnSurface))
        else Spacer(Modifier.size(20.dp, 3.dp))
    }
}

@Composable
private fun FilterTab(
    label: String, active: Boolean, enabled: Boolean, modifier: Modifier = Modifier, click: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    Box(modifier.heightIn(min = 48.dp)
        .selectable(active, source, null, enabled, Role.Tab, click),
        contentAlignment = Alignment.Center) {
        TabContent(active, source) {
            T(label, 15, active, if (active) colors.onSurface else colors.onSurfaceVariant, lines = 2)
        }
    }
}

@Composable
private fun ScopeTab(
    accounts: List<Account>, scopeSlot: Int, active: Boolean, enabled: Boolean,
    onScope: (Int) -> Unit, onAll: () -> Unit
) {
    val slot = validMailboxScope(accounts, scopeSlot)
    val choices = remember(accounts, slot) { mailboxScopeChoices(accounts, slot) }
    val label = scopeTabLabel(accounts, slot)
    if (choices.isEmpty()) {
        FilterTab(label, active, enabled, Modifier.widthIn(min = 42.dp), click = onAll)
        return
    }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val source = remember { MutableInteractionSource() }
    val fullLabel = mailboxScopeName(accounts, slot)
    val tint = if (expanded) colors.accentOnSurface else if (active) colors.onSurface else colors.onSurfaceVariant
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "Mailbox scope arrow")
    val bySlot = remember(accounts) { accounts.associateBy { it.slot } }
    val items = remember(choices, slot, bySlot) {
        choices.map { id ->
            CouiMenuItem(id, if (id < 0) ALL_MAILBOXES else bySlot.getValue(id).address, selected = id == slot)
        }
    }
    // COUI ButtonMenuSample: the popup and trigger share a small Box.
    Box {
        Box(Modifier.widthIn(max = 132.dp).heightIn(min = 48.dp)
            .semantics {
                contentDescription = "切换邮箱范围，当前$fullLabel"
                stateDescription = if (expanded) "已展开" else "已收起"
            }
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button) {
                expanded = true
            }, contentAlignment = Alignment.Center) {
            TabContent(active, source, hoverLocked = expanded) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(label, 15, active, tint, Modifier.widthIn(max = 96.dp), lines = 1)
                    Icon(Modifier.padding(start = 2.dp).size(16.dp).graphicsLayer { rotationZ = rotation },
                        imageVector = detailChevron, contentDescription = null, tint = tint)
                }
            }
        }
        Menu(expanded = enabled && expanded, onDismissRequest = { expanded = false },
            items = items, offset = DpOffset(0.dp, 4.dp), showSelectionCheckmark = false,
            onItemClick = { item ->
                expanded = false
                onScope(item.value)
            })
    }
}

@Composable
private fun MoreCategories(layout: MailTabLayout, enabled: Boolean, onSelect: (MailTab) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val source = remember { MutableInteractionSource() }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "More arrow")
    val active = layout.menuSelection != null
    val tint = if (active || expanded) colors.accentOnSurface else colors.onSurfaceVariant
    val items = remember(layout) {
        layout.overflow.map { tab -> CouiMenuItem(tab, tab.title, selected = tab == layout.menuSelection) }
    }
    // Match COUI's ButtonMenuSample. The popup's parent bounds are the button bounds.
    Box {
        Box(Modifier.heightIn(min = 48.dp)
            .semantics {
                contentDescription = if (active) "更多分类，当前${layout.buttonLabel}" else "更多分类"
                stateDescription = if (expanded) "已展开" else "已收起"
            }
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button) {
                expanded = true
            }, contentAlignment = Alignment.Center) {
            Row(Modifier.clip(TabPressShape)
                .couiButtonFeedback(CouiTheme.isDark, source, true, hoverLocked = expanded)
                .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                T(layout.buttonLabel, 14, active, tint, lines = 1)
                Icon(Modifier.padding(start = 3.dp).size(16.dp).graphicsLayer { rotationZ = rotation },
                    imageVector = detailChevron, contentDescription = null, tint = tint)
            }
        }
        Menu(expanded = enabled && expanded, onDismissRequest = { expanded = false },
            items = items, offset = DpOffset(0.dp, 4.dp), showSelectionCheckmark = false,
            onItemClick = { item ->
                expanded = false
                onSelect(item.value)
            })
    }
}
