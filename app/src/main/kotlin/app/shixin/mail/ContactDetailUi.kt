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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.itos.coui.icon.Icon
import com.itos.coui.layout.Divider
import com.itos.coui.theme.CouiTheme
import java.text.SimpleDateFormat
import java.util.Locale

private enum class ContactOverlayScreen { DETAIL, EDIT, PICKER }

@Composable
internal fun ContactOverlay(
    target: MailContact,
    store: ContactStore,
    noticeResolver: NoticeResolver,
    mails: List<Letter>,
    canCreate: Boolean,
    onClose: () -> Unit,
    onWrite: (String) -> Unit,
    onMail: (Letter) -> Unit
) {
    val book = store.book
    val targetAddress = target.address.trim()
    val targetKey = targetAddress.lowercase()
    val context = LocalContext.current
    val toast = remember { ShixinToastState() }

    var activeId by remember(target) { mutableStateOf<String?>(null) }
    var screen by remember(target) {
        mutableStateOf(
            if (targetAddress.isBlank() && canCreate) ContactOverlayScreen.EDIT
            else ContactOverlayScreen.DETAIL
        )
    }
    var editState by remember(target) {
        mutableStateOf(
            if (targetAddress.isBlank() && canCreate) ContactEditState.new() else null
        )
    }
    var localError by remember(target) { mutableStateOf("") }
    var discardConfirm by remember(target) { mutableStateOf(false) }
    var deleteConfirm by remember(target) { mutableStateOf(false) }

    val resolved: SavedContact? = activeId?.let { id -> book.people.firstOrNull { it.id == id } }
        ?: if (targetKey.isNotEmpty()) {
            book.byEmail[targetKey] ?: book.lookup(targetAddress)
        } else null

    val aliases = resolved?.emails?.filter { it.isNotBlank() }
        ?: listOfNotNull(targetAddress.takeIf { it.isNotBlank() })
    val aliasKey = aliases.joinToString("\u0000") { it.trim().lowercase() }
    val related = remember(mails, aliasKey) {
        val wanted = aliasKey.split('\u0000').filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) emptyList()
        else {
            val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
            mails.asSequence()
                .filter { mail ->
                    val key = contactFrom(mail.from)?.key.orEmpty()
                    key.isNotEmpty() && key in wanted
                }
                .sortedByDescending { it.time }
                .distinctBy { it.identity }
                .map { mail -> InboxRow(mail, inboxRowStamp(mail.time, format)) }
                .toList()
        }
    }

    fun clearErrors() {
        localError = ""
        if (store.error != null) store.clearError()
    }

    fun copyEmail(email: String) {
        if (email.isBlank()) return
        val ok = copyContactText(context, email.trim())
        toast.show(if (ok) "已复制到剪贴板" else "复制失败，请手动选择邮箱")
    }

    fun cancelEdit() {
        clearErrors()
        editState = null
        if (targetAddress.isNotBlank() || activeId != null) {
            screen = ContactOverlayScreen.DETAIL
        } else {
            onClose()
        }
    }

    fun startEdit(person: SavedContact?) {
        if (store.saving) return
        if (person == null && !canCreate) {
            localError = contactCreateDeniedMessage(canCreate).orEmpty()
            return
        }
        clearErrors()
        editState = if (person != null) ContactEditState.edit(person)
                    else ContactEditState.new(target.name, targetAddress)
        screen = ContactOverlayScreen.EDIT
    }

    fun handleBack() {
        if (store.saving) return
        when (screen) {
            ContactOverlayScreen.EDIT -> {
                val state = editState
                if (state != null && state.dirty) discardConfirm = true else cancelEdit()
            }
            ContactOverlayScreen.PICKER -> {
                localError = ""
                screen = ContactOverlayScreen.DETAIL
            }
            ContactOverlayScreen.DETAIL -> onClose()
        }
    }

    fun saveEdit() {
        if (!store.ready || store.saving) return
        val state = editState ?: return
        if (!contactSaveAllowed(canCreate, state.originalId == null)) {
            localError = contactCreateDeniedMessage(canCreate).orEmpty()
            return
        }
        val problem = validateContactEdit(book, state)
        if (problem != null) {
            localError = problem
            return
        }
        val newId = state.originalId ?: java.util.UUID.randomUUID().toString()
        val draft = state.buildContact(newId)
        val currentVip = resolved?.takeIf { it.id == draft.id }?.vip
        val person = if (currentVip != null) draft.copy(vip = currentVip) else draft
        localError = ""
        if (store.error != null) store.clearError()
        store.change({ current ->
            val existing = current.people.firstOrNull { it.id == person.id }
            if (existing != null) current.upsert(person.copy(vip = existing.vip))
            else current.upsert(person)
        }) {
            activeId = person.id
            editState = null
            screen = ContactOverlayScreen.DETAIL
            localError = ""
        }
    }

    fun toggleVip() {
        if (!store.ready || store.saving) return
        localError = ""
        if (store.error != null) store.clearError()
        val person = resolved
        if (person != null) {
            store.change({ current ->
                val latest = current.people.firstOrNull { it.id == person.id }
                if (latest == null) current else current.upsert(latest.copy(vip = !latest.vip))
            })
            return
        }
        if (!canCreate) {
            localError = contactCreateDeniedMessage(canCreate).orEmpty()
            return
        }
        if (targetAddress.isBlank()) return
        if (!isValidContactEmail(targetAddress)) {
            localError = "邮箱格式不正确：$targetAddress"
            return
        }
        val candidate = SavedContact(
            id = java.util.UUID.randomUUID().toString(),
            name = target.name.trim().take(100),
            emails = listOf(targetAddress),
            vip = true
        )
        store.change({ current ->
            val existing = current.byEmail[targetKey]
                ?: current.people.firstOrNull { p -> p.emails.any { it.equals(targetAddress, true) } }
            if (existing != null) current.upsert(existing.copy(vip = true))
            else current.upsert(candidate)
        }) {
            activeId = candidate.id
        }
    }

    fun appendTo(existing: SavedContact) {
        if (!store.ready || store.saving) return
        if (!canCreate) {
            localError = contactCreateDeniedMessage(canCreate).orEmpty()
            return
        }
        val address = targetAddress.trim()
        if (address.isEmpty() || !isValidContactEmail(address)) {
            localError = if (address.isEmpty()) "请先填写邮箱地址" else "邮箱格式不正确：$address"
            return
        }
        val lower = address.lowercase()
        val owner = book.byEmail[lower]
            ?: book.people.firstOrNull { p -> p.emails.any { it.equals(address, true) } }
        if (owner != null) {
            if (owner.id == existing.id) {
                activeId = owner.id
                screen = ContactOverlayScreen.DETAIL
                localError = ""
            } else {
                localError = "该邮箱已属于「${owner.label}」"
            }
            return
        }
        localError = ""
        if (store.error != null) store.clearError()
        store.change({ current ->
            val latest = current.people.firstOrNull { it.id == existing.id }
            if (latest == null) current
            else if (latest.emails.any { it.equals(address, true) }) current
            else current.upsert(latest.copy(emails = latest.emails + address))
        }) {
            activeId = existing.id
            screen = ContactOverlayScreen.DETAIL
            localError = ""
        }
    }

    fun deleteResolved(person: SavedContact) {
        if (!store.ready || store.saving) return
        if (store.error != null) store.clearError()
        store.change({ current -> current.remove(person.id) }) {
            activeId = null
            onClose()
        }
    }

    // If the last account disappears while a new draft or picker is open, leave only that
    // new flow. Existing detail/edit views stay open so saved contacts remain accessible.
    val isNewDraft = screen == ContactOverlayScreen.EDIT && editState?.originalId == null
    LaunchedEffect(canCreate, screen, isNewDraft) {
        if (canCreate) return@LaunchedEffect
        if (shouldCloseNewContactDraft(canCreate, isNewDraft)) {
            clearErrors()
            discardConfirm = false
            editState = null
            if (targetAddress.isNotBlank() || activeId != null) {
                screen = ContactOverlayScreen.DETAIL
            } else {
                onClose()
            }
        } else if (screen == ContactOverlayScreen.PICKER) {
            localError = ""
            discardConfirm = false
            screen = ContactOverlayScreen.DETAIL
        } else if (targetAddress.isBlank() && activeId == null) {
            onClose()
        }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = { handleBack() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler { handleBack() }
        Box(
            Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()
        ) {
            when (screen) {
                ContactOverlayScreen.EDIT -> {
                    val state = editState
                    if (state != null) {
                        ContactEditPage(
                            title = if (state.originalId == null) "新建联系人" else "编辑联系人",
                            state = state,
                            enabled = store.ready && !store.saving &&
                                contactSaveAllowed(canCreate, state.originalId == null),
                            ready = store.ready,
                            saving = store.saving,
                            error = localError.ifBlank { store.error.orEmpty() },
                            onBack = { handleBack() },
                            onClearError = { clearErrors() },
                            onRetry = { if (!store.saving && !store.ready) store.retry() },
                            onSave = { saveEdit() }
                        )
                    }
                }
                ContactOverlayScreen.PICKER -> {
                    ContactPickerPage(
                        store = store,
                        localError = localError,
                        onClearLocal = { localError = "" },
                        onBack = {
                            if (!store.saving) {
                                localError = ""
                                screen = ContactOverlayScreen.DETAIL
                            }
                        },
                        onPick = { person -> appendTo(person) }
                    )
                }
                ContactOverlayScreen.DETAIL -> {
                    ContactDetailPage(
                        target = target,
                        person = resolved,
                        store = store,
                        noticeResolver = noticeResolver,
                        related = related,
                        localError = localError,
                        canCreate = canCreate,
                        onClearLocal = { localError = "" },
                        onBack = { handleBack() },
                        onEdit = { startEdit(resolved) },
                        onCreateNew = { startEdit(null) },
                        onAppendExisting = {
                            if (!canCreate) {
                                localError = contactCreateDeniedMessage(canCreate).orEmpty()
                            } else if (store.ready && !store.saving) {
                                localError = ""
                                screen = ContactOverlayScreen.PICKER
                            }
                        },
                        onToggleVip = { toggleVip() },
                        onDelete = { deleteConfirm = true },
                        onWrite = { email ->
                            val value = email.trim()
                            if (value.isNotEmpty()) onWrite(value)
                        },
                        onCopy = { email -> copyEmail(email) },
                        onMail = { letter ->
                            onMail(letter)
                            onClose()
                        }
                    )
                }
            }
            if (discardConfirm) {
                val state = editState
                if (state != null) {
                    Confirm(
                        title = "放弃修改？",
                        description = "未保存的修改将丢失。",
                        button = "放弃",
                        close = { discardConfirm = false }
                    ) {
                        discardConfirm = false
                        cancelEdit()
                    }
                }
            }
            if (deleteConfirm) {
                val person = resolved
                if (person != null) {
                    Confirm(
                        title = "删除联系人？",
                        description = "将删除「${person.label}」的本地联系人信息，不会删除邮件。",
                        button = "删除",
                        close = { deleteConfirm = false }
                    ) {
                        deleteConfirm = false
                        deleteResolved(person)
                    }
                }
            }
            ShixinToastHost(toast, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun ContactStatusBanner(
    store: ContactStore,
    localError: String,
    onClearLocal: () -> Unit
) {
    if (localError.isNotBlank()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Top
        ) {
            T(localError, 13, c = ContactErrorColor, m = Modifier.weight(1f), lines = 4)
            ContactLinkText("关闭", color = colors.onSurfaceVariant, onClick = onClearLocal)
        }
    }
    val error = store.error?.trim().orEmpty()
    if (error.isNotEmpty()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Top
        ) {
            T(error, 13, c = ContactErrorColor, m = Modifier.weight(1f), lines = 4)
            ContactLinkText(
                "关闭",
                enabled = !store.saving,
                color = colors.onSurfaceVariant
            ) { if (!store.saving) store.clearError() }
        }
    }
    if (!store.ready) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            T("正在读取联系人…", 13, c = colors.onSurfaceVariant,
                m = Modifier.weight(1f), lines = 1)
            ContactLinkText("重试", enabled = !store.saving) {
                if (!store.saving) store.retry()
            }
        }
    }
}

private val contactPlusIcon: ImageVector by lazy {
    ImageVector.Builder("ContactActionPlus", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M12 5V19 M5 12H19").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

private val contactExistingIcon: ImageVector by lazy {
    ImageVector.Builder("ContactActionExisting", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(
            "M12 11C14.21 11 16 9.21 16 7C16 4.79 14.21 3 12 3" +
                "C9.79 3 8 4.79 8 7C8 9.21 9.79 11 12 11Z " +
                "M4 20C4 16.69 7.58 14 12 14C16.42 14 20 16.69 20 20"
        ).toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

private val contactChevronRight: ImageVector by lazy {
    ImageVector.Builder("ContactActionChevron", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M9 5L16 12L9 19").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.6f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

// Counter-clockwise restore arrow for "恢复自动识别", same geometry as the folder restore icon.
private val contactRestoreIcon: ImageVector by lazy {
    ImageVector.Builder("ContactNoticeRestore", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M4 12A8 8 0 1 1 6.3 17.7 M4 6V12H10").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

// Full-radius pill tag for the notice type card header (auto green / manual accent).
@Composable
private fun ContactNoticeBadge(text: String, background: Color, foreground: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(background)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        T(text, 13, true, foreground, lines = 1)
    }
}

// Trailing-icon action row of the notice type card; disabled rows dim text and icon to .38f.
@Composable
private fun ContactNoticeAction(
    label: String,
    color: Color,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val alpha = if (enabled) 1f else .38f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        T(
            label, 15, c = color.copy(alpha = alpha),
            m = Modifier.weight(1f), lines = 1
        )
        Icon(
            modifier = Modifier.size(17.dp),
            imageVector = icon,
            contentDescription = null,
            tint = colors.onSurfaceVariant.copy(alpha = alpha)
        )
    }
}

@Composable
private fun ContactActionEntry(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val alpha = if (enabled) 1f else .38f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            modifier = Modifier.size(19.dp),
            imageVector = icon,
            contentDescription = null,
            tint = colors.accentOnSurface.copy(alpha = alpha)
        )
        T(
            label, 15, c = colors.onSurface.copy(alpha = alpha),
            m = Modifier.weight(1f).padding(start = 12.dp), lines = 1
        )
        Icon(
            modifier = Modifier.size(17.dp),
            imageVector = contactChevronRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant.copy(alpha = alpha)
        )
    }
}

@Composable
private fun ContactDetailPage(
    target: MailContact,
    person: SavedContact?,
    store: ContactStore,
    noticeResolver: NoticeResolver,
    related: List<InboxRow>,
    localError: String,
    canCreate: Boolean,
    onClearLocal: () -> Unit,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onCreateNew: () -> Unit,
    onAppendExisting: () -> Unit,
    onToggleVip: () -> Unit,
    onDelete: () -> Unit,
    onWrite: (String) -> Unit,
    onCopy: (String) -> Unit,
    onMail: (Letter) -> Unit
) {
    val aliases = person?.emails?.filter { it.isNotBlank() }
        ?: listOfNotNull(target.address.trim().takeIf { it.isNotBlank() })
    val primaryEmail = aliases.firstOrNull().orEmpty()
    val displayName = (person?.label ?: target.name.trim().ifEmpty { primaryEmail })
        .ifBlank { "联系人" }
    @Suppress("UNUSED_VARIABLE")
    val noticesSnapshot = store.notices
    val primaryNotice = primaryEmail.isNotBlank() && noticeResolver.isNotice(primaryEmail)
    val primaryManual = primaryEmail.isNotBlank() && noticeResolver.manualValue(primaryEmail) != null
    val canSetNotice = isValidContactEmail(primaryEmail)
    val canModify = store.ready && !store.saving
    val canToggleVip = canModify && contactSaveAllowed(canCreate, person == null)
    val dark = CouiTheme.isDark

    fun applyNotice(value: Boolean?) {
        if (!canModify) return
        if (localError.isNotBlank()) onClearLocal()
        if (store.error != null) store.clearError()
        store.setNotice(primaryEmail, value)
    }
    val scroll = rememberScrollState()
    var showAllRelated by remember(related) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StandaloneRoundBack { onBack() }
            T("联系人", 18, true, colors.onSurface, Modifier.weight(1f), lines = 1)
            if (person != null) {
                Box(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = canModify, role = Role.Button, onClick = onEdit)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    T(
                        "编辑", 15, true,
                        if (canModify) colors.accentOnSurface else colors.accentOnSurface.copy(alpha = .38f),
                        lines = 1
                    )
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ContactStatusBanner(store, localError, onClearLocal)
            MailForm {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ContactAvatar(displayName, primaryEmail, sizeDp = 56)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            T(
                                displayName, 20, true, colors.onSurface,
                                m = Modifier.weight(1f, fill = false), lines = 2
                            )
                            if (primaryNotice) {
                                Box(
                                    Modifier.clip(RoundedCornerShape(6.dp))
                                        .background(colors.onSurfaceVariant.copy(alpha = .12f))
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    T("通知", 11, true, colors.onSurfaceVariant, lines = 1)
                                }
                            }
                        }
                        if (primaryEmail.isNotBlank()) {
                            T(primaryEmail, 14, c = colors.onSurfaceVariant,
                                m = Modifier.padding(top = 2.dp), lines = 2)
                        }
                        val company = person?.company?.trim().orEmpty()
                        if (company.isNotEmpty()) {
                            T(company, 13, c = colors.onSurfaceVariant,
                                m = Modifier.padding(top = 2.dp), lines = 1)
                        }
                        if (person == null) {
                            T("尚未保存为联系人", 12, c = colors.accentOnSurface,
                                m = Modifier.padding(top = 3.dp), lines = 1)
                        }
                    }
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(50))
                            .background(
                                if (person?.vip == true) ContactGoldColor.copy(alpha = .14f)
                                else Color.Transparent
                            )
                            .semantics {
                                contentDescription = if (person?.vip == true) "取消 VIP" else "设为 VIP"
                            }
                            .clickable(enabled = canToggleVip, role = Role.Button, onClick = onToggleVip),
                        contentAlignment = Alignment.Center
                    ) {
                        VipCrown(filled = person?.vip == true, modifier = Modifier.size(22.dp))
                    }
                }
            }
            if (person == null && canCreate) {
                MailForm {
                    ContactActionEntry(
                        icon = contactPlusIcon,
                        label = "新建联系人",
                        enabled = canModify,
                        onClick = { if (canModify) onCreateNew() }
                    )
                    if (store.book.people.isNotEmpty()) {
                        Divider(startIndent = 16.dp, endIndent = 16.dp)
                        ContactActionEntry(
                            icon = contactExistingIcon,
                            label = "追加到已有",
                            enabled = canModify,
                            onClick = { if (canModify) onAppendExisting() }
                        )
                    }
                }
            }
            if (person != null) {
                val current = person
                val info = buildList {
                    if (current.company.isNotBlank()) add("公司" to current.company)
                    if (current.phone.isNotBlank()) add("电话" to current.phone)
                    if (current.note.isNotBlank()) add("备注" to current.note)
                }
                if (info.isNotEmpty()) {
                    MailForm("详细信息") {
                        info.forEachIndexed { index, (label, value) ->
                            if (index > 0) Divider(startIndent = 16.dp, endIndent = 16.dp)
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                T(label, 13, c = colors.onSurfaceVariant,
                                    m = Modifier.width(60.dp), lines = 1)
                                T(value, 15, c = colors.onSurface,
                                    m = Modifier.weight(1f),
                                    lines = if (label == "备注") 8 else 2)
                            }
                        }
                    }
                }
            }
            MailForm(
                "邮箱",
                footer = if (aliases.size > 1) "第一个邮箱为默认地址" else null
            ) {
                if (aliases.isEmpty()) {
                    T("未填写邮箱地址", 13, c = colors.onSurfaceVariant,
                        m = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), lines = 1)
                } else {
                    aliases.forEachIndexed { index, email ->
                        if (index > 0) Divider(startIndent = 16.dp, endIndent = 16.dp)
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                                T(email, 15, c = colors.onSurface, lines = 2)
                                if (index == 0) {
                                    Box(
                                        Modifier.padding(top = 3.dp)
                                            .background(
                                                colors.accentOnSurface.copy(alpha = .12f),
                                                RoundedCornerShape(7.dp)
                                            )
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        T("默认", 11, true, colors.accentOnSurface, lines = 1)
                                    }
                                }
                            }
                            if (!noticeResolver.isNotice(email)) {
                                ContactIconButton(
                                    ContactEnvelopeIcon, "写信给 $email"
                                ) { onWrite(email) }
                            }
                            ContactIconButton(
                                ContactCopyIcon, "复制 $email"
                            ) { onCopy(email) }
                        }
                    }
                }
            }
            if (canSetNotice) {
                MailForm("发件类型") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        T(
                            if (primaryNotice) "通知号" else "普通发件人",
                            20, true, colors.onSurface,
                            m = Modifier.weight(1f), lines = 1
                        )
                        if (primaryManual) {
                            ContactNoticeBadge(
                                text = "手动设置",
                                background = colors.accentOnSurface.copy(alpha = .12f),
                                foreground = colors.accentOnSurface
                            )
                        } else {
                            ContactNoticeBadge(
                                text = "自动识别",
                                background = if (dark) Color(0xFF1D3A2A) else Color(0xFFE8F5EC),
                                foreground = if (dark) Color(0xFFBFE6CB) else Color(0xFF1E6B3A)
                            )
                        }
                    }
                    Divider(startIndent = 16.dp, endIndent = 16.dp)
                    if (primaryNotice) {
                        ContactNoticeAction(
                            label = "设为普通地址",
                            color = colors.accentOnSurface,
                            icon = contactChevronRight,
                            enabled = canModify,
                            onClick = { if (canModify) applyNotice(false) }
                        )
                    } else {
                        ContactNoticeAction(
                            label = "设为通知号",
                            color = colors.accentOnSurface,
                            icon = contactChevronRight,
                            enabled = canModify,
                            onClick = { if (canModify) applyNotice(true) }
                        )
                    }
                    if (primaryManual) {
                        Divider(startIndent = 16.dp, endIndent = 16.dp)
                        ContactNoticeAction(
                            label = "恢复自动识别",
                            color = colors.onSurfaceVariant,
                            icon = contactRestoreIcon,
                            enabled = canModify,
                            onClick = { if (canModify) applyNotice(null) }
                        )
                    }
                }
            }
            MailForm(
                "本地邮件",
                footer = if (related.isNotEmpty()) "来自本地收件箱，共 ${related.size} 封" else null
            ) {
                if (related.isEmpty()) {
                    T("本地收件箱暂无与这些邮箱相关的邮件", 13, c = colors.onSurfaceVariant,
                        m = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), lines = 2)
                } else {
                    val visible = if (showAllRelated) related else related.take(3)
                    visible.forEachIndexed { index, row ->
                        if (index > 0) Divider(startIndent = 16.dp, endIndent = 16.dp)
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { onMail(row.mail) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                T(row.subject, 15, row.mail.unread, colors.onSurface, lines = 1)
                                T(
                                    "${row.sender} · ${stamp(row.mail.time)}",
                                    12,
                                    c = colors.onSurfaceVariant,
                                    m = Modifier.padding(top = 2.dp),
                                    lines = 1
                                )
                            }
                        }
                    }
                    if (related.size > 3) {
                        Divider(startIndent = 16.dp, endIndent = 16.dp)
                        Box(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { showAllRelated = !showAllRelated }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            T(
                                if (showAllRelated) "收起" else "展开查看更多（共 ${related.size} 封）",
                                14, true, colors.accentOnSurface, lines = 1
                            )
                        }
                    }
                }
            }
            if (person != null) {
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                            .clickable(enabled = canModify, role = Role.Button, onClick = onDelete)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        T(
                            "删除联系人", 15, true,
                            if (canModify) ContactDeleteColor else ContactDeleteColor.copy(alpha = .38f),
                            lines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactPickerPage(
    store: ContactStore,
    localError: String,
    onClearLocal: () -> Unit,
    onBack: () -> Unit,
    onPick: (SavedContact) -> Unit
) {
    val people = remember(store.book.people) {
        store.book.people.sortedBy { it.label.lowercase() }
    }
    val canPick = store.ready && !store.saving
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StandaloneRoundBack { onBack() }
            T("追加到已有联系人", 18, true, colors.onSurface, Modifier.weight(1f), lines = 1)
        }
        ContactStatusBanner(store, localError, onClearLocal)
        if (store.ready && people.isEmpty()) {
            T(
                "还没有已保存的联系人，请先新建联系人。", 14,
                c = colors.onSurfaceVariant,
                m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                lines = 3
            )
        } else if (store.ready) {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    people,
                    key = { _, person -> person.id },
                    contentType = { _, _ -> "picker" }
                ) { _, person ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                            .background(colors.card)
                            .clickable(enabled = canPick, role = Role.Button) {
                                if (canPick) onPick(person)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ContactAvatar(
                            person.label,
                            person.emails.firstOrNull().orEmpty(),
                            sizeDp = 40
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            T(
                                person.label.ifBlank { "未命名联系人" }, 16, true,
                                colors.onSurface, lines = 1
                            )
                            val summary = person.emails.firstOrNull().orEmpty()
                            if (summary.isNotBlank()) {
                                T(
                                    summary, 13, c = colors.onSurfaceVariant,
                                    m = Modifier.padding(top = 2.dp), lines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
