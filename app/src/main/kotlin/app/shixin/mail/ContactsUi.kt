package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.icon.Icon
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Item
import com.itos.coui.shape.CouiCapsuleShape
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// One grouped card, not one card per row: the shapes and the divider mirrors the
// inbox list, so the page keeps a single background layer per contact group.
private val ContactSingle = RoundedCornerShape(18.dp)
private val ContactFirst = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
private val ContactLast = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)

private fun contactIcon(name: String, path: String, stroke: Float = 1.8f) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(path).toNodes(),
        stroke = SolidColor(Color.Black), strokeLineWidth = stroke,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
    ).build()

private val searchIcon by lazy { contactIcon("contact-search", "M10 3A7 7 0 1 0 10 17A7 7 0 1 0 10 3 M15.2 15.2L21 21") }
private val clearIcon by lazy { contactIcon("contact-clear", "M6 6L18 18 M18 6L6 18", 2f) }

// Borderless COUI TextField inside a capsule: the official input row plus the
// official capsule shape, so the page no longer borrows the account form card.
@Composable private fun ContactSearch(query: String, enabled: Boolean, change: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 10.dp)
            .background(colors.card, CouiCapsuleShape)
            .padding(start = 14.dp, end = 6.dp)
            .semantics { contentDescription = "搜索姓名或邮箱" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Modifier.size(18.dp), searchIcon, contentDescription = null, tint = colors.onSurfaceVariant)
        com.itos.coui.textfield.TextField(
            modifier = Modifier.weight(1f).padding(start = 10.dp),
            value = query,
            onValueChange = { next -> if (next.length <= 254 || next.length < query.length) change(next) },
            enabled = enabled,
            minLines = 1, maxLines = 1,
            contentPadding = PaddingValues(0.dp),
            textStyle = TextStyle(fontSize = 15.sp),
            placeholder = "搜索姓名或邮箱",
            trailing = if (query.isEmpty()) null else {
                {
                    Box(Modifier.size(36.dp).clickable(role = Role.Button) { change("") },
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(20.dp).background(colors.onSurfaceVariant.copy(alpha = .16f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(Modifier.size(12.dp), clearIcon, contentDescription = "清空",
                                tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        )
    }
}

@Composable internal fun ContactsPage(
    accounts: List<Account>, slot: Int, enabled: Boolean, list: LazyListState,
    pad: PaddingValues, query: String, changeQuery: (String) -> Unit,
    manageMailboxes: () -> Unit, compose: (String) -> Unit
) {
    // Recompute only when the underlying messages actually change, not on every
    // snapshot object handed over by a refresh.
    val signature = remember(accounts, slot) { contactSignature(accounts, slot) }
    val contacts by produceState<List<MailContact>?>(null, signature) {
        value = withContext(Dispatchers.Default) { recentContacts(accounts, slot) }
    }
    val results = remember(contacts, query) { filterContacts(contacts.orEmpty(), query) }
    val scope = mailboxScopeName(accounts, slot)
    LaunchedEffect(query, slot) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(pad)) {
        // Outside the list: the field stays put while the list scrolls under it.
        ContactSearch(query, enabled, changeQuery)
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 12.dp)) {
            item(key = "section") {
                T("$scope · 近期发件人", 13, c = colors.onSurfaceVariant, m = Modifier.padding(8.dp), lines = 2)
            }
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
                val surface = when {
                    results.size == 1 -> Modifier.background(colors.card, ContactSingle)
                    index == 0 -> Modifier.background(colors.card, ContactFirst)
                    index == results.lastIndex -> Modifier.background(colors.card, ContactLast)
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
}
