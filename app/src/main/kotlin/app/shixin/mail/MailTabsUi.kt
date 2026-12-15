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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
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
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // Mailbox scope stays on the left; every filter lives in the single 筛选 menu.
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically) {
            ScopeTab(accounts, scopeSlot, selected == MailTab.ALL, enabled,
                onScope = onScope, onAll = { onSelect(MailTab.ALL) })
        }
        Spacer(Modifier.width(2.dp))
        FilterButton(selected, enabled, onSelect)
    }
}

private fun funnelIcon(filled: Boolean) = ImageVector.Builder(if (filled) "FilterOn" else "FilterOff",
    24.dp, 24.dp, 24f, 24f).addPath(
    pathData = PathParser().parsePathString("M3 5H21L14 13V19L10 17V13L3 5Z").toNodes(),
    fill = if (filled) SolidColor(Color.Black) else null,
    stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
).build()
private val filterOutlineIcon by lazy { funnelIcon(false) }
private val filterFilledIcon by lazy { funnelIcon(true) }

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
private fun FilterButton(selected: MailTab, enabled: Boolean, onSelect: (MailTab) -> Unit) {
    val layout = remember(selected) { MailTabLayout(selected) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val source = remember { MutableInteractionSource() }
    val active = layout.hasSelection
    val tint = if (active || expanded) colors.accentOnSurface else colors.onSurfaceVariant
    val label = layout.buttonLabel
    val items = remember(selected) {
        layout.items.map { tab ->
            CouiMenuItem(tab, tab.filterLabel, selected = tab == selected, dividerBefore = tab == MailTab.SENT)
        }
    }
    Box {
        Box(Modifier.heightIn(min = 48.dp)
            .semantics {
                contentDescription = "邮件筛选，当前$label"
                stateDescription = if (expanded) "已展开" else "已收起"
            }
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button) {
                expanded = true
            }, contentAlignment = Alignment.Center) {
            Row(Modifier.clip(TabPressShape)
                .couiButtonFeedback(CouiTheme.isDark, source, true, hoverLocked = expanded)
                .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Modifier.size(18.dp),
                    imageVector = if (active || expanded) filterFilledIcon else filterOutlineIcon,
                    contentDescription = null, tint = tint)
                Spacer(Modifier.width(4.dp))
                T(label, 14, active, tint, lines = 1)
            }
        }
        Menu(expanded = enabled && expanded, onDismissRequest = { expanded = false },
            items = items, offset = DpOffset(0.dp, 4.dp), showSelectionCheckmark = true,
            onItemClick = { item ->
                expanded = false
                onSelect(item.value)
            })
    }
}
