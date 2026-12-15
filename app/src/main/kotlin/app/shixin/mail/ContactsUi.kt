package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun ContactsPage(
    accounts: List<Account>, slot: Int, enabled: Boolean, list: LazyListState,
    pad: PaddingValues, query: String, changeQuery: (String) -> Unit,
    manageMailboxes: () -> Unit, compose: (String) -> Unit
) {
    val contacts by key(accounts, slot) {
        produceState<List<MailContact>?>(null) {
            value = withContext(Dispatchers.Default) { recentContacts(accounts, slot) }
        }
    }
    val results = remember(contacts, query) { filterContacts(contacts.orEmpty(), query) }
    val scope = mailboxScopeName(accounts, slot)
    LaunchedEffect(query, slot) { list.scrollToItem(0) }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "search") {
            MailForm { Field("搜索姓名或邮箱", query, limit = 254, change = changeQuery) }
        }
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
        items(results, key = { it.address.lowercase() }, contentType = { "contact" }) { contact ->
            Item(modifier = Modifier.background(colors.card, RoundedCornerShape(18.dp)),
                enabled = enabled, onClick = { compose(contact.address) },
                trailing = { Text(text = "写信", kind = CouiTextKind.ItemValue, color = colors.accentOnSurface) },
                summary = { Text(text = contact.address, kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }) {
                Text(text = contact.name, kind = CouiTextKind.ItemTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        item(key = "end") { Spacer(Modifier.height(12.dp)) }
    }
}
