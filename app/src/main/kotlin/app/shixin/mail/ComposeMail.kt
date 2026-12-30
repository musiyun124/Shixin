package app.shixin.mail

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icon.Icon
import com.itos.coui.layout.Item
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable internal fun DraftList(vault:LocalVault,accounts:List<Account>,enabled:Boolean,query:String="",edit:(EditDraft)->Unit) {
    var drafts by remember { mutableStateOf(emptyList<EditDraft>()) }
    var remove by remember { mutableStateOf<EditDraft?>(null) }
    var error by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    LaunchedEffect(accounts){
        try { drafts=withContext(Dispatchers.IO){accounts.flatMap { vault.drafts(it) }} }
        catch(e:Exception){error="部分草稿暂时无法读取，请勿清除数据"}
    }
    val matches=remember(drafts,query){
        val q=query.trim()
        if(q.isEmpty())drafts else drafts.filter{item->
            with(item.draft){ listOf(to,cc,bcc,subject,body).any{it.contains(q,true)} }
        }
    }
    T("本地草稿 · ${matches.size}",16,true)
    if(error.isNotBlank())T(error,14,lines=3)
    matches.forEach { item ->
        val d=item.draft
        Item(onClick = { edit(item) }, enabled = enabled,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
            summary = {
                Text(text = "${item.account.address} → ${d.to.ifBlank { "未填收件人" }}",
                    kind = CouiTextKind.ItemSummary, color = colors.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if(d.uncertain) T("上次发送结果待核对，请先查看已发送邮件",13,lines=3)
            }) {
            Text(text = d.subject.ifBlank { "（无主题）" }, kind = CouiTextKind.ItemTitle,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row { Action("继续编辑",enabled){edit(item)};Action("删除草稿",enabled){remove=item} }
    }
    remove?.let { item -> Confirm("删除本地草稿？",item.draft.subject.ifBlank { "（无主题）" },"删除",{remove=null}){
        remove=null; scope.launch {
            try { withContext(Dispatchers.IO){vault.dropDraft(item.account,item.draft)};drafts=drafts-item }
            catch(e:Exception){error="未能删除草稿"}
        }
    } }
}

// The snapshot includes all editable fields/attachments plus the precise account incarnation.
// Owner alone is insufficient after re-authorizing or replacing an account in the same slot.
internal fun aiEditorSnapshotMatches(
    expectedDraft: Draft?,
    currentDraft: Draft,
    expectedAccount: Account?,
    currentAccount: Account?
): Boolean = expectedDraft != null && expectedDraft == currentDraft && !currentDraft.uncertain &&
    expectedAccount != null && currentAccount != null &&
    expectedAccount.owner == currentAccount.owner &&
    expectedAccount.generation == currentAccount.generation &&
    expectedAccount.oauth == currentAccount.oauth

private data class AiBodyFocusRequest(val draft: Draft, val account: Account)

@Composable
private fun AiReplyToggle(title: String, expanded: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "AI reply arrow")
    val tint = if (enabled) colors.onSurfaceVariant else colors.onSurface.copy(alpha = .38f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(11.dp))
            .couiButtonFeedback(CouiTheme.isDark, source, enabled)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onToggle
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        T(title, 15, false, tint, m = Modifier.weight(1f), lines = 1)
        Spacer(Modifier.width(8.dp))
        Icon(
            Modifier.size(16.dp).graphicsLayer { rotationZ = rotation },
            detailChevron,
            contentDescription = null,
            tint = tint
        )
    }
}

private data class PendingAuthorization(val attemptId: Int, val account: Account, val draft: Draft)
private data class StoredDraftBackup(val draft: Draft, val files: List<MailFile>)
private class SenderChangedException : Exception()
private class DraftReadException : Exception()

private val senderArrow: ImageVector by lazy {
    ImageVector.Builder("SenderArrow", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M6 9L12 15L18 9Z").toNodes(),
        fill = SolidColor(Color.Black)
    ).build()
}

@Composable
private fun SenderAccountMenu(
    accounts: List<Account>,
    current: Account,
    enabled: Boolean,
    onChoose: (Account) -> Unit
) {
    val label = composeSenderName(current)
    if (accounts.size < 2) {
        // Single mailbox: show the configured name without a switch arrow.
        Box(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            T(label, 15, true, colors.onSurface, m = Modifier.widthIn(max = 220.dp), lines = 1)
        }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val source = remember { MutableInteractionSource() }
    val anchor = rememberCouiMenuAnchor()
    val tint = if (expanded) colors.accentOnSurface else colors.onSurfaceVariant
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "Sender account arrow")
    val items = remember(accounts, current.slot) {
        accounts.map { account ->
            CouiMenuItem(
                account.slot,
                composeSenderName(account),
                selected = account.slot == current.slot
            )
        }
    }
    Box(Modifier.couiMenuAnchor(anchor)) {
        Box(
            Modifier.heightIn(min = 40.dp)
                .semantics {
                    contentDescription = "切换发件账户，当前$label"
                    stateDescription = if (expanded) "已展开" else "已收起"
                }
                .clickable(
                    enabled = enabled,
                    interactionSource = source,
                    indication = null,
                    role = Role.Button
                ) { if (enabled) anchor.open { expanded = true } },
            contentAlignment = Alignment.Center
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(11.dp))
                    .couiButtonFeedback(CouiTheme.isDark, source, true, hoverLocked = expanded)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                T(label, 15, true, tint, m = Modifier.widthIn(max = 150.dp), lines = 1)
                Spacer(Modifier.width(3.dp))
                Icon(
                    Modifier.size(14.dp).graphicsLayer { rotationZ = rotation },
                    senderArrow,
                    contentDescription = null,
                    tint = tint
                )
            }
        }
        Menu(
            expanded = enabled && expanded,
            anchor = anchor,
            onDismissRequest = { expanded = false },
            items = items,
            offset = DpOffset(0.dp, 4.dp),
            showSelectionCheckmark = true,
            onItemClick = { item ->
                expanded = false
                val chosen = accounts.firstOrNull { it.slot == item.value }
                if (chosen != null) onChoose(chosen)
            }
        )
    }
}

private val composeCloseIcon: ImageVector by lazy {
    ImageVector.Builder("ComposeClose", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M6.5 6.5L17.5 17.5 M17.5 6.5L6.5 17.5").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

@Composable
private fun ComposeCloseButton(enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(colors.card)
            .couiButtonFeedback(CouiTheme.isDark, source, enabled)
            .semantics { contentDescription = "关闭" }
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Modifier.size(20.dp),
            imageVector = composeCloseIcon,
            contentDescription = null,
            tint = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .38f)
        )
    }
}

// Flat send pill: lower height and a small corner radius so it does not read as a circle.
@Composable
private fun ComposeSendButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(11.dp)
    val bg = if (enabled) colors.accentOnSurface else colors.onSurface.copy(alpha = .10f)
    val fg = if (enabled) colors.onAccent else colors.onSurface.copy(alpha = .38f)
    Box(
        Modifier.height(34.dp).widthIn(min = 58.dp).clip(shape).background(bg)
            .semantics { contentDescription = label }
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        T(label, 14, true, fg, lines = 1)
    }
}

@Composable
private fun ComposeTextButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.height(44.dp).widthIn(min = 58.dp).clip(RoundedCornerShape(10.dp))
            .semantics { contentDescription = label }
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        T(
            label,
            16,
            true,
            if (enabled) colors.accentOnSurface else colors.onSurface.copy(alpha = .38f),
            lines = 1
        )
    }
}

@Composable
private fun SaveDraftDialog(
    onDismiss: () -> Unit,
    onDiscard: () -> Unit,
    onSave: () -> Unit
) {
    val dark = CouiTheme.isDark
    Dialog(
        onDismissRequest = onDismiss,
        title = "要保存草稿吗？",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        neutralAction = CouiDialogAction(text = "不保存", onClick = onDiscard),
        confirmAction = CouiDialogAction(text = "保存", onClick = onSave),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss)
    )
}

internal class MailEditorCloseHandle(
    val requestClose: () -> Unit,
    val canInteract: () -> Boolean,
    val canDismissSheet: () -> Boolean
)

@Composable internal fun MailEditor(
    activity: Activity,
    start: EditDraft,
    stores: Accounts,
    vault: LocalVault,
    book: ContactBook,
    accounts: List<Account>,
    embedded: Boolean = false,
    aiSource: Letter? = null,
    embeddedTitle: String? = null,
    onEmbeddedCloseHandle: ((MailEditorCloseHandle?) -> Unit)? = null,
    exit: (String) -> Unit
) {
    var sender by remember { mutableStateOf(start.account) }
    val current = accounts.composeAccount(sender)
    val acc = current ?: sender
    val latestAccounts = remember { AtomicReference<List<Account>>(accounts) }
    SideEffect { latestAccounts.set(accounts) }
    val attempt = remember { AtomicInteger(0) }
    val exited = remember { AtomicBoolean(false) }
    val exitState = rememberUpdatedState(exit)
    fun finish(warning: String) {
        if (exited.compareAndSet(false, true)) exitState.value(warning)
    }
    fun accountStillValid(account: Account): Boolean =
        latestAccounts.get().composeAccount(account) != null

    var d by remember { mutableStateOf(start.draft) }
    var sending by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<Draft?>(null) }
    var awaiting by remember { mutableStateOf<PendingAuthorization?>(null) }
    var message by remember { mutableStateOf("") }
    var translating by remember { mutableStateOf(false) }
    val aiReplyVisible = remember { mutableStateOf(false) }
    var aiDraftSnapshot by remember { mutableStateOf<Draft?>(null) }
    var aiAccountSnapshot by remember { mutableStateOf<Account?>(null) }
    var aiInsertPending by remember { mutableStateOf<String?>(null) }
    var aiBodyFocusRequest by remember { mutableStateOf<AiBodyFocusRequest?>(null) }
    var askSaveDraft by remember { mutableStateOf(false) }
    val baseline = remember { readerDraftBaseline(start.draft) }
    var storedFiles by remember { mutableStateOf(start.draft.files) }
    var pendingFiles by remember { mutableStateOf(emptyList<MailFile>()) }
    var stored by remember { mutableStateOf(false) }

    LaunchedEffect(start.account.owner) {
        val exists = withContext(Dispatchers.IO) {
            try {
                vault.read(start.account.owner, LocalVault.DRAFT, start.draft.id) != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        if (sender.owner == start.account.owner && attempt.get() == 0) {
            if (exists != null) stored = exists
            else if (message.isEmpty()) message = "本地草稿状态暂时无法读取，切换账户前请重试"
        }
    }

    // A removed or re-authorized account can never keep editing/sending with the
    // stale owner: cancel in-flight work and return to the previous page with an error.
    LaunchedEffect(current == null) {
        if (current == null) {
            attempt.incrementAndGet()
            sending = false
            translating = false
            switching = false
            review = null
            awaiting = null
            finish("发件账号已变化或已移除，请返回后重试")
        }
    }

    val scope = rememberCoroutineScope()
    val lock = remember { Mutex() }
    val auth = remember { Identity.getAuthorizationClient(activity) }

    fun changeFiles(uris: List<android.net.Uri> = emptyList(), remove: FileSpec? = null) {
        if (sending || switching || translating || review != null || current == null ||
            (remove == null && uris.isEmpty())
        ) return
        val before = d
        val account = acc
        val attemptId = attempt.get()
        sending = true
        message = ""
        scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    importFiles(activity.contentResolver, before.files, uris)
                }
                if (attempt.get() != attemptId || !accountStillValid(account)) return@launch
                val next = before.copy(
                    files = before.files.filterNot { it.id == remove?.id } + imported.map { it.spec }
                )
                pendingFiles = pendingFiles + imported
                d = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileLimit) {
                if (attempt.get() == attemptId) {
                    message = "每封信最多 10 个附件，合计不超过 8 MiB。本次未添加。"
                }
            } catch (e: Exception) {
                if (attempt.get() == attemptId) {
                    message = "附件未更新，请检查文件是否可读、存储空间是否充足。"
                }
            } finally {
                if (attempt.get() == attemptId) sending = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        changeFiles(uris.distinct())
    }

    suspend fun persist(attemptId: Int, account: Account, snapshot: Draft) {
        lock.withLock {
            if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
            val beforeFiles = storedFiles
            val beforePending = pendingFiles
            withContext(Dispatchers.IO) {
                if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
                vault.commitDraft(account, beforeFiles, snapshot, beforePending)
            }
            if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
            storedFiles = snapshot.files
            pendingFiles = emptyList()
            stored = !snapshot.blank
        }
    }

    fun saveAndLeave() {
        if (sending || switching) return
        if (current == null) {
            finish("发件账号已变化或已移除，未保存草稿")
            return
        }
        if (d.blank) {
            finish("")
            return
        }
        val account = acc
        val attemptId = attempt.get()
        val snapshot = d
        sending = true
        scope.launch {
            try {
                persist(attemptId, account, snapshot)
                if (attempt.get() == attemptId) finish("")
            } catch (e: CancellationException) {
                throw e
            } catch (e: SenderChangedException) {
                if (attempt.get() == attemptId) {
                    sending = false
                    finish("发件账号已变化或已移除，未保存草稿")
                }
            } catch (e: Exception) {
                if (attempt.get() == attemptId) {
                    message = "草稿保存失败，内容仍在编辑器内"
                    sending = false
                }
            }
        }
    }

    fun leaveWithoutSaving() {
        if (sending || switching) return
        finish("")
    }

    fun requestClose() {
        if (aiReplyVisible.value) { aiReplyVisible.value = false; aiInsertPending = null; return }
        if (aiInsertPending != null) { aiInsertPending = null; return }
        if (sending || switching) return
        if (current == null) {
            finish("发件账号已变化或已移除，未保存草稿")
            return
        }
        val dirty = if (embedded) readerDraftDirty(baseline, d) else !d.blank
        if (!dirty) {
            finish("")
            return
        }
        askSaveDraft = true
    }

    fun onEditorBack() {
        if (askSaveDraft) {
            askSaveDraft = false
        } else if (!sending && !switching) {
            if (current == null) finish("发件账号已变化或已移除，未保存草稿")
            else if (translating) translating = false
            else requestClose()
        }
    }
    // The handle is remembered once, so it must call the latest closure (fresh current/state).
    val onEditorBackState = rememberUpdatedState<() -> Unit>({ onEditorBack() })
    if (embedded && onEmbeddedCloseHandle != null) {
        val handle = remember {
            MailEditorCloseHandle(
                requestClose = { onEditorBackState.value() },
                canInteract = { !sending && !switching && !translating && !aiReplyVisible.value && aiInsertPending == null && review == null && awaiting == null },
                canDismissSheet = { !sending && !switching && review == null && !askSaveDraft && awaiting == null }
            )
        }
        SideEffect { onEmbeddedCloseHandle(handle) }
        DisposableEffect(Unit) {
            onDispose { onEmbeddedCloseHandle(null) }
        }
    }

    fun cancelAuth(attemptId: Int) {
        if (attempt.get() != attemptId) return
        awaiting = null
        sending = false
        message = "未获得 Gmail 授权，邮件未发送，草稿已保留"
    }

    fun deliver(attemptId: Int, account: Account, snapshot: Draft, token: String?) {
        if (attempt.get() != attemptId) return
        if (!sending || (account.oauth && token.isNullOrBlank())) {
            cancelAuth(attemptId)
            return
        }
        awaiting = null
        scope.launch {
            var accepted = false
            try {
                if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
                lock.withLock {
                    withContext(Dispatchers.IO) {
                        if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
                        val info = stores.db(account.slot).info()
                        check(info.getString("user") == account.address && info.optBoolean("oauth") == account.oauth)
                        val attachments = try {
                            vault.loadDraftFiles(account, snapshot)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            throw FileUnavailable()
                        }
                        ensureActive()
                        if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
                        vault.storeDraft(account, snapshot.copy(uncertain = true))
                        ensureActive()
                        if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
                        if (account.oauth) sendGoogle(account, requireNotNull(token), snapshot, attachments)
                        else smtpSend(account.address, info.getString("key"), snapshot, attachments)
                        accepted = true
                        vault.dropDraft(account, snapshot)
                    }
                }
                if (attempt.get() == attemptId) finish("")
            } catch (e: CancellationException) {
                throw e
            } catch (e: SenderChangedException) {
                if (attempt.get() == attemptId) {
                    sending = false
                    finish("发件账号已变化或已移除，未发送")
                }
            } catch (e: Exception) {
                if (attempt.get() != attemptId) return@launch
                if (accepted) {
                    finish("服务器已接受邮件，本地草稿未清除，请勿重发")
                    return@launch
                }
                d = if (e is FileUnavailable) snapshot else snapshot.copy(uncertain = true)
                message = when (e) {
                    is FileUnavailable -> "草稿附件读取失败，未发送。请移除后重新添加附件。"
                    is javax.mail.AuthenticationFailedException -> "SMTP 登录失败，请核对 SMTP 服务及授权码"
                    is NeedsConsent, is SendRejected -> "Gmail 未确认发送，请先核对「已发送」邮件，再检查 Gmail 授权"
                    else -> "未确认发送结果。草稿已保留，重发前请先核对已发送邮件。"
                }
                sending = false
            }
        }
    }

    val grant = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = awaiting
        if (pending != null && sending && pending.attemptId == attempt.get()) {
            val token = if (result.resultCode == Activity.RESULT_OK) runCatching {
                auth.getAuthorizationResultFromIntent(requireNotNull(result.data)).accessToken
            }.getOrNull() else null
            if (token.isNullOrBlank()) cancelAuth(pending.attemptId)
            else deliver(pending.attemptId, pending.account, pending.draft, token)
        }
    }

    fun send(snapshot: Draft) {
        if (sending || switching) return
        if (current == null) {
            finish("发件账号已变化或已移除，未发送")
            return
        }
        val account = acc
        val attemptId = attempt.get()
        review = null
        sending = true
        message = ""
        scope.launch {
            try {
                if (attempt.get() != attemptId || !accountStillValid(account)) throw SenderChangedException()
                persist(attemptId, account, snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SenderChangedException) {
                if (attempt.get() == attemptId) {
                    sending = false
                    finish("发件账号已变化或已移除，未发送")
                }
                return@launch
            } catch (e: Exception) {
                if (attempt.get() == attemptId) {
                    message = "草稿无法保存，未发送"
                    sending = false
                }
                return@launch
            }
            if (attempt.get() != attemptId || !accountStillValid(account)) {
                if (attempt.get() == attemptId) {
                    sending = false
                    finish("发件账号已变化或已移除，未发送")
                }
                return@launch
            }
            if (!account.oauth) {
                deliver(attemptId, account, snapshot, null)
                return@launch
            }
            try {
                val task = auth.authorize(googleRequest(account.address))
                val result = withContext(Dispatchers.IO) { Tasks.await(task, 30, TimeUnit.SECONDS) }
                if (attempt.get() != attemptId || !accountStillValid(account)) {
                    if (attempt.get() == attemptId) {
                        sending = false
                        finish("发件账号已变化或已移除，未发送")
                    }
                    return@launch
                }
                if (result.hasResolution()) {
                    awaiting = PendingAuthorization(attemptId, account, snapshot)
                    grant.launch(IntentSenderRequest.Builder(requireNotNull(result.pendingIntent)).build())
                } else deliver(attemptId, account, snapshot, result.accessToken)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt.get() == attemptId) cancelAuth(attemptId)
            }
        }
    }

    fun chooseAccount(target: Account) {
        if (sending || switching || translating || review != null || awaiting != null) return
        if (current == null) return
        val live = accounts.composeAccount(target) ?: run {
            message = "该发件账户已变化，请重试"
            return
        }
        val from = acc
        if (from.slot == live.slot && from.address == live.address &&
            from.oauth == live.oauth && from.generation == live.generation
        ) return
        // Freeze the draft, accounts and stored flag before any suspension so a
        // rollback never uses later state.
        val originalDraft = d
        val originalPendingFiles = pendingFiles
        val hadStoredState = stored
        val oldAttempt = attempt.get()
        switching = true
        message = ""
        suspend fun restoreOriginal(backup: StoredDraftBackup): Boolean =
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    vault.commitDraft(from, emptyList(), backup.draft, backup.files)
                    try {
                        vault.dropDraft(live, originalDraft)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
        scope.launch {
            val moved = AtomicBoolean(false)
            var backup: StoredDraftBackup? = null
            var failure: String? = null
            try {
                if (attempt.get() != oldAttempt ||
                    !accountStillValid(from) || !accountStillValid(live)
                ) {
                    failure = "该发件账户已变化，未切换"
                    return@launch
                }
                // Read the stored draft and attachment blocks before moving. Any
                // read failure aborts the switch instead of being treated as no draft.
                backup = withContext(Dispatchers.IO) {
                    try {
                        val data = vault.read(from.owner, LocalVault.DRAFT, originalDraft.id)
                        if (data == null) {
                            if (hadStoredState) throw DraftReadException()
                            null
                        } else {
                            val storedDraft = parseDraft(originalDraft.id, data)
                            val storedFiles = vault.loadDraftFiles(from, storedDraft)
                            StoredDraftBackup(storedDraft, storedFiles)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: DraftReadException) {
                        throw e
                    } catch (e: Exception) {
                        throw DraftReadException()
                    }
                }
                if (attempt.get() != oldAttempt ||
                    !accountStillValid(from) || !accountStillValid(live)
                ) {
                    failure = "该发件账户已变化，未切换"
                    return@launch
                }
                val storedBackup = backup
                if (storedBackup != null && from.owner != live.owner) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        vault.moveDraft(from, live, originalDraft, originalPendingFiles)
                        moved.set(true)
                    }
                }
                if (attempt.get() != oldAttempt ||
                    !accountStillValid(from) || !accountStillValid(live)
                ) {
                    val restored = if (moved.get() && storedBackup != null) {
                        restoreOriginal(storedBackup)
                    } else true
                    failure = if (restored) "该发件账户已变化，未切换"
                    else "该发件账户已变化，原草稿回滚失败，请勿关闭页面"
                    return@launch
                }
                sender = live
                if (moved.get()) {
                    storedFiles = originalDraft.files
                    pendingFiles = emptyList()
                    stored = !originalDraft.blank
                }
                translating = false
                review = null
                awaiting = null
                attempt.incrementAndGet()
            } catch (e: CancellationException) {
                val storedBackup = backup
                if (moved.get() && storedBackup != null) restoreOriginal(storedBackup)
                throw e
            } catch (e: DraftReadException) {
                failure = "无法读取原草稿，未切换发件账户"
            } catch (e: Exception) {
                failure = "切换发件账户失败，原草稿已保留"
            } finally {
                switching = false
                if (failure != null && attempt.get() == oldAttempt) message = failure
            }
        }
    }

    BackHandler(enabled = !embedded) { onEditorBack() }

    val aiCanUse = !sending && !switching && !translating && current != null &&
        review == null && awaiting == null && !askSaveDraft && !d.uncertain
    val aiBusy = aiReplyVisible.value || aiInsertPending != null
    val inputsEnabled = !sending && !switching && current != null && !aiBusy
    val bodyEnabled = inputsEnabled && !translating
    val canSwitch = accounts.size > 1 && !sending && !translating && !switching && !aiBusy &&
        review == null && awaiting == null && current != null

    val aiSnapshot = aiDraftSnapshot
    val aiMatches = aiEditorSnapshotMatches(aiSnapshot, d, aiAccountSnapshot, current)
    LaunchedEffect(aiMatches, aiCanUse) {
        if (!aiMatches || !aiCanUse) { aiReplyVisible.value = false; aiInsertPending = null }
    }
    // Keep requesters in the actual body's composition, shared by both editor layouts.
    // Only a successful insert schedules this one-shot effect; opening/cancelling never focuses.
    val bodyInput: @Composable (Boolean) -> Unit = { compact ->
        val focusRequester = remember { FocusRequester() }
        val bringRequester = remember { BringIntoViewRequester() }
        val request = aiBodyFocusRequest
        val canReturnToBody by rememberUpdatedState(
            request != null && bodyEnabled && aiCanUse && !aiBusy && !exited.get() &&
                aiEditorSnapshotMatches(request.draft, d, request.account, current)
        )
        DisposableEffect(request) {
            onDispose {
                // A detached body must not leave a request to focus a later editor.
                // Replacing the request never consumes its successor.
                if (aiBodyFocusRequest === request) aiBodyFocusRequest = null
            }
        }
        LaunchedEffect(request) {
            if (request != null) {
                try {
                    // Read the latest predicate after the collapsed assistant and enabled
                    // body have been applied. Account message refreshes do not restart us.
                    withFrameNanos { }
                    if (canReturnToBody && focusRequester.requestFocus()) {
                        withFrameNanos { }
                        if (canReturnToBody) {
                            // Reveal only the body's leading edge, not a long draft's trailing cursor.
                            // The COUI String field owns selection: do not replace its editor state.
                            bringRequester.bringIntoView(Rect(0f, 0f, 1f, 1f))
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IllegalStateException) {
                    // The body may detach during account removal or sheet disposal.
                }
                // Consume success or an explicitly invalid/detached target, never from
                // a cancelled coroutine's finally block. Disposal is handled above.
                if (aiBodyFocusRequest === request) aiBodyFocusRequest = null
            }
        }
        ComposeFieldRow(
            "正文", d.body, bodyEnabled,
            fieldModifier = Modifier.focusRequester(focusRequester).bringIntoViewRequester(bringRequester),
            multiline = true, compact = compact, limit = 140000
        ) { d = d.copy(body = it) }
    }
    // This section is shared by embedded reply/forward and standalone compose. Expanding
    // captures immutable input immediately, but does not upload or request generated text.
    val aiSection: @Composable () -> Unit = {
        val toolTitle = if (embeddedTitle == "转发") "辅助写作" else "辅助回复"
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            AiReplyToggle(toolTitle, aiReplyVisible.value,
                // Never derive this from inputsEnabled: opening intentionally locks inputs,
                // but must leave the collapse control available even during generation.
                aiReplyVisible.value || (aiCanUse && aiInsertPending == null)) {
                if (aiReplyVisible.value) {
                    aiReplyVisible.value = false
                    aiInsertPending = null
                } else {
                    aiDraftSnapshot = d
                    aiAccountSnapshot = acc
                    aiReplyVisible.value = true
                }
            }
            if (aiReplyVisible.value && aiMatches && aiCanUse) {
                // Parse HTML only while expanded, from the click-time snapshot. Typing in
                // the draft outside this lifetime cannot repeatedly parse the source mail.
                val aiReference by produceState<String?>(null, aiSource, aiSnapshot) {
                    value = withContext(Dispatchers.Default) {
                        if (aiSource == null) aiSnapshot?.body.orEmpty()
                        else "原邮件正文：\n${aiMailPlainBody(aiSource.body, aiSource.html)}\n\n当前草稿：\n${aiSnapshot?.body.orEmpty()}"
                    }
                }
                AiReplyInlineAssistant(vault, acc, aiSource?.title ?: aiSnapshot?.subject.orEmpty(), aiReference.orEmpty(),
                    contextKey = "draft:${acc.owner}:${acc.generation}:${acc.oauth}:${aiSnapshot?.id}",
                    visible = aiReplyVisible, enabled = aiCanUse && aiMatches && aiReference != null,
                    preparing = aiCanUse && aiMatches && aiReference == null,
                    contextDescription = if (aiSource == null) AI_REPLY_DRAFT_SCOPE else AI_REPLY_SOURCE_SCOPE,
                    onApply = { text ->
                        val expected = aiDraftSnapshot
                        val expectedAccount = aiAccountSnapshot
                        if (!aiCanUse || !aiEditorSnapshotMatches(expected, d, expectedAccount, current) ||
                            expectedAccount == null || !accountStillValid(expectedAccount)) {
                            message = "草稿或账户已变化，未写入回复"
                        } else if (d.body.isBlank()) {
                            val next = insertAiReply(d, requireNotNull(expected), text)
                            if (next != null) {
                                d = next
                                aiReplyVisible.value = false
                                aiInsertPending = null
                                aiBodyFocusRequest = AiBodyFocusRequest(next, requireNotNull(expectedAccount))
                            } else message = "草稿已变化或内容过长，未写入回复"
                        } else aiInsertPending = text
                    })
            }
        }
    }

    val openReview: () -> Unit = {
        message = ""
        review = runCatching { d.checked() }.getOrElse {
            message = "请填写有效且不重复的收件地址，并填写正文或添加附件。多人用逗号分隔。"
            null
        }
    }
    Column(
        Modifier.fillMaxSize()
            // Embedded sheet already applies the IME inset once; only the standalone
            // editor adds safe drawing + IME padding itself.
            .then(if (embedded) Modifier else Modifier.safeDrawingPadding().imePadding())
            .padding(vertical = if (embedded) 0.dp else 8.dp)
    ) {
        if (embedded) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    ComposeTextButton("取消", !sending && !switching && current != null) { requestClose() }
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    T(embeddedTitle ?: "回复", 18, true, colors.onSurface, lines = 1)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    ComposeTextButton(
                        if (sending || switching) "处理中…" else "发送",
                        inputsEnabled && !translating
                    ) { openReview() }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    ComposeCloseButton(!sending && !switching && current != null) { requestClose() }
                }
                Box(Modifier.weight(2f), contentAlignment = Alignment.Center) {
                    SenderAccountMenu(
                        accounts = accounts,
                        current = acc,
                        enabled = canSwitch,
                        onChoose = { chooseAccount(it) }
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    ComposeSendButton(
                        if (sending || switching) "处理中…" else "发送",
                        inputsEnabled && !translating
                    ) { openReview() }
                }
            }
        }
        if (message.isNotBlank()) T(message, 14, m = Modifier.padding(horizontal = 16.dp), lines = 4)
        if (embedded) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)
            ) {
                if (d.uncertain) {
                    T("此前尝试过发送，请先核对邮箱，避免重复发送。", 12, c = colors.onSurfaceVariant,
                        m = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), lines = 2)
                }
                RecipientEditor(
                    "收件人", d.to, inputsEnabled, book,
                    RecipientField.TO, vault, compact = true
                ) { d = d.copy(to = it) }
                ComposeFieldRow("主题", d.subject, inputsEnabled, compact = true, limit = 300) {
                    d = d.copy(subject = it)
                }
                aiSection()
                bodyInput(true)
            }
        } else {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)
            ) {
                MailForm(footer = if (d.uncertain) "此前尝试过发送，请先核对邮箱，避免重复发送。" else null) {
                    RecipientEditor(
                        "收件人", d.to, inputsEnabled, book,
                        RecipientField.TO, vault
                    ) { d = d.copy(to = it) }
                    RecipientEditor("抄送", d.cc, inputsEnabled, book, RecipientField.CC, vault) {
                        d = d.copy(cc = it)
                    }
                    RecipientEditor("密送", d.bcc, inputsEnabled, book, RecipientField.BCC, vault) {
                        d = d.copy(bcc = it)
                    }
                }
                MailForm {
                    ComposeFieldRow("主题", d.subject, inputsEnabled, limit = 300) { d = d.copy(subject = it) }
                    aiSection()
                    bodyInput(false)
                }
                MailGroup {
                    DraftFileRows(
                        files = d.files, enabled = bodyEnabled,
                        add = {
                            runCatching { picker.launch(arrayOf("*/*")) }
                                .onFailure { message = "无法打开系统文件选择器" }
                        },
                        remove = { changeFiles(remove = it) }
                    )
                    if (d.body.isNotBlank()) {
                        Action(
                            if (translating) "关闭翻译" else "翻译正文",
                            inputsEnabled
                        ) { translating = !translating }
                    }
                    if (translating) TranslationPanel(vault, acc, d.body, null, 17, "英语", applyDraft = { value ->
                        if (value.length <= 140000) {
                            d = d.copy(body = value)
                            translating = false
                        } else message = "译文过长，未替换正文"
                    })
                }
            }
        }
    }
    aiInsertPending?.let { text ->
        Confirm("插入 AI 回复？", "将建议插入正文开头，原有正文与引用全部保留；不会修改收件人、主题或附件，也不会自动发送。", "插入", { aiInsertPending = null }) {
            aiInsertPending = null
            val expected = aiDraftSnapshot
            val expectedAccount = aiAccountSnapshot
            val next = if (aiCanUse && aiEditorSnapshotMatches(expected, d, expectedAccount, current) &&
                expectedAccount != null && accountStillValid(expectedAccount))
                insertAiReply(d, requireNotNull(expected), text) else null
            if (next != null) {
                d = next
                aiReplyVisible.value = false
                aiBodyFocusRequest = AiBodyFocusRequest(next, requireNotNull(expectedAccount))
            } else message = "草稿或账户已变化，未写入回复"
        }
    }
    if (askSaveDraft) {
        SaveDraftDialog(
            onDismiss = { askSaveDraft = false },
            onDiscard = { askSaveDraft = false; leaveWithoutSaving() },
            onSave = { askSaveDraft = false; saveAndLeave() }
        )
    }
    review?.let { snap ->
        val summary = buildString {
            appendLine("发件人：${acc.address}"); appendLine("收件人：${snap.to}")
            if (snap.cc.isNotBlank()) appendLine("抄送：${snap.cc}")
            if (snap.bcc.isNotBlank()) appendLine("密送：${snap.bcc}")
            appendLine("主题：${snap.subject.ifBlank { "（无主题）" }}")
            appendLine("将发送编辑框中的全部文字，包括引用内容。")
            if (snap.files.isEmpty()) appendLine("不带附件。") else {
                appendLine("附件 ${snap.files.size} 个 · ${byteLabel(snap.files.sumOf { it.size.toLong() })}")
                snap.files.forEachIndexed { index, f ->
                    appendLine("${index + 1}. ${f.name}（${byteLabel(f.size.toLong())}）")
                }
            }
            if (acc.oauth) appendLine("如需重新授权 Gmail，授权成功后将直接发送。")
            if (snap.uncertain) appendLine("此前的发送结果不确定，再次发送可能重复。")
        }
        Confirm("核对后发送", summary, "确认发送", { review = null }) { send(snap) }
    }
}
