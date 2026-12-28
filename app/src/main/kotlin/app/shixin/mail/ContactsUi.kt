package app.shixin.mail

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Divider
import com.itos.coui.menu.CouiMenuDefaults
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.CouiCollapsingAppBarState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val ContactSingle = RoundedCornerShape(18.dp)
private val ContactFirst = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
private val ContactLast = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)

private enum class ContactRowMenu { WRITE, COPY, OPEN, VIP, HIDE, DELETE }

@Composable
internal fun ContactsPage(
    accounts: List<Account>,
    slot: Int,
    enabled: Boolean,
    list: LazyListState,
    header: CouiCollapsingAppBarState,
    pad: PaddingValues,
    query: String,
    manageMailboxes: () -> Unit,
    compose: (String, () -> Unit) -> Unit,
    store: ContactStore,
    recent: List<MailContact>,
    noticeResolver: NoticeResolver,
    homeState: ContactHomeState,
    recentReady: Boolean,
    canCreate: Boolean,
    onOpen: (MailContact) -> Unit,
    onAdd: () -> Unit
) {
    val book = store.book
    val context = LocalContext.current
    val toast = LocalShixinToast.current
    val pinyinCache = homeState.pinyinCache
    val scopeKey = remember(accounts, slot) { contactScopeKey(accounts, slot) }
    LaunchedEffect(homeState, store.ready, book.people) {
        homeState.syncSaved(store.ready, book.people)
    }
    LaunchedEffect(homeState, store.ready, recentReady, scopeKey, recent, book.people) {
        homeState.syncRecent(store.ready, recentReady, scopeKey, recent, book.people)
    }
    val savedState = homeState.savedState
    val recentState = homeState.recentState
    // Lightweight book remapping in composition only reads the shared cache;
    // missing pinyin is filled by the Default-dispatcher effects in ContactHomeState.
    val savedIndex = remember(savedState, book.people, store.ready) {
        if (!store.ready || savedState == null) null
        else savedIndexForSource(savedState.source, savedState.entries, book.people) { label ->
            pinyinCache.cachedOrPlaceholder(label)
        }
    }
    val recentRows = remember(recentState, scopeKey, recent, recentReady, book, store.ready) {
        if (!store.ready || recentState == null) null
        else recentRowsForScope(
            recentState.scopeKey,
            scopeKey,
            recentState.sourceRecent,
            recentState.sourcePeople,
            recentState.rows,
            recent,
            recentReady,
            book
        ) { label ->
            pinyinCache.cachedOrPlaceholder(label)
        }
    }
    val hiddenLower = remember(book.hidden) { hiddenAddressKeys(book.hidden) }
    val notified = remember(noticeResolver, savedIndex, recentRows) {
        val keys = LinkedHashSet<String>()
        keys.addAll(noticeResolver.noticeAddresses)
        savedIndex?.forEach { index ->
            for (email in index.emailsLower) {
                if (email.isNotEmpty() && noticeResolver.isNotice(email)) keys.add(email)
            }
        }
        recentRows?.forEach { row ->
            if (row.addressKey.isNotEmpty() && noticeResolver.isNotice(row.addressKey)) {
                keys.add(row.addressKey)
            }
        }
        keys
    }
    val indexReady = savedIndex != null && recentRows != null
    // The recent-section fold is a user preference: keep it across tab switches and
    // process restarts instead of resetting to expanded on every visit.
    val foldPrefs = remember(context) {
        context.applicationContext.getSharedPreferences("sample", Context.MODE_PRIVATE)
    }
    var recentFold by remember {
        mutableStateOf(
            ContactRecentFoldState(
                collapsed = foldPrefs.getBoolean(CONTACT_RECENT_FOLD_KEY, CONTACT_RECENT_FOLD_DEFAULT)
            )
        )
    }
    val model = remember(
        savedIndex, recentRows, hiddenLower, query,
        accounts.isEmpty(), store.ready, store.error, indexReady, recentReady, notified,
        recentFold.collapsed
    ) {
        buildContactListModel(
            savedIndex ?: emptyList(),
            recentRows ?: emptyList(),
            hiddenLower,
            query,
            accounts.isEmpty(),
            store.ready,
            store.error,
            indexReady,
            notified,
            recentReady,
            recentCollapsed = recentFold.collapsed
        )
    }
    var pendingDelete by remember { mutableStateOf<SavedContact?>(null) }
    val scope = rememberCoroutineScope()

    // Programmatic scrolls (search reset, letter jump, viewport compensation) do not
    // drive the collapsing header. Re-align the header with the list position so a
    // scrolled list never sits under an expanded, transparent title (and a list
    // reset to the top does not stay under a collapsed header).
    fun reconcileHeaderWithList() {
        val info = list.layoutInfo
        if (info.totalItemsCount == 0) return
        val connection = header.nestedScrollConnection
        val atTop = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0
        val fraction = header.collapsedFraction
        if (atTop) {
            if (fraction > 0.001f) {
                connection.onPostScroll(Offset.Zero, Offset(0f, 100000f), NestedScrollSource.SideEffect)
            }
        } else if (fraction < 0.999f) {
            connection.onPreScroll(Offset(0f, -100000f), NestedScrollSource.SideEffect)
        }
    }

    LaunchedEffect(query, slot) {
        list.scrollToItem(0)
        withFrameNanos { }
        reconcileHeaderWithList()
    }
    // First visit after a cold start composes the list with no rows yet: the only
    // item is the trailing "end" spacer. When the background-built indices arrive
    // the real rows are inserted above it, and LazyColumn keeps its scroll anchor
    // on "end", jumping the list deep into the rows without any nested-scroll
    // event (the header stays expanded and transparent over the rows). Reset to
    // the first row once the indices become ready for the first time.
    var listWasReady by remember(slot) { mutableStateOf(false) }
    val rowsReady = indexReady && recentReady
    LaunchedEffect(slot, rowsReady) {
        if (rowsReady && !listWasReady) {
            listWasReady = true
            list.scrollToItem(0)
            withFrameNanos { }
            reconcileHeaderWithList()
        } else if (!rowsReady) {
            listWasReady = false
        }
    }
    // Later data refreshes can change the row set and layout after the header was
    // last measured; keep the header aligned with the list position.
    LaunchedEffect(list, header, indexReady, recentReady) {
        withFrameNanos { }
        withFrameNanos { }
        reconcileHeaderWithList()
    }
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
                    withFrameNanos { }
                    reconcileHeaderWithList()
                }
            }
        }
    }

    fun handleAction(action: ContactAction) {
        when (action) {
            ContactAction.NEW -> if (enabled && canCreate) onAdd()
            ContactAction.MAILBOXES -> if (enabled) manageMailboxes()
            ContactAction.TOGGLE_RECENT -> if (enabled) {
                recentFold = recentFold.toggle()
                foldPrefs.edit().putBoolean(CONTACT_RECENT_FOLD_KEY, recentFold.collapsed).apply()
            }
        }
    }

    fun copyEmail(address: String) {
        val value = address.trim()
        if (value.isEmpty()) return
        val ok = copyContactText(context, value)
        toast.show(if (ok) "已复制到剪贴板" else "复制失败，请手动选择邮箱")
    }

    fun hideRecent(address: String) {
        val value = address.trim()
        if (value.isEmpty() || !store.ready || store.saving) return
        store.change({ current -> current.hide(value) })
    }

    fun toggleRowVip(row: RowEntry) {
        if (!store.ready || store.saving) return
        if (row.savedId == null && !canCreate) return
        store.change({ current -> current.withRowVipToggled(row) })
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

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize()
                .nestedScroll(header.nestedScrollConnection)
                .padding(horizontal = 16.dp),
            contentPadding = contentPadding
        ) {
            itemsIndexed(
                model.entries,
                key = { _, item -> item.key },
                contentType = { _, item ->
                    when (item) {
                        is StatusEntry -> "status"
                        is HeaderEntry -> "header"
                        is RowEntry -> "row"
                        is MessageEntry -> "message"
                    }
                }
            ) { _, entry ->
                when (entry) {
                    is StatusEntry -> ContactStatusRow(
                        entry = entry,
                        actionEnabled = !store.saving,
                        onRetry = { if (!store.saving && !store.ready) store.retry() },
                        onClear = { if (!store.saving) store.clearError() }
                    )
                    is HeaderEntry -> ContactSectionHeader(
                        entry = entry,
                        actionEnabled = enabled,
                        onAction = { action -> handleAction(action) }
                    )
                    is RowEntry -> ContactHomeRow(
                        entry = entry,
                        enabled = enabled,
                        canMutate = store.ready && !store.saving,
                        canCreate = canCreate,
                        onOpenContact = { row ->
                            if (enabled) onOpen(MailContact(row.name, row.address))
                        },
                        onCompose = { address ->
                            if (enabled && address.isNotBlank()) compose(address) { }
                        },
                        onCopy = { address -> copyEmail(address) },
                        onToggleVip = { row -> toggleRowVip(row) },
                        onDelete = { row ->
                            if (store.ready && !store.saving) {
                                val id = row.savedId
                                if (id != null) {
                                    val person = store.book.people.firstOrNull { it.id == id }
                                    if (person != null) pendingDelete = person
                                }
                            }
                        },
                        onHideRecent = { address -> hideRecent(address) }
                    )
                    is MessageEntry -> Column(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        T(entry.text, 15, c = colors.onSurfaceVariant, lines = 3)
                        entry.primaryLabel?.let { label ->
                            Action(label, enabled, primary = true) {
                                entry.primaryKey?.let { handleAction(it) }
                            }
                        }
                        entry.secondaryLabel?.let { label ->
                            Action(label, enabled) {
                                entry.secondaryKey?.let { handleAction(it) }
                            }
                        }
                    }
                }
            }
            // Only pad a list that actually has rows: when the only item is the
            // trailing spacer, LazyColumn anchors to key "end" and the first real
            // rows insert above it, which jumps the list to the bottom for a frame.
            if (model.entries.isNotEmpty()) {
                item(key = "end", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
            }
        }
        if (model.showIndex && model.anchors.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.CenterEnd)
                    .padding(end = 1.dp, top = 16.dp, bottom = 16.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.card.copy(alpha = .94f))
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                model.anchors.forEach { (letter, index) ->
                    Box(
                        Modifier.size(width = 18.dp, height = 20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .semantics { contentDescription = "跳转到 $letter" }
                            .clickable(role = Role.Button) {
                                scope.launch {
                                    list.scrollToItem(index)
                                    withFrameNanos { }
                                    reconcileHeaderWithList()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        T(letter, 10, true, colors.accentOnSurface, lines = 1)
                    }
                }
            }
        }
    }

    pendingDelete?.let { person ->
        Confirm(
            title = "删除联系人？",
            description = "将删除「${person.label}」的本地联系人信息，不会删除邮件。",
            button = "删除",
            close = { pendingDelete = null }
        ) {
            pendingDelete = null
            if (store.ready && !store.saving) {
                store.change({ current -> current.remove(person.id) })
            }
        }
    }
}

@Composable
private fun ContactStatusRow(
    entry: StatusEntry,
    actionEnabled: Boolean,
    onRetry: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        T(
            entry.text,
            13,
            c = if (entry.error) ContactErrorColor else colors.onSurfaceVariant,
            m = Modifier.weight(1f),
            lines = 3
        )
        if (entry.showRetry) {
            ContactLinkText("重试", enabled = actionEnabled, onClick = onRetry)
        }
        if (entry.showClear) {
            ContactLinkText(
                "关闭",
                enabled = actionEnabled,
                color = colors.onSurfaceVariant,
                onClick = onClear
            )
        }
    }
}

@Composable
private fun ContactSectionHeader(
    entry: HeaderEntry,
    actionEnabled: Boolean,
    onAction: (ContactAction) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (entry.vip) {
            VipCrown(filled = true, modifier = Modifier.padding(end = 4.dp).size(15.dp))
        }
        T(entry.title, 13, false, colors.onSurfaceVariant, lines = 1)
        val meta = entry.meta
        if (meta != null) {
            T(" · $meta", 12, c = colors.onSurfaceVariant.copy(alpha = .62f), lines = 1)
        }
        Spacer(Modifier.weight(1f))
        val actionLabel = entry.actionLabel
        val actionKey = entry.actionKey
        if (actionLabel != null && actionKey != null) {
            ContactLinkText(
                actionLabel,
                enabled = actionEnabled,
                onClick = { onAction(actionKey) }
            )
        }
    }
}

@Composable
internal fun ContactHomeRow(
    entry: RowEntry,
    enabled: Boolean,
    onOpenContact: (RowEntry) -> Unit,
    onCompose: (String) -> Unit,
    onCopy: (String) -> Unit,
    onToggleVip: (RowEntry) -> Unit,
    onDelete: (RowEntry) -> Unit,
    onHideRecent: (String) -> Unit,
    allowDelete: Boolean = true,
    canMutate: Boolean = true,
    canCreate: Boolean = true
) {
    val anchor = rememberCouiMenuAnchor()
    var menuOpen by remember { mutableStateOf(false) }
    val saved = entry.savedId != null
    val menuActions = remember(saved, entry.vip, entry.recent, allowDelete, entry.notification) {
        if (saved) buildList {
            if (!entry.notification) add(ContactRowMenu.WRITE to "写信")
            add(ContactRowMenu.COPY to "复制邮箱")
            add(ContactRowMenu.OPEN to "查看详情")
            add(ContactRowMenu.VIP to if (entry.vip) "取消 VIP" else "设为 VIP")
            if (entry.recent) add(ContactRowMenu.HIDE to "隐藏近期")
            if (allowDelete) add(ContactRowMenu.DELETE to "删除联系人")
        } else buildList {
            add(ContactRowMenu.OPEN to "查看详情")
            add(ContactRowMenu.VIP to "设为 VIP")
            if (!entry.notification) add(ContactRowMenu.WRITE to "写信")
            add(ContactRowMenu.COPY to "复制邮箱")
            if (entry.recent) add(ContactRowMenu.HIDE to "隐藏近期")
        }
    }
    val menuItems = remember(menuActions, enabled, canMutate, canCreate, saved) {
        menuActions.mapIndexed { index, item ->
            val action = item.first
            val actionEnabled = enabled && when (action) {
                ContactRowMenu.VIP -> canMutate && (saved || canCreate)
                ContactRowMenu.HIDE, ContactRowMenu.DELETE -> canMutate
                ContactRowMenu.WRITE, ContactRowMenu.COPY, ContactRowMenu.OPEN -> true
            }
            CouiMenuItem(index, item.second, enabled = actionEnabled)
        }
    }
    val shape = when {
        entry.first && entry.last -> ContactSingle
        entry.first -> ContactFirst
        entry.last -> ContactLast
        else -> null
    }
    val surface = if (shape != null) {
        Modifier.clip(shape).background(colors.card)
    } else {
        Modifier.background(colors.card)
    }
    val baseStyle = CouiMenuDefaults.style(CouiTheme.isDark)
    val menuStyle = baseStyle.copy(itemTextStyle = baseStyle.itemTextStyle.copy(color = colors.accentOnSurface))
    Box(Modifier.fillMaxWidth().then(surface)) {
        if (!entry.first) {
            Divider(
                modifier = Modifier.background(colors.card),
                startIndent = 16.dp,
                endIndent = 16.dp
            )
        }
        Row(
            Modifier.fillMaxWidth().couiMenuAnchor(anchor)
                .combinedClickable(
                    enabled = enabled,
                    onClick = { onOpenContact(entry) },
                    onLongClick = { if (enabled) anchor.open { menuOpen = true } }
                )
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ContactAvatar(entry.name, entry.address, sizeDp = 42)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(
                        entry.name, 16, false, colors.onSurface,
                        Modifier.weight(1f, fill = false), lines = 1
                    )
                    if (entry.notification) {
                        Box(
                            Modifier.padding(start = 6.dp).clip(RoundedCornerShape(5.dp))
                                .background(colors.onSurfaceVariant.copy(alpha = .10f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            T("通知", 10, false, colors.onSurfaceVariant, lines = 1)
                        }
                    }
                }
                T(
                    entry.summary,
                    13,
                    c = colors.onSurfaceVariant,
                    m = Modifier.padding(top = 2.dp),
                    lines = 1
                )
            }
            if (!entry.notification && entry.address.isNotBlank()) {
                ContactIconButton(
                    icon = ContactEnvelopeIcon,
                    description = "写信给 ${entry.name}",
                    enabled = enabled,
                    onClick = {
                        if (!entry.notification && entry.address.isNotBlank()) onCompose(entry.address)
                    }
                )
            }
        }
        Menu(
            expanded = menuOpen,
            anchor = anchor,
            style = menuStyle,
            onDismissRequest = { menuOpen = false },
            items = menuItems,
            onItemClick = { item ->
                menuOpen = false
                val action = menuActions.getOrNull(item.value)?.first
                val actionEnabled = menuItems.getOrNull(item.value)?.enabled == true
                if (action != null && actionEnabled) {
                    when (action) {
                        ContactRowMenu.WRITE -> if (!entry.notification) onCompose(entry.address)
                        ContactRowMenu.COPY -> onCopy(entry.address)
                        ContactRowMenu.OPEN -> onOpenContact(entry)
                        ContactRowMenu.VIP -> onToggleVip(entry)
                        ContactRowMenu.HIDE -> onHideRecent(entry.address)
                        ContactRowMenu.DELETE -> onDelete(entry)
                    }
                }
            }
        )
    }
}
