package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

// One grouped card, not one card per row: shapes and divider mirror the inbox.
private val ContactSingle = RoundedCornerShape(18.dp)
private val ContactFirst = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
private val ContactLast = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)

@Composable internal fun ContactsPage(
    accounts: List<Account>, slot: Int, enabled: Boolean, list: LazyListState,
    pad: PaddingValues, query: String,
    manageMailboxes: () -> Unit, compose: (String) -> Unit
) {
    // Recompute only when the underlying messages actually change, not on every
    // snapshot object handed over by a refresh.
    val signature = remember(accounts, slot) { contactSignature(accounts, slot) }
    val contacts by produceState<List<MailContact>?>(null, signature) {
        value = withContext(Dispatchers.Default) { recentContacts(accounts, slot) }
    }
    val results = remember(contacts, query) { filterContacts(contacts.orEmpty(), query) }
    LaunchedEffect(query, slot) { list.scrollToItem(0) }
    // Closing the keyboard grows the viewport; a short list can be left anchored at a
    // stale offset with blank space below the last item. React only to viewport growth
    // (keyboard close / window resize), never to the collapsing header's padding animation.
    LaunchedEffect(list) {
        fun blankBelow(): Int {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            return if (last != null && last.index == info.totalItemsCount - 1) {
                info.viewportSize.height - (last.offset + last.size + info.afterContentPadding)
            } else 0
        }
        var previous = 0
        snapshotFlow { list.layoutInfo.viewportSize.height }.distinctUntilChanged().collect { height ->
            val grew = previous > 0 && height > previous
            previous = height
            if (grew) {
                withFrameNanos { }
                val blank = blankBelow()
                if (blank > 8) {
                    list.scrollBy(-blank.toFloat())
                    withFrameNanos { }
                    if (blankBelow() > 8) list.scrollToItem(0)
                }
            }
        }
    }
    val direction = LocalLayoutDirection.current
    // Full-viewport list: the floating search bar sits above it, and items scroll
    // under the bar. Delegate the top padding to the collapsing header at layout time:
    // its value carries the animated translation and must not be snapshotted in remember.
    val contentPadding = remember(pad, direction) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = pad.calculateStartPadding(layoutDirection)
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = pad.calculateEndPadding(layoutDirection)
            override fun calculateTopPadding() = pad.calculateTopPadding() + 8.dp
            override fun calculateBottomPadding() = pad.calculateBottomPadding() + 12.dp
        }
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = contentPadding) {
        if (results.isEmpty()) item(key = "empty") {
            val text = when {
                contacts == null -> "正在整理联系人…"
                accounts.isEmpty() -> "添加邮箱并收信后，这里会显示近期发件人。"
                query.isNotBlank() -> "没有匹配的联系人"
                else -> "当前收件箱暂无可用的发件人地址"
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                T(text, 15, c = colors.onSurfaceVariant, lines = 3)
                if (accounts.isEmpty() && contacts != null) Action("我的邮箱", enabled, click = manageMailboxes)
            }
        }
        itemsIndexed(results, key = { _, contact -> contact.key }, contentType = { _, _ -> "contact" }) { index, contact ->
            // Clip the press highlight to the card shape, like the inbox rows do.
            val surface = when {
                results.size == 1 -> Modifier.clip(ContactSingle).background(colors.card)
                index == 0 -> Modifier.clip(ContactFirst).background(colors.card)
                index == results.lastIndex -> Modifier.clip(ContactLast).background(colors.card)
                else -> Modifier.background(colors.card)
            }
            if (index > 0) Divider(modifier = Modifier.background(colors.card),
                startIndent = 16.dp, endIndent = 16.dp)
            Item(modifier = surface, enabled = enabled, onClick = { compose(contact.address) },
                trailing = { Text(text = "写信", kind = CouiTextKind.ItemValue, color = colors.accentOnSurface) },
                summary = { Text(text = contact.address, kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }) {
                Text(text = contact.name, kind = CouiTextKind.ItemTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        item(key = "end") { Spacer(Modifier.height(12.dp)) }
    }
}
