package app.shixin.mail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.Divider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal class ContactEditState(
    val originalId: String?,
    val originalVip: Boolean,
    initialName: String,
    initialEmails: List<String>,
    initialCompany: String,
    initialNote: String,
    initialPhone: String
) {
    private val baseName = initialName
    private val baseEmails = initialEmails.ifEmpty { listOf("") }.toList()
    private val baseCompany = initialCompany
    private val baseNote = initialNote
    private val basePhone = initialPhone

    var name by mutableStateOf(initialName)
    var company by mutableStateOf(initialCompany)
    var note by mutableStateOf(initialNote)
    var phone by mutableStateOf(initialPhone)

    private var emailDrafts by mutableStateOf(contactEmailDrafts(baseEmails))

    // Kept as a mutable property for callers of the original ContactEditState API.
    var emails: List<String>
        get() = emailDrafts.values
        set(value) { emailDrafts = emailDrafts.replaceValues(value) }

    val emailRows: List<ContactEmailDraft> get() = emailDrafts.items
    val defaultEmailIndex: Int get() = emailDrafts.defaultIndex

    val dirty: Boolean
        get() = name != baseName || emails != baseEmails || company != baseCompany ||
            note != baseNote || phone != basePhone

    fun setEmail(index: Int, value: String) {
        emailDrafts = emailDrafts.update(index, value)
    }

    fun setEmailRow(id: Long, value: String) {
        emailDrafts = emailDrafts.updateById(id, value)
    }

    fun addEmail() {
        emailDrafts = emailDrafts.add()
    }

    fun removeEmail(index: Int) {
        emailDrafts = emailDrafts.remove(index)
    }

    fun removeEmailRow(id: Long) {
        emailDrafts = emailDrafts.removeById(id)
    }

    fun makeDefault(index: Int) {
        emailDrafts = emailDrafts.makeDefault(index)
    }

    fun makeDefaultRow(id: Long) {
        emailDrafts = emailDrafts.makeDefaultById(id)
    }

    companion object {
        fun new(name: String = "", email: String = ""): ContactEditState = ContactEditState(
            originalId = null,
            originalVip = false,
            initialName = name.take(100),
            initialEmails = if (email.isBlank()) listOf("") else listOf(email),
            initialCompany = "",
            initialNote = "",
            initialPhone = ""
        )

        fun edit(person: SavedContact): ContactEditState = ContactEditState(
            originalId = person.id,
            originalVip = person.vip,
            initialName = person.name,
            initialEmails = person.emails.ifEmpty { listOf("") },
            initialCompany = person.company,
            initialNote = person.note,
            initialPhone = person.phone
        )
    }
}

private val contactEmailPattern = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
private val contactUnsafeControl = Regex("[\\p{Cc}]")

internal fun isValidContactEmail(value: String): Boolean {
    val trimmed = value.trim()
    return trimmed.isNotEmpty() && trimmed.length <= 254 &&
        !contactUnsafeControl.containsMatchIn(trimmed) &&
        contactEmailPattern.matches(trimmed)
}

internal fun validateContactEdit(book: ContactBook, state: ContactEditState): String? {
    val addresses = contactEmailAddressesForSave(state.emails)
    if (addresses.isEmpty()) return "请至少填写一个邮箱地址"
    if (addresses.size > CONTACT_EMAIL_LIMIT) return "邮箱数量不能超过 $CONTACT_EMAIL_LIMIT 个"
    val seen = HashSet<String>()
    for (address in addresses) {
        if (!isValidContactEmail(address)) return "邮箱格式不正确：$address"
        val lower = address.lowercase()
        if (!seen.add(lower)) return "邮箱重复：$address"
        val owner = book.byEmail[lower]
            ?: book.people.firstOrNull { person -> person.emails.any { it.equals(address, true) } }
        if (owner != null && owner.id != state.originalId) return "该邮箱已属于「${owner.label}」"
    }
    return null
}

internal fun ContactEditState.buildContact(newId: String): SavedContact = SavedContact(
    id = originalId ?: newId,
    name = name.trim(),
    emails = contactEmailAddressesForSave(emails),
    company = company.trim(),
    note = note.trim(),
    phone = phone.trim(),
    vip = originalVip
)

private val ContactCompactFieldMinHeight = 64.dp
private val ContactNoteMinHeight = 72.dp
private val ContactSaveMinHeight = 52.dp

private suspend fun BringIntoViewRequester.bringIntoViewSafely() {
    try {
        bringIntoView()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // The field can leave composition while the IME is still settling.
    }
}

@Composable
private fun CompactInput(
    value: String,
    enabled: Boolean,
    limit: Int,
    label: String,
    keyboardType: KeyboardType,
    singleLine: Boolean,
    minLines: Int,
    maxLines: Int,
    lineHeightSp: Int,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        // Let focus/IME insets settle, then reveal the field with bounded scroll.
        delay(140)
        requester.bringIntoViewSafely()
        delay(260)
        requester.bringIntoViewSafely()
    }
    val textColor = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .6f)
    BasicTextField(
        value = value,
        onValueChange = { next ->
            if (next.length <= limit || next.length < value.length) onChange(next)
        },
        enabled = enabled,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        maxLines = if (singleLine) 1 else maxLines,
        textStyle = TextStyle(fontSize = 16.sp, lineHeight = lineHeightSp.sp, color = textColor),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrectEnabled = false),
        cursorBrush = SolidColor(colors.accentOnSurface),
        modifier = modifier
            .fillMaxWidth()
            .then(if (singleLine) Modifier.heightIn(min = 32.dp) else Modifier)
            .bringIntoViewRequester(requester)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = label },
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
            ) {
                innerTextField()
            }
        }
    )
}

@Composable
private fun CompactField(
    label: String,
    value: String,
    enabled: Boolean,
    limit: Int,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 1,
    showLabel: Boolean = true,
    verticalPadding: Dp = 8.dp,
    lineHeightSp: Int = 23,
    onChange: (String) -> Unit
) {
    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (showLabel) {
            T(
                label,
                13,
                c = if (enabled) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = .6f),
                lines = 1
            )
        }
        CompactInput(
            value = value,
            enabled = enabled,
            limit = limit,
            label = label,
            keyboardType = keyboardType,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            lineHeightSp = lineHeightSp,
            modifier = Modifier.fillMaxWidth(),
            onChange = onChange
        )
    }
}

@Composable
private fun CompactEmailRow(
    index: Int,
    value: String,
    isDefault: Boolean,
    editable: Boolean,
    count: Int,
    onChange: (String) -> Unit,
    onMakeDefault: () -> Unit,
    onRemove: () -> Unit
) {
    val label = if (isDefault) "默认邮箱" else "邮箱 ${index + 1}"
    val canPromote = value.isNotBlank() && !isDefault
    val canRemove = count > 1
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            T(
                label,
                13,
                c = colors.onSurfaceVariant,
                m = Modifier.weight(1f),
                lines = 1
            )
            if (canPromote) {
                ContactLinkText(
                    "设为默认",
                    enabled = editable,
                    color = colors.accentOnSurface,
                    modifier = Modifier.heightIn(min = 44.dp),
                    onClick = { if (editable) onMakeDefault() }
                )
            }
            if (canRemove) {
                ContactLinkText(
                    "删除",
                    enabled = editable,
                    color = ContactDeleteColor,
                    modifier = Modifier.heightIn(min = 44.dp),
                    onClick = { if (editable) onRemove() }
                )
            }
        }
        CompactInput(
            value = value,
            enabled = editable,
            limit = 254,
            label = label,
            keyboardType = KeyboardType.Email,
            singleLine = true,
            minLines = 1,
            maxLines = 1,
            lineHeightSp = 23,
            modifier = Modifier.fillMaxWidth(),
            onChange = onChange
        )
    }
}

@Composable
internal fun ContactEditPage(
    title: String,
    state: ContactEditState,
    enabled: Boolean,
    ready: Boolean,
    saving: Boolean,
    error: String,
    onBack: () -> Unit,
    onClearError: () -> Unit,
    onRetry: () -> Unit,
    onSave: () -> Unit
) {
    val editable = enabled && ready && !saving
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StandaloneRoundBack { if (!saving) onBack() }
            T(title, 18, true, colors.onSurface, Modifier.weight(1f), lines = 1)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(bottom = 20.dp)
        ) {
            if (error.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    T(error, 13, c = ContactErrorColor, m = Modifier.weight(1f), lines = 4)
                    ContactLinkText(
                        "关闭",
                        enabled = !saving,
                        color = colors.onSurfaceVariant,
                        onClick = onClearError
                    )
                }
            }
            if (!ready) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    T("正在读取联系人…", 13, c = colors.onSurfaceVariant,
                        m = Modifier.weight(1f), lines = 1)
                    ContactLinkText("重试", enabled = !saving, onClick = onRetry)
                }
            } else if (saving) {
                T("正在保存…", 13, c = colors.onSurfaceVariant,
                    m = Modifier.padding(horizontal = 24.dp, vertical = 4.dp), lines = 1)
            }
            MailForm("基本信息") {
                CompactField(
                    label = "姓名",
                    value = state.name,
                    enabled = editable,
                    limit = 100,
                    modifier = Modifier.fillMaxWidth().heightIn(min = ContactCompactFieldMinHeight)
                ) {
                    onClearError(); state.name = it
                }
                Divider(startIndent = 16.dp, endIndent = 16.dp)
                CompactField(
                    label = "公司",
                    value = state.company,
                    enabled = editable,
                    limit = 100,
                    modifier = Modifier.fillMaxWidth().heightIn(min = ContactCompactFieldMinHeight)
                ) {
                    onClearError(); state.company = it
                }
                Divider(startIndent = 16.dp, endIndent = 16.dp)
                CompactField(
                    label = "电话",
                    value = state.phone,
                    enabled = editable,
                    limit = 40,
                    modifier = Modifier.fillMaxWidth().heightIn(min = ContactCompactFieldMinHeight),
                    keyboardType = KeyboardType.Phone
                ) {
                    onClearError(); state.phone = it
                }
            }
            MailForm("邮箱", footer = "首个非空邮箱为默认写信地址，点击「设为默认」可调整。") {
                val rows = state.emailRows
                val defaultIndex = state.defaultEmailIndex
                rows.forEachIndexed { index, row ->
                    if (index > 0) Divider(startIndent = 16.dp, endIndent = 16.dp)
                    key(row.id) {
                        CompactEmailRow(
                            index = index,
                            value = row.value,
                            isDefault = index == defaultIndex,
                            editable = editable,
                            count = rows.size,
                            onChange = { next ->
                                onClearError(); state.setEmailRow(row.id, next)
                            },
                            onMakeDefault = {
                                onClearError(); state.makeDefaultRow(row.id)
                            },
                            onRemove = {
                                onClearError(); state.removeEmailRow(row.id)
                            }
                        )
                    }
                }
                Divider(startIndent = 16.dp, endIndent = 16.dp)
                val canAdd = editable && rows.size < CONTACT_EMAIL_LIMIT
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = canAdd, role = Role.Button) {
                            if (canAdd) { onClearError(); state.addEmail() }
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    T(
                        "＋ 添加邮箱",
                        15,
                        true,
                        if (canAdd) colors.accentOnSurface else colors.accentOnSurface.copy(alpha = .38f),
                        lines = 1
                    )
                }
            }
            MailForm("备注") {
                CompactField(
                    label = "备注",
                    value = state.note,
                    enabled = editable,
                    limit = 1000,
                    modifier = Modifier.fillMaxWidth().heightIn(min = ContactNoteMinHeight),
                    singleLine = false,
                    minLines = 3,
                    maxLines = 8,
                    showLabel = false,
                    verticalPadding = 6.dp,
                    lineHeightSp = 21
                ) {
                    onClearError(); state.note = it
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Action(
                if (saving) "正在保存…" else "保存",
                editable,
                primary = true,
                modifier = Modifier.fillMaxWidth().heightIn(min = ContactSaveMinHeight)
            ) { if (editable) onSave() }
        }
    }
}
