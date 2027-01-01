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
                if(d.accepted) T("服务器已接受邮件，本地草稿尚未清除，请勿重发",13,lines=3)
                else if(d.uncertain) T("上次发送结果待核对，请先查看已发送邮件",13,lines=3)
            }) {
            Text(text = d.subject.ifBlank { "（无主题）" }, kind = CouiTextKind.ItemTitle,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row { Action(if (d.accepted) "查看草稿" else "继续编辑",enabled){edit(item)};Action("删除草稿",enabled){remove=item} }
    }
    remove?.let { item -> Confirm("删除本地草稿？",item.draft.subject.ifBlank { "（无主题）" },"删除",{remove=null}){
        remove=null; scope.launch {
            try { withContext(Dispatchers.IO){vault.dropDraft(item.account,item.draft)};drafts=drafts-item }
            catch(e: DraftVersionChanged) {
                error="草稿已被另一编辑器更新，本次未删除；列表已刷新，请核对后重试"
                try { drafts=withContext(Dispatchers.IO){accounts.flatMap { vault.drafts(it) }} }
                catch (_: Exception) { error="草稿已变化，本次未删除；列表刷新失败，请返回后重试" }
            }
            catch(e: DeliveryAlreadyRunning){error="草稿正在发送，本次未删除，请等待发送结果"}
            catch(e: CancellationException){throw e}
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
): Boolean = expectedDraft != null && expectedDraft == currentDraft && !currentDraft.uncertain && !currentDraft.accepted &&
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
    var persistence by remember { mutableStateOf(DraftPersistence(start)) }
    val draftRows = remember(vault) { VaultDraftRows(vault) }
    val current = accounts.composeAccount(persistence.sender)
    val acc = current ?: persistence.sender
    val latestAccounts = remember { AtomicReference<List<Account>>(accounts) }
    SideEffect { latestAccounts.set(accounts) }
    val attempt = remember { AtomicInteger(0) }
    // Capture the revision at composition, not when a delayed menu/dialog callback
    // runs. Even A -> B -> A must invalidate the first A's callbacks.
    val renderedAttempt = attempt.get()
    val exited = remember { AtomicBoolean(false) }
    DisposableEffect(Unit) { onDispose { exited.set(true) } }
    fun stillCurrent() = !exited.get() && attempt.get() == renderedAttempt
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

    // Block callbacks captured for the old sender until the new selection is applied.
    if (switching) SideEffect { switching = false }

    // During delivery the editor remains locked. Let the actual transport outcome
    // win over an account refresh, which cannot recall a message already submitted.
    var delivering by remember { mutableStateOf(false) }
    LaunchedEffect(current == null, delivering) {
        if (current == null && !delivering && stillCurrent()) {
            val _ = attempt.incrementAndGet()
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
        if (!stillCurrent() || d.accepted || sending || switching || translating || review != null || current == null ||
            (remove == null && uris.isEmpty())
        ) return
        val before = d
        val account = acc
        val attemptId = renderedAttempt
        sending = true
        message = ""
        scope.launch {
            try {
                val imported = importFilesCancellable(activity.contentResolver, before.files, uris)
                if (!stillCurrent() || attempt.get() != attemptId || !accountStillValid(account)) return@launch
                val next = before.copy(
                    files = before.files.filterNot { it.id == remove?.id } + imported.map { it.spec }
                )
                persistence = persistence.changeFiles(imported, remove)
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

    fun CoroutineScope.accountsForAttempt(attemptId: Int): List<Account> {
        ensureActive()
        if (exited.get() || attempt.get() != attemptId) throw SenderChangedException()
        return latestAccounts.get()
    }

    suspend fun persist(attemptId: Int, account: Account, snapshot: Draft) {
        lock.withLock {
            if (!stillCurrent() || !accountStillValid(account)) throw SenderChangedException()
            val before = persistence
            val saved = withContext(Dispatchers.IO) {
                stores.withDraftAccounts(before.saved?.account, account) {
                    before.persist(draftRows, account, snapshot) { accountsForAttempt(attemptId) }
                }
            }
            if (!stillCurrent() || !accountStillValid(account)) throw SenderChangedException()
            persistence = saved
        }
    }

    fun saveAndLeave() {
        if (!stillCurrent() || !askSaveDraft || sending || switching) return
        askSaveDraft = false
        if (current == null) {
            finish("发件账号已变化或已移除，未保存草稿")
            return
        }
        if (d.accepted || d.blank) {
            finish("")
            return
        }
        val account = acc
        val attemptId = renderedAttempt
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
        if (!stillCurrent() || !askSaveDraft || sending || switching) return
        askSaveDraft = false
        finish("")
    }

    fun requestClose() {
        if (!stillCurrent()) return
        if (aiReplyVisible.value) { aiReplyVisible.value = false; aiInsertPending = null; return }
        if (aiInsertPending != null) { aiInsertPending = null; return }
        if (sending || switching) return
        if (current == null) {
            finish("发件账号已变化或已移除，未保存草稿")
            return
        }
        val dirty = !d.accepted && (if (embedded) readerDraftDirty(baseline, d) else !d.blank)
        if (!dirty) {
            finish("")
            return
        }
        askSaveDraft = true
    }

    fun onEditorBack() {
        if (!stillCurrent()) return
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
        if (!stillCurrent() || attempt.get() != attemptId || delivering) return
        if (!sending || (account.oauth && token.isNullOrBlank())) {
            cancelAuth(attemptId)
            return
        }
        awaiting = null
        delivering = true
        val before = persistence
        scope.launch {
            // Result handling is detached from UI liveness, not from structured
            // concurrency: the local non-cancellable IO block always finishes once.
            var credential = ""
            var settings = account.settings
            val outcome = try {
                completeDelivery(
                    prepare = {
                        if (exited.get() || attempt.get() != attemptId) throw SenderChangedException()
                        stores.withDraftAccounts(null, account) {
                            val info = stores.db(account.slot).info()
                            credential = if (account.oauth) requireNotNull(token) else info.getString("key")
                            settings = AccountSettings.from(info, account.address, account.oauth)
                            before.prepareDelivery(draftRows, account, snapshot) {
                                if (exited.get() || attempt.get() != attemptId) throw SenderChangedException()
                                latestAccounts.get()
                            }
                        }
                    },
                    canSubmit = {
                        !exited.get() && attempt.get() == attemptId && accountStillValid(account) &&
                            stores.withDraftAccounts(null, account) {
                                AccountSettings.from(stores.db(account.slot).info(), account.address, account.oauth) == settings
                            }
                    },
                    transport = { ready, canSubmit ->
                        if (account.oauth) sendGoogle(account, credential, snapshot, ready.files, settings, canSubmit)
                        else smtpSendWith(account.address, credential, account.address, snapshot, ready.files, settings, canSubmit)
                    },
                    rows = draftRows,
                    // Cleanup deliberately does NOT depend on editor liveness. Disk
                    // identity + generation + exact attempt version are still checked.
                    currentAccounts = { latestAccounts.get() },
                    withLockedAccount = { owner, action -> stores.withDraftAccounts(null, owner, action) }
                )
            } finally {
                if (!exited.get() && attempt.get() == attemptId) delivering = false
            }
            if (!stillCurrent()) return@launch
            when (outcome) {
                is DeliveryOutcome.Accepted -> finish(
                    if (outcome.cleared) "" else "服务器已接受邮件，本地草稿未清除，请勿重发"
                )
                is DeliveryOutcome.PreparationFailed -> {
                    message = when (outcome.error) {
                        is SenderChangedException -> "发件账号或设置已变化，本次未发送"
                        is DeliveryAlreadyRunning -> "此草稿正在另一编辑器发送，请等待后返回草稿列表核对"
                        is DeliveryAlreadyAccepted -> "服务器已接受此邮件，请勿重发"
                        is DraftVersionChanged -> "本地草稿已变化或已删除，本次未发送。请返回草稿列表核对。"
                        is FileUnavailable -> "草稿附件读取失败，未发送。请移除后重新添加附件。"
                        else -> "发送准备失败，本次未发送。请检查本地存储。"
                    }
                    sending = false
                    if (!accountStillValid(account)) finish(message)
                }
                is DeliveryOutcome.NotSubmitted -> {
                    persistence = outcome.retained
                    d = checkNotNull(outcome.retained.saved).draft
                    val reason = when (outcome.error) {
                        is javax.mail.AuthenticationFailedException -> "SMTP 登录失败，请核对 SMTP 服务及授权码。"
                        is NeedsConsent, is SendRejected -> "Gmail 拒绝本次请求，请检查 Gmail 授权。"
                        is SenderChangedException -> "发件账号、设置或编辑器已变化。"
                        else -> "传输准备或连接失败。"
                    }
                    message = reason + if (outcome.restored) {
                        if (d.uncertain) "本次未发送；更早的发送结果仍待核对。" else "本次未发送，草稿已保留。"
                    } else "本次未发送，但本地状态未能恢复，请返回草稿列表核对。"
                    sending = false
                    if (!accountStillValid(account)) finish(message)
                }
                is DeliveryOutcome.Unknown -> {
                    persistence = outcome.retained
                    d = checkNotNull(outcome.retained.saved).draft
                    message = "未确认发送结果。草稿已保留，重发前请先核对已发送邮件。"
                    sending = false
                    if (!accountStillValid(account)) finish(message)
                }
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
        if (!stillCurrent() || review !== snapshot || snapshot.accepted || d.accepted || sending || switching) return
        if (current == null) {
            finish("发件账号已变化或已移除，未发送")
            return
        }
        val account = acc
        val attemptId = renderedAttempt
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
        if (!stillCurrent() || d.accepted || sending || switching || translating || review != null || awaiting != null) return
        if (current == null || askSaveDraft || aiReplyVisible.value || aiInsertPending != null) return
        val next = persistence.select(target, latestAccounts.get()) ?: run {
            message = "该发件账户已变化，请重试"
            return
        }
        if (next === persistence) return
        switching = true
        val _ = attempt.incrementAndGet()
        persistence = next
        message = ""
    }

    BackHandler(enabled = !embedded) { onEditorBack() }

    val aiCanUse = !sending && !switching && !translating && current != null &&
        review == null && awaiting == null && !askSaveDraft && !d.uncertain && !d.accepted
    val aiBusy = aiReplyVisible.value || aiInsertPending != null
    // An accepted draft is a read-only local receipt, never a starting point for new content.
    val inputsEnabled = !sending && !switching && current != null && !aiBusy && !d.accepted
    val bodyEnabled = inputsEnabled && !translating
    val canSwitch = accounts.size > 1 && bodyEnabled && review == null && awaiting == null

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
        if (d.accepted) {
            message = "服务器已接受此邮件，请勿重发。可返回草稿列表清理本地副本。"
        } else if (stillCurrent() && !sending && !switching && !translating && !askSaveDraft && review == null) {
            message = ""
            review = runCatching { d.checked() }.getOrElse {
                message = "请填写有效且不重复的收件地址，并填写正文或添加附件。多人用逗号分隔。"
                null
            }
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
                if (d.accepted || d.uncertain) {
                    T(if (d.accepted) "服务器已接受邮件，此副本只读。请勿重发，可在草稿列表删除。" else "此前尝试过发送，请先核对邮箱，避免重复发送。", 12, c = colors.onSurfaceVariant,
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
                MailForm(footer = if (d.accepted) "服务器已接受邮件，此副本只读。请勿重发，可在草稿列表删除。" else if (d.uncertain) "此前尝试过发送，请先核对邮箱，避免重复发送。" else null) {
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
            onDismiss = { if (stillCurrent()) askSaveDraft = false },
            onDiscard = { leaveWithoutSaving() },
            onSave = { saveAndLeave() }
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
        Confirm("核对后发送", summary, "确认发送", {
            if (stillCurrent() && review === snap) review = null
        }) { send(snap) }
    }
}
