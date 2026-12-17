package app.shixin.mail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
        // Mailbox scope stays on the left; every filter lives in the single filter menu.
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically) {
            ScopeTab(accounts, scopeSlot, enabled, onScope = onScope, onAll = { onSelect(MailTab.ALL) })
        }
        Spacer(Modifier.width(2.dp))
        FilterButton(selected, enabled, onSelect)
    }
}

private fun lineIcon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    pathData = PathParser().parsePathString(path).toNodes(),
    stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
).build()

private val filterOutlineIcon by lazy { lineIcon("FilterOff", "M3 5H21L14 13V19L10 17V13L3 5Z") }
private val filterFilledIcon by lazy {
    ImageVector.Builder("FilterOn", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M3 5H21L14 13V19L10 17V13L3 5Z").toNodes(),
        fill = SolidColor(Color.Black), stroke = SolidColor(Color.Black), strokeLineWidth = 1.2f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
    ).build()
}
// Mailbox icon on the scope entry mirrors the funnel on the filter entry.
private val scopeIcon by lazy {
    lineIcon("Mailbox", "M3 13L5.2 5.5A2 2 0 0 1 7.1 4H16.9A2 2 0 0 1 18.8 5.5L21 13M3 13H8L9.2 15.6H14.8L16 13H21V17.5A2 2 0 0 1 19 19.5H5A2 2 0 0 1 3 17.5Z")
}
// Solid small triangle instead of the thin chevron, matching the funnel weight.
private val scopeArrow by lazy {
    ImageVector.Builder("ScopeArrow", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M6 9L12 15L18 9Z").toNodes(),
        fill = SolidColor(Color.Black)
    ).build()
}

private val TabPressShape = RoundedCornerShape(11.dp)
private val ControlPadding = PaddingValues(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)

@Composable
private fun ScopeTab(
    accounts: List<Account>, scopeSlot: Int, enabled: Boolean,
    onScope: (Int) -> Unit, onAll: () -> Unit
) {
    val slot = validMailboxScope(accounts, scopeSlot)
    val choices = remember(accounts, slot) { mailboxScopeChoices(accounts, slot) }
    val label = scopeTabLabel(accounts, slot)
    val source = remember { MutableInteractionSource() }
    val fullLabel = mailboxScopeAccessibilityName(accounts, slot)
    if (choices.isEmpty()) {
        // Single mailbox: static entry with no menu arrow, same icon/text metrics.
        val tint = colors.onSurfaceVariant
        Box(Modifier.heightIn(min = 48.dp)
            .semantics { contentDescription = "邮箱范围，$fullLabel" }
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button) { onAll() },
            contentAlignment = Alignment.Center) {
            Row(Modifier.clip(TabPressShape)
                .couiButtonFeedback(CouiTheme.isDark, source, true)
                .padding(ControlPadding), verticalAlignment = Alignment.CenterVertically) {
                Icon(Modifier.size(18.dp), scopeIcon, contentDescription = null, tint = tint)
                Spacer(Modifier.width(4.dp))
                T(label, 14, false, tint, lines = 1)
            }
        }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val tint = if (expanded) colors.accentOnSurface else colors.onSurfaceVariant
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "Mailbox scope arrow")
    val bySlot = remember(accounts) { accounts.associateBy { it.slot } }
    val items = remember(choices, slot, bySlot) {
        choices.map { id ->
            CouiMenuItem(id, if (id < 0) ALL_MAILBOXES else bySlot.getValue(id).accountName.trim().ifEmpty { bySlot.getValue(id).address }, selected = id == slot)
        }
    }
    // COUI ButtonMenuSample: the popup and trigger share a small Box.
    Box {
        Box(Modifier.heightIn(min = 48.dp)
            .semantics {
                contentDescription = "切换邮箱范围，当前$fullLabel"
                stateDescription = if (expanded) "已展开" else "已收起"
            }
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button) {
                expanded = true
            }, contentAlignment = Alignment.Center) {
            Row(Modifier.clip(TabPressShape)
                .couiButtonFeedback(CouiTheme.isDark, source, true, hoverLocked = expanded)
                .padding(ControlPadding), verticalAlignment = Alignment.CenterVertically) {
                Icon(Modifier.size(18.dp), scopeIcon, contentDescription = null, tint = tint)
                Spacer(Modifier.width(4.dp))
                T(label, 14, false, tint, lines = 1)
                Spacer(Modifier.width(3.dp))
                Icon(Modifier.size(14.dp).graphicsLayer { rotationZ = rotation },
                    scopeArrow, contentDescription = null, tint = tint)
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
                .padding(ControlPadding),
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
