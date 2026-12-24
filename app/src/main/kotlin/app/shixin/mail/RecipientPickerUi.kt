package app.shixin.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.itos.coui.checkbox.Checkbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class RecipientField(val pickerTitle: String) {
    TO("选择收件人"),
    CC("选择抄送"),
    BCC("选择密送")
}

@Composable
internal fun RecipientContactPickerDialog(
    field: RecipientField,
    book: ContactBook,
    vault: LocalVault,
    existing: Set<String>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    // A local read-only store distinguishes "storage not ready yet" from a truly
    // empty contact book without changing MailEditor's integration signature.
    val store = rememberContactStore(vault)
    val existingKeys = remember(existing) { normalizePickerAddresses(existing) }
    val people = if (store.ready) store.book.people else book.people
    val loading = !store.ready && book.people.isEmpty() && store.error == null
    val loadError = if (!store.ready && book.people.isEmpty()) store.error.orEmpty() else ""

    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var pinyinVersion by remember { mutableIntStateOf(0) }
    var pinyinReadyFor by remember { mutableStateOf<List<SavedContact>?>(null) }
    val pinyinCache = remember { ContactPinyinCache(::contactPinyin) }
    val pinyinReady = people.isEmpty() || pinyinReadyFor == people
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(people) {
        if (people.isEmpty()) {
            pinyinVersion++
            pinyinReadyFor = people
            return@LaunchedEffect
        }
        val labels = people.map { person ->
            person.label.ifBlank { person.emails.firstOrNull().orEmpty() }
        }
        withContext(Dispatchers.Default) {
            for (label in labels) {
                ensureActive()
                pinyinCache.fields(label)
            }
            ensureActive()
        }
        ensureActive()
        pinyinVersion++
        pinyinReadyFor = people
    }

    val allModel = remember(people, existingKeys, pinyinVersion, pinyinReady) {
        if (!pinyinReady) RecipientPickerModel(emptyList(), emptyList(), 0, 0)
        else buildRecipientPickerModel(people, "", existingKeys) { name ->
            pinyinCache.cachedOrPlaceholder(name)
        }
    }
    val visibleModel = remember(allModel, people, query, existingKeys, pinyinVersion, pinyinReady) {
        if (!pinyinReady) allModel
        else if (query.isBlank()) allModel
        else buildRecipientPickerModel(people, query, existingKeys) { name ->
            pinyinCache.cachedOrPlaceholder(name)
        }
    }
    val activeSelected = remember(selected, existingKeys) { selected - existingKeys }
    val chosen = remember(activeSelected, allModel) { chosenPickerAddresses(activeSelected, allModel) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler { onDismiss() }
        Box(
            Modifier.fillMaxSize()
                .background(colors.background)
                .safeDrawingPadding()
                .imePadding()
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StandaloneRoundBack { onDismiss() }
                    T(
                        field.pickerTitle, 18, true, colors.onSurface,
                        Modifier.weight(1f).padding(start = 4.dp), lines = 1
                    )
                }
                MailForm {
                    Field(
                        "搜索姓名 / 邮箱 / 公司 / 备注 / 拼音",
                        query,
                        enabled = true,
                        limit = 100
                    ) { query = it }
                }
                when {
                    loading -> {
                        T(
                            "正在读取联系人…", 14, c = colors.onSurfaceVariant,
                            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), lines = 2
                        )
                    }
                    loadError.isNotBlank() -> {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            T(
                                loadError, 14, c = ContactErrorColor,
                                m = Modifier.weight(1f), lines = 3
                            )
                            ContactLinkText("重试", enabled = !store.saving) {
                                if (!store.saving) store.retry()
                            }
                        }
                    }
                    people.isEmpty() -> {
                        T(
                            "还没有已保存的联系人，请先在联系人页新建联系人。", 14,
                            c = colors.onSurfaceVariant,
                            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                            lines = 3
                        )
                    }
                    !pinyinReady -> {
                        T(
                            "正在整理联系人…", 14, c = colors.onSurfaceVariant,
                            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), lines = 2
                        )
                    }
                    visibleModel.isEmpty -> {
                        T(
                            "没有匹配的联系人", 14, c = colors.onSurfaceVariant,
                            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), lines = 2
                        )
                    }
                    else -> {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                visibleModel.groups.forEach { group ->
                                    item(key = "header:${group.letter}", contentType = "header") {
                                        T(
                                            group.letter, 13, false, colors.onSurfaceVariant,
                                            Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp),
                                            lines = 1
                                        )
                                    }
                                    items(
                                        count = group.entries.size,
                                        key = { index -> group.entries[index].key },
                                        contentType = { "entry" }
                                    ) { index ->
                                        val entry = group.entries[index]
                                        val checked = entry.key in activeSelected
                                        val selectable = enabled && !entry.added
                                        RecipientPickerRow(
                                            entry = entry,
                                            checked = checked,
                                            selectable = selectable,
                                            onToggle = {
                                                selected = toggleRecipientPickerSelection(
                                                    activeSelected, entry.key, selectable
                                                )
                                            }
                                        )
                                    }
                                }
                                item(key = "end", contentType = "spacer") {
                                    Spacer(Modifier.height(8.dp))
                                }
                            }
                            if (visibleModel.anchors.size >= 2) {
                                Column(
                                    Modifier.align(Alignment.CenterEnd)
                                        .padding(end = 3.dp, top = 16.dp, bottom = 16.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(colors.card.copy(alpha = .94f))
                                        .padding(vertical = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    visibleModel.anchors.forEach { (letter, index) ->
                                        Box(
                                            Modifier.size(width = 18.dp, height = 20.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .semantics { contentDescription = "跳转到 $letter" }
                                                .clickable(role = Role.Button) {
                                                    scope.launch { listState.scrollToItem(index) }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            T(letter, 10, true, colors.accentOnSurface, lines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    Action("取消") { onDismiss() }
                    Spacer(Modifier.width(8.dp))
                    Action("添加（${chosen.size}）", enabled && chosen.isNotEmpty(), primary = true) {
                        if (enabled && chosen.isNotEmpty()) onConfirm(chosen)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecipientPickerRow(
    entry: RecipientPickerEntry,
    checked: Boolean,
    selectable: Boolean,
    onToggle: () -> Unit
) {
    val alpha = if (entry.added) .55f else 1f
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .clickable(enabled = selectable, role = Role.Button, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Checkbox(checked = checked, enabled = selectable)
        ContactAvatar(entry.name, entry.address, sizeDp = 36)
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (entry.vip) VipCrown(filled = true, modifier = Modifier.size(14.dp))
                T(
                    entry.name, 15, true,
                    colors.onSurface.copy(alpha = alpha),
                    m = Modifier.weight(1f), lines = 1
                )
                if (entry.primary) T("默认", 11, c = colors.accentOnSurface, lines = 1)
                if (entry.notification) T("通知", 11, c = colors.onSurfaceVariant, lines = 1)
                if (entry.added) T("已添加", 11, c = colors.onSurfaceVariant, lines = 1)
            }
            T(
                entry.address, 13,
                c = colors.onSurfaceVariant.copy(alpha = alpha),
                m = Modifier.padding(top = 2.dp), lines = 1
            )
        }
    }
}
