package app.shixin.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.icon.Icon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    // The confirm action lives in the title row now; it stays inert until a row is picked.
    val canAdd = enabled && chosen.isNotEmpty()
    // The letter column is an overlay pinned to the safe area (outside imePadding), so it
    // is only drawn when the list branch below actually renders rows.
    val showLetterIndex = !loading && loadError.isBlank() && people.isNotEmpty() &&
        pinyinReady && !visibleModel.isEmpty

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler { onDismiss() }
        // The letter column is an overlay of this outer Box: it only sees the safe
        // area (never imePadding), so opening/closing the keyboard cannot shift it.
        Box(Modifier.fillMaxSize().background(colors.background)) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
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
                        // Top-right confirm, matching the 编辑 button on the contact detail page.
                        Box(
                            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .semantics { contentDescription = "添加（${chosen.size}）" }
                                .clickable(enabled = canAdd, role = Role.Button) {
                                    if (canAdd) onConfirm(chosen)
                                }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            T(
                                "添加（${chosen.size}）", 15, true,
                                if (canAdd) colors.accentOnSurface
                                else colors.accentOnSurface.copy(alpha = .38f),
                                lines = 1
                            )
                        }
                    }
                    RecipientPickerSearchBar(query) { query = it }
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
                                            key = { index -> "${group.letter}:$index:${group.entries[index].key}" },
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
                            }
                        }
                    }
                }
            }
            if (showLetterIndex) {
                RecipientPickerLetterIndex(
                    model = visibleModel,
                    listState = listState,
                    scope = scope,
                    modifier = Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(end = 2.dp)
                )
            }
        }
    }
}

// Right-edge A-Z (+ #) scrubber for the picker. Every letter is always rendered no
// matter how many contacts exist or what the search filter leaves; pressing or dragging
// maps the finger's y offset onto a letter, scrolls the list to that group when the
// model has one, and mirrors the letter in a magnified round bubble left of the column.
@Composable
private fun RecipientPickerLetterIndex(
    model: RecipientPickerModel,
    listState: LazyListState,
    scope: CoroutineScope,
    modifier: Modifier = Modifier
) {
    val latestModel = rememberUpdatedState(model)
    var activeLetter by remember { mutableStateOf<String?>(null) }
    var columnHeightPx by remember { mutableIntStateOf(0) }
    val scrollJob = remember { mutableStateOf<Job?>(null) }
    val letterAt: (Float) -> String = { y ->
        val count = recipientPickerIndexLetters.size
        val slot = if (columnHeightPx > 0) columnHeightPx / count.toFloat() else 1f
        val index = (y / slot).toInt().coerceIn(0, count - 1)
        recipientPickerIndexLetters[index]
    }
    val pick: (String) -> Unit = { letter ->
        if (activeLetter != letter) {
            activeLetter = letter
            val anchor = recipientPickerLetterAnchor(letter, latestModel.value)
            if (anchor != null) {
                scrollJob.value?.cancel()
                scrollJob.value = scope.launch { listState.scrollToItem(anchor) }
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxHeight().width(24.dp)) {
        val count = recipientPickerIndexLetters.size
        val itemHeight = (maxHeight / count).coerceAtMost(20.dp)
        val columnHeight = (itemHeight * count).coerceAtMost(maxHeight)
        // Dp is Float: (maxHeight / count) * count can round a hair above maxHeight and
        // make the centred top padding negative, which Compose rejects with
        // "Padding must be non-negative". Clamp both the column height and the top offset.
        val columnTop = ((maxHeight - columnHeight) / 2).coerceAtLeast(0.dp)
        Column(
            Modifier.align(Alignment.TopCenter)
                .padding(top = columnTop)
                .fillMaxWidth()
                .height(columnHeight)
                .onSizeChanged { columnHeightPx = it.height }
                .pointerInput(Unit) {
                    try {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            pick(letterAt(down.position.y))
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                pick(letterAt(change.position.y))
                                change.consume()
                            }
                            activeLetter = null
                        }
                    } finally {
                        activeLetter = null
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            recipientPickerIndexLetters.forEach { letter ->
                val selected = activeLetter == letter
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .semantics { contentDescription = "跳转到 $letter" },
                    contentAlignment = Alignment.Center
                ) {
                    T(
                        letter, 11, selected,
                        if (selected) colors.accentOnSurface else colors.onSurfaceVariant,
                        lines = 1
                    )
                }
            }
        }
        val current = activeLetter
        if (current != null) {
            val position = recipientPickerIndexLetters.indexOf(current).coerceAtLeast(0)
            val bubbleTop = (columnTop + itemHeight * (position + .5f) - 32.dp)
                .coerceIn(0.dp, (maxHeight - 64.dp).coerceAtLeast(0.dp))
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset(x = (-70).dp, y = bubbleTop)
                    .size(64.dp)
                    .shadow(6.dp, CircleShape)
                    .clip(CircleShape)
                    .background(colors.card),
                contentAlignment = Alignment.Center
            ) {
                T(current, 30, true, colors.onSurface, lines = 1)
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
                if (entry.added) T("已添加", 11, c = colors.onSurfaceVariant, lines = 1)
            }
            T(
                entry.address, 13,
                c = colors.onSurfaceVariant.copy(alpha = alpha),
                m = Modifier.padding(top = 2.dp), lines = 1
            )
        }
        Checkbox(checked = checked, enabled = selectable)
    }
}

// Monochrome magnifier glyph (24 viewport, round 1.8 stroke) for the compact picker search field.
private val recipientSearchIcon: ImageVector by lazy {
    ImageVector.Builder("RecipientSearch", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(
                "M10.5 4A6.5 6.5 0 1 0 10.5 17A6.5 6.5 0 1 0 10.5 4Z M15.5 15.5L20 20"
            ).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
}

// One compact rounded field: magnifier on the left, borderless input in the middle and a
// round clear button on the right once something has been typed. State stays hoisted.
@Composable
private fun RecipientPickerSearchBar(
    query: String,
    onQueryChange: (String) -> Unit
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.onSurfaceVariant.copy(alpha = .10f))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                modifier = Modifier.size(18.dp),
                imageVector = recipientSearchIcon,
                contentDescription = null,
                tint = colors.onSurfaceVariant
            )
            BasicTextField(
                value = query,
                onValueChange = { typed -> if (typed.length <= 100) onQueryChange(typed) },
                singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, color = colors.onSurface),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.weight(1f).semantics { contentDescription = "搜索联系人" },
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            T(
                                "搜索姓名 / 邮箱 / 公司 / 备注 / 拼音", 14,
                                c = colors.onSurfaceVariant, lines = 1
                            )
                        }
                        inner()
                    }
                }
            )
            if (query.isNotEmpty()) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape)
                        .background(colors.onSurfaceVariant.copy(alpha = .22f))
                        .semantics { contentDescription = "清空搜索" }
                        .clickable(role = Role.Button) { onQueryChange("") },
                    contentAlignment = Alignment.Center
                ) {
                    T("×", 14, true, colors.onSurfaceVariant, lines = 1)
                }
            }
        }
    }
}
