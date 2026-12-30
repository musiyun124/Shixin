package app.shixin.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val AI_REPLY_INTENT_LIMIT = 1400

// Quick intents are only inserted when the user taps them; nothing is selected automatically.
private val AI_REPLY_QUICK_INTENTS = listOf(
    "确认收到，谢谢。",
    "同意这个安排。",
    "需要更多信息。",
    "稍后答复。",
)

private val AI_REPLY_LENGTHS = listOf(
    "short" to "简短",
    "standard" to "标准",
    "detailed" to "详细",
)

private val AI_REPLY_TONES = listOf(
    "natural" to "自然",
    "formal" to "正式",
    "friendly" to "友好",
    "concise" to "简洁",
)

private val AI_REPLY_LANGUAGES = (listOf("跟随原邮件") + TRANSLATION_LANGUAGES).map { it to it }

private fun defaultAiTaskOptions(): AiTaskOptions =
    AiTaskOptions(length = "standard", language = "简体中文", tone = "natural")

private fun aiLengthLabel(value: String): String =
    AI_REPLY_LENGTHS.firstOrNull { it.first == value }?.second
        ?: value.take(24).ifBlank { "标准" }

private fun aiToneLabel(value: String): String =
    AI_REPLY_TONES.firstOrNull { it.first == value }?.second
        ?: value.take(24).ifBlank { "自然" }

private fun withCurrentChoice(
    choices: List<Pair<String, String>>,
    current: String,
): List<Pair<String, String>> =
    if (choices.any { it.first == current }) choices
    else choices + (current to current.take(24).ifBlank { "默认" })

private fun aiServiceHost(engine: Engine): String =
    runCatching { engine.endpoint.host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "未知主机"

private fun aiEngineSignature(engine: Engine): String = fingerprint(
    "ai-engine-ui",
    engine.id,
    engine.endpoint.toString(),
    engine.model,
    engine.protocol,
    engine.thinking,
    engine.key,
    engine.headers.sortedBy { it.first.lowercase() }
        .joinToString("\n") { "${it.first.lowercase()}:${it.second}" },
)

private fun aiUiErrorMessage(e: Throwable, fallback: String): String = when (e) {
    is java.net.ConnectException -> "连接失败，请检查网络或服务地址"
    is java.net.SocketTimeoutException -> "连接超时，请检查网络"
    is java.net.UnknownHostException -> "无法连接服务，请检查网络或服务地址"
    is javax.net.ssl.SSLException -> "安全连接失败，请检查网络或服务地址"
    is TranslationHttp -> "服务返回错误（HTTP ${e.status}），请检查地址、模型、Key 和额度"
    is org.json.JSONException -> "服务返回格式不兼容，无法解析结果"
    is IllegalArgumentException -> "无法生成，请检查 AI 服务配置或内容长度限制"
    else -> fallback
}

private fun copyAiText(context: Context, text: String): Boolean = runCatching {
    val clip = requireNotNull(context.getSystemService(ClipboardManager::class.java))
    clip.setPrimaryClip(ClipData.newPlainText("AI 生成内容", text))
    true
}.getOrDefault(false)

private fun aiSummaryConfirmText(
    engine: Engine,
    options: AiTaskOptions,
    subject: String,
): String = buildString {
    append("服务：").append(engine.name.take(80)).append('\n')
    append("地址主机：").append(aiServiceHost(engine)).append("\n\n")
    append("将把本封邮件的主题与正文（纯文本）发送给该服务生成摘要。\n")
    append("主题：").append(subject.replace('\n', ' ').replace('\r', ' ').trim().ifBlank { "无主题" }.take(80)).append('\n')
    append("长度：").append(aiLengthLabel(options.length))
    append("，语言：").append(options.language.take(24)).append("\n\n")
    append("不会发送附件或其他邮件。确认发送并生成？")
}

private fun aiReplyConfirmText(
    engine: Engine,
    options: AiTaskOptions,
    subject: String,
    intent: String,
): String = buildString {
    val oneLineIntent = intent.replace('\n', ' ').replace('\r', ' ').trim()
    val intentPreview = if (oneLineIntent.isEmpty()) "（未填写）"
    else if (oneLineIntent.length > 60) oneLineIntent.take(60) + "…"
    else oneLineIntent
    append("服务：").append(engine.name.take(80)).append('\n')
    append("地址主机：").append(aiServiceHost(engine)).append("\n\n")
    append("将把邮件主题、正文（纯文本）、回复意图和选项发送给该服务生成回复草稿。\n")
    append("主题：").append(subject.replace('\n', ' ').replace('\r', ' ').trim().ifBlank { "无主题" }.take(80)).append('\n')
    append("意图：").append(intentPreview).append('\n')
    append("选项：").append(aiLengthLabel(options.length))
    append(" / ").append(aiToneLabel(options.tone))
    append(" / ").append(options.language.take(24)).append("\n\n")
    append("不会发送附件或其他邮件；生成结果需你核实后手动用于回复，不会自动发送。确认发送并生成？")
}

private data class LoadedSummaryConfig(
    val engine: Engine?,
    val options: AiTaskOptions?,
    val ref: String?,
    val plainBody: String?,
    val generation: Long,
    val cached: String? = null,
)

private data class AiSummaryConfig(
    val engine: Engine,
    val options: AiTaskOptions,
    val generation: Long,
    val ref: String,
    val plainBody: String,
    val key: String,
)

private data class LoadedReplyConfig(
    val engine: Engine?,
    val options: AiTaskOptions?,
    val key: String?,
    val generation: Long,
)

private data class AiReplyConfig(
    val engine: Engine,
    val generation: Long,
    val key: String,
)

private data class AiReplyResult(
    val text: String,
    val contextKey: String,
    val subject: String,
    val body: String,
    val intent: String,
    val options: AiTaskOptions,
    val configKey: String,
    val generation: Long,
)

@Composable
internal fun AiSummaryCard(
    vault: LocalVault,
    account: Account,
    mail: Letter,
    active: Boolean,
    requested: Boolean,
    onClose: () -> Unit,
) {
    if (!requested) return
    key(account.owner, account.generation, mail.identity, mail.title, mail.body, mail.html) {
        AiSummaryCardContent(vault, account, mail, active, requested, onClose)
    }
}

@Composable
private fun AiSummaryCardContent(
    vault: LocalVault,
    account: Account,
    mail: Letter,
    active: Boolean,
    requested: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val toast = LocalShixinToast.current
    val palette = colors
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestActive by rememberUpdatedState(active)
    val latestRequested by rememberUpdatedState(requested)

    var resumeEpoch by remember { mutableIntStateOf(0) }
    var reloadEpoch by remember { mutableIntStateOf(0) }
    var config by remember { mutableStateOf<AiSummaryConfig?>(null) }
    var loadingConfig by remember { mutableStateOf(true) }
    var summary by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var confirmVisible by remember { mutableStateOf(false) }
    var requestJob by remember { mutableStateOf<Job?>(null) }
    var requestToken by remember { mutableIntStateOf(0) }

    fun cancelRequest() {
        requestToken++
        requestJob?.cancel()
        requestJob = null
        running = false
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeEpoch++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose {
            requestToken++
            requestJob?.cancel()
        }
    }

    LaunchedEffect(active) {
        if (!active) {
            cancelRequest()
            confirmVisible = false
        }
    }

    LaunchedEffect(active, reloadEpoch, resumeEpoch, account.owner, mail.title, mail.body, mail.html) {
        loadingConfig = true
        val loaded = try {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val selection = loadAiTaskSelection(vault, AiTask.SUMMARY)
                if (selection == null) {
                    LoadedSummaryConfig(null, null, null, null, 0L)
                } else {
                    val engine = selection.first.withModel(selection.second)
                    val options = loadAiTaskOptions(vault, AiTask.SUMMARY)
                    val plain = aiMailPlainBody(mail.body, mail.html)
                    val ref = aiSummaryRef(engine, mail.title, plain, options)
                    val generation = aiSummaryGeneration()
                    val cached = loadAiSummary(vault, account.owner, ref)
                    LoadedSummaryConfig(engine, options, ref, plain, generation, cached)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        loadingConfig = false
        if (loaded == null) {
            error = "无法读取 AI 服务配置，请稍后重试"
            return@LaunchedEffect
        }
        val engine = loaded.engine
        val options = loaded.options
        val ref = loaded.ref
        val plain = loaded.plainBody
        if (engine == null || options == null || ref == null || plain == null) {
            cancelRequest()
            config = null
            summary = null
            error = ""
            return@LaunchedEffect
        }
        if (aiSummaryGeneration() != loaded.generation) {
            reloadEpoch++
            return@LaunchedEffect
        }
        val key = fingerprint(
            "ai-summary-ui",
            aiEngineSignature(engine),
            options.length,
            options.language,
            options.tone,
            loaded.generation.toString(),
            ref,
        )
        val next = AiSummaryConfig(engine, options, loaded.generation, ref, plain, key)
        val previous = config
        val changed = previous != null && previous.key != next.key
        if (changed) {
            cancelRequest()
            summary = null
            error = ""
        } else if (previous == null) {
            error = ""
        }
        config = next
        if (summary == null || changed) {
            summary = loaded.cached?.takeIf { it.isNotBlank() }
        }
    }

    LaunchedEffect(config?.key) {
        confirmVisible = false
    }

    fun startRequest() {
        val cfg = config ?: return
        try { validateAiMailInput(mail.title, cfg.plainBody) }
        catch (_: IllegalArgumentException) { error = "主题最多 2000 字、正文最多 60000 字；未发送内容"; return }
        if (!latestActive || !latestRequested) return
        val owner = account.owner
        val subject = mail.title
        val plainBody = cfg.plainBody
        requestToken++
        val token = requestToken
        requestJob?.cancel()
        running = true
        error = ""
        requestJob = scope.launch {
            val generation = cfg.generation
            try {
                if (token != requestToken) return@launch
                if (!latestActive || !latestRequested) return@launch
                if (config?.key != cfg.key) return@launch
                if (aiSummaryGeneration() != generation) return@launch
                val verified = withContext(Dispatchers.IO) {
                    val selection = loadAiTaskSelection(vault, AiTask.SUMMARY)
                        ?: return@withContext false
                    val engine = selection.first.withModel(selection.second)
                    val opts = loadAiTaskOptions(vault, AiTask.SUMMARY)
                    aiEngineSignature(engine) == aiEngineSignature(cfg.engine) &&
                        opts.length == cfg.options.length &&
                        opts.language == cfg.options.language &&
                        opts.tone == cfg.options.tone
                }
                if (!verified) {
                    if (token == requestToken) {
                        error = "AI 服务配置已变化，请重新确认后再生成"
                        reloadEpoch++
                    }
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    requestAiMail(cfg.engine, AiTask.SUMMARY, subject, plainBody, "", cfg.options)
                }
                if (token != requestToken) return@launch
                if (!latestActive || !latestRequested) return@launch
                if (config?.key != cfg.key) return@launch
                if (aiSummaryGeneration() != generation) return@launch
                val clean = result.trim()
                if (clean.isEmpty()) {
                    error = "服务未返回摘要内容，请重试"
                    return@launch
                }
                try {
                    withContext(Dispatchers.IO) {
                        currentCoroutineContext().ensureActive()
                        if (aiSummaryGeneration() == generation) {
                            storeAiSummary(vault, owner, cfg.ref, clean, generation)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A cache write failure must not hide a successful generation.
                }
                if (token != requestToken) return@launch
                if (!latestActive || !latestRequested) return@launch
                if (config?.key != cfg.key) return@launch
                if (aiSummaryGeneration() != generation) return@launch
                summary = clean
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == requestToken && config?.key == cfg.key &&
                    aiSummaryGeneration() == generation
                ) {
                    error = aiUiErrorMessage(e, "生成摘要失败，请稍后重试")
                }
            } finally {
                if (token == requestToken) {
                    running = false
                    if (aiSummaryGeneration() != generation) reloadEpoch++
                }
            }
        }
    }

    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(palette.card, shape)
            .border(1.dp, palette.outlineVariant, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "AI 摘要",
                kind = CouiTextKind.ItemTitle,
                color = palette.onSurface,
            )
            Text(
                text = "AI 生成 · 请核对原文",
                kind = CouiTextKind.ItemSummary,
                color = palette.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) {
                        cancelRequest()
                        onClose()
                    }
                    .semantics { contentDescription = "收起摘要" }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                T("收起", 13, true, palette.accentOnSurface)
            }
        }

        val currentSummary = summary
        if (currentSummary != null) {
            SelectionContainer {
                BasicText(
                    text = currentSummary,
                    modifier = Modifier.fillMaxWidth(),
                    style = TextStyle(
                        color = palette.onSurface,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    ),
                )
            }
        }
        val cfg = config
        when {
            running -> T(
                if (currentSummary != null) "正在重新生成摘要…" else "正在生成摘要…",
                14,
                c = palette.onSurfaceVariant,
                lines = 2,
            )
            cfg == null && loadingConfig -> T(
                "正在读取摘要…",
                14,
                c = palette.onSurfaceVariant,
                lines = 2,
            )
            cfg == null -> if (error.isBlank()) T(
                "尚未配置 AI 服务，请先在设置中添加服务。",
                14,
                c = palette.onSurfaceVariant,
                lines = 4,
            )
            currentSummary == null && error.isBlank() -> T(
                "仅发送本封邮件的主题与正文（纯文本），不会发送附件或其他邮件。",
                14,
                c = palette.onSurfaceVariant,
                lines = 4,
            )
        }
        if (error.isNotBlank()) {
            T(error, 13, c = palette.onSurfaceVariant, lines = 4)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                running -> {
                    Action("取消", modifier = Modifier.weight(1f)) { cancelRequest() }
                }
                cfg != null && currentSummary == null -> {
                    Action(
                        label = "生成摘要",
                        enabled = active && !loadingConfig,
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) { confirmVisible = true }
                }
                cfg != null && currentSummary != null -> {
                    Action("复制", modifier = Modifier.weight(1f)) {
                        if (copyAiText(context, currentSummary)) {
                            toast.show("已复制摘要")
                        } else {
                            toast.show("复制失败，请长按摘要手动复制")
                        }
                    }
                    Action("重新生成", enabled = active, modifier = Modifier.weight(1f)) { confirmVisible = true }
                }
            }
        }
    }

    val confirmConfig = config
    if (confirmVisible && confirmConfig != null) {
        Confirm(
            title = "使用 AI 生成摘要？",
            description = aiSummaryConfirmText(confirmConfig.engine, confirmConfig.options, mail.title),
            button = "生成摘要",
            close = { confirmVisible = false },
            accept = {
                confirmVisible = false
                startRequest()
            },
        )
    }
}

@Composable
internal fun AiReplyAssistant(
    vault: LocalVault,
    account: Account,
    subject: String,
    body: String,
    contextKey: String,
    visible: MutableState<Boolean>,
    enabled: Boolean,
    onApply: (String) -> Unit,
    preparing: Boolean = false,
    contextDescription: String = "仅使用当前邮件的主题与正文，不包含附件。",
) {
    val dark = CouiTheme.isDark
    val palette = colors
    val configuration = LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.coerceAtLeast(1)
    val landscape = configuration.screenWidthDp > configuration.screenHeightDp
    val heightFraction = if (landscape) 0.92f else 0.88f
    val sheetHeight = (screenHeight * heightFraction).coerceAtMost(1200f).dp
    val sheetColors = CouiDialogDefaults.themeColors(dark).let { base ->
        base.copy(surface = palette.surface)
    }

    // Back only closes the sheet while it is actually visible; the exit motion stays intact.
    BackHandler(enabled = visible.value) { visible.value = false }

    // enabled=false closes the sheet and forbids applying; the parent keeps composing it for exit.
    LaunchedEffect(enabled, visible.value, preparing) {
        if (!enabled && !preparing && visible.value) visible.value = false
    }

    BottomSheet(
        visible = visible,
        onDismissRequest = { visible.value = false },
        dismissDescription = "关闭 AI 回复助手",
        dark = dark,
        sheetHeight = sheetHeight,
        showDragHandle = true,
        colors = sheetColors,
        backdrop = null,
        material = null,
        nestedScrollEnabled = true,
        scrollableContent = false,
        leadingButton = null,
        trailingButton = null,
        titleContent = null,
    ) {
        val contentModifier = Modifier.fillMaxWidth().weight(1f, fill = true)
        key(account.owner, account.generation, contextKey, subject, body) {
            AiReplySheetContent(
                vault = vault,
                account = account,
                subject = subject,
                body = body,
                contextKey = contextKey,
                visible = visible,
                enabled = enabled,
                preparing = preparing,
                contextDescription = contextDescription,
                onApply = onApply,
                modifier = contentModifier,
            )
        }
    }
}

@Composable
private fun AiReplySheetContent(
    vault: LocalVault,
    account: Account,
    subject: String,
    body: String,
    contextKey: String,
    visible: MutableState<Boolean>,
    enabled: Boolean,
    onApply: (String) -> Unit,
    preparing: Boolean,
    contextDescription: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val toast = LocalShixinToast.current
    val palette = colors
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnApply by rememberUpdatedState(onApply)
    val latestContextKey by rememberUpdatedState(contextKey)
    val latestSubject by rememberUpdatedState(subject)
    val latestBody by rememberUpdatedState(body)

    var resumeEpoch by remember { mutableIntStateOf(0) }
    var reloadEpoch by remember { mutableIntStateOf(0) }
    var config by remember { mutableStateOf<AiReplyConfig?>(null) }
    var loadingConfig by remember { mutableStateOf(true) }
    var options by remember { mutableStateOf(defaultAiTaskOptions()) }
    var optionsLoaded by remember { mutableStateOf(false) }
    var optionsTouched by remember { mutableStateOf(false) }
    var intent by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<AiReplyResult?>(null) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var confirmVisible by remember { mutableStateOf(false) }
    var requestJob by remember { mutableStateOf<Job?>(null) }
    var requestToken by remember { mutableIntStateOf(0) }

    fun cancelRequest() {
        requestToken++
        requestJob?.cancel()
        requestJob = null
        running = false
    }

    fun clearResult() {
        cancelRequest()
        result = null
        error = ""
        confirmVisible = false
    }

    fun updateIntent(next: String) {
        if (next == intent) return
        if (next.length > AI_REPLY_INTENT_LIMIT && next.length >= intent.length) return
        intent = next
        clearResult()
    }

    fun updateOptions(next: AiTaskOptions) {
        if (next.length == options.length && next.language == options.language && next.tone == options.tone) return
        options = next
        optionsTouched = true
        clearResult()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeEpoch++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose {
            requestToken++
            requestJob?.cancel()
        }
    }

    LaunchedEffect(visible.value) {
        if (!visible.value) {
            cancelRequest()
            confirmVisible = false
            result = null
            error = ""
            optionsTouched = false
        }
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            cancelRequest()
            confirmVisible = false
            result = null
            error = ""
            if (visible.value && !preparing) visible.value = false
        }
    }

    LaunchedEffect(visible.value, resumeEpoch, reloadEpoch) {
        if (!visible.value) return@LaunchedEffect
        loadingConfig = true
        val loaded = try {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val selection = loadAiTaskSelection(vault, AiTask.REPLY)
                if (selection == null) {
                    LoadedReplyConfig(null, null, null, 0L)
                } else {
                    val engine = selection.first.withModel(selection.second)
                    val opts = loadAiTaskOptions(vault, AiTask.REPLY)
                    val generation = aiSummaryGeneration()
                    val key = fingerprint(
                        "ai-reply-ui",
                        aiEngineSignature(engine),
                        generation.toString(),
                    )
                    LoadedReplyConfig(engine, opts, key, generation)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        loadingConfig = false
        if (loaded == null) {
            error = "无法读取 AI 服务配置，请稍后重试"
            return@LaunchedEffect
        }
        val engine = loaded.engine
        val opts = loaded.options
        val key = loaded.key
        if (engine == null || opts == null || key == null) {
            cancelRequest()
            config = null
            result = null
            error = ""
            return@LaunchedEffect
        }
        if (aiSummaryGeneration() != loaded.generation) {
            reloadEpoch++
            return@LaunchedEffect
        }
        val next = AiReplyConfig(engine, loaded.generation, key)
        val previous = config
        val changed = previous != null && previous.key != next.key
        val defaultsChanged = !optionsTouched && (
            opts.length != options.length ||
                opts.language != options.language ||
                opts.tone != options.tone
            )
        if (changed) {
            cancelRequest()
            result = null
            error = ""
            options = opts
            optionsTouched = false
            optionsLoaded = true
        } else if (!optionsLoaded || defaultsChanged) {
            if (defaultsChanged && result != null) {
                cancelRequest()
                result = null
                error = ""
            }
            options = opts
            optionsLoaded = true
        }
        config = next
    }

    LaunchedEffect(config?.key) {
        confirmVisible = false
    }

    fun startRequest() {
        val cfg = config ?: return
        try { validateAiMailInput(latestSubject, latestBody, intent) }
        catch (_: IllegalArgumentException) { error = "主题最多 2000 字、正文最多 60000 字；未发送内容"; return }
        if (!latestEnabled || !visible.value) return
        val snapContext = latestContextKey
        val snapSubject = latestSubject
        val snapBody = latestBody
        val snapIntent = intent
        val snapOptions = options
        requestToken++
        val token = requestToken
        requestJob?.cancel()
        result = null
        running = true
        error = ""
        confirmVisible = false
        requestJob = scope.launch {
            val generation = cfg.generation
            try {
                if (token != requestToken) return@launch
                if (!latestEnabled || !visible.value) return@launch
                if (config?.key != cfg.key) return@launch
                if (aiSummaryGeneration() != generation) return@launch
                val verified = withContext(Dispatchers.IO) {
                    val selection = loadAiTaskSelection(vault, AiTask.REPLY)
                        ?: return@withContext false
                    val engine = selection.first.withModel(selection.second)
                    aiEngineSignature(engine) == aiEngineSignature(cfg.engine)
                }
                if (!verified) {
                    if (token == requestToken) {
                        error = "AI 服务配置已变化，请重新确认后再生成"
                        reloadEpoch++
                    }
                    return@launch
                }
                val text = withContext(Dispatchers.IO) {
                    requestAiMail(cfg.engine, AiTask.REPLY, snapSubject, snapBody, snapIntent, snapOptions)
                }
                if (token != requestToken) return@launch
                if (!latestEnabled || !visible.value) return@launch
                if (config?.key != cfg.key) return@launch
                if (aiSummaryGeneration() != generation) return@launch
                if (latestContextKey != snapContext || latestSubject != snapSubject || latestBody != snapBody) return@launch
                if (intent != snapIntent || options.length != snapOptions.length ||
                    options.language != snapOptions.language || options.tone != snapOptions.tone
                ) return@launch
                val clean = text.trim()
                if (clean.isEmpty()) {
                    error = "服务未返回回复内容，请重试"
                    return@launch
                }
                result = AiReplyResult(
                    text = clean,
                    contextKey = snapContext,
                    subject = snapSubject,
                    body = snapBody,
                    intent = snapIntent,
                    options = snapOptions,
                    configKey = cfg.key,
                    generation = generation,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == requestToken && visible.value && config?.key == cfg.key &&
                    aiSummaryGeneration() == generation &&
                    latestContextKey == snapContext && latestSubject == snapSubject && latestBody == snapBody &&
                    intent == snapIntent && options.length == snapOptions.length &&
                    options.language == snapOptions.language && options.tone == snapOptions.tone
                ) {
                    error = aiUiErrorMessage(e, "生成回复失败，请稍后重试")
                }
            } finally {
                if (token == requestToken) {
                    running = false
                    if (aiSummaryGeneration() != generation) reloadEpoch++
                }
            }
        }
    }

    fun applyResult() {
        val current = result ?: return
        if (!latestEnabled || !visible.value) return
        if (latestContextKey != current.contextKey || latestSubject != current.subject || latestBody != current.body) {
            result = null
            error = "邮件内容已变化，请重新生成回复"
            return
        }
        if (intent != current.intent || options.length != current.options.length ||
            options.language != current.options.language || options.tone != current.options.tone
        ) {
            result = null
            error = "回复意图或选项已变化，请重新生成"
            return
        }
        val cfg = config
        if (cfg == null || cfg.key != current.configKey || cfg.generation != current.generation ||
            aiSummaryGeneration() != current.generation
        ) {
            result = null
            error = "AI 服务配置已变化，请重新生成"
            return
        }
        if (loadingConfig || running) return
        val token = ++requestToken
        running = true
        requestJob = scope.launch {
            try {
                val verified = withContext(Dispatchers.IO) {
                    val selected = loadAiTaskSelection(vault, AiTask.REPLY) ?: return@withContext false
                    aiEngineSignature(selected.first.withModel(selected.second)) == aiEngineSignature(cfg.engine)
                }
                if (token != requestToken || !latestEnabled || !visible.value || result != current ||
                    latestContextKey != current.contextKey || latestSubject != current.subject || latestBody != current.body ||
                    aiSummaryGeneration() != current.generation
                ) return@launch
                if (!verified) {
                    result = null
                    error = "AI 服务配置已变化，请重新生成"
                    reloadEpoch++
                    return@launch
                }
                visible.value = false
                result = null
                latestOnApply(current.text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (token == requestToken) error = "无法核对 AI 服务配置，未写入回复"
            } finally {
                if (token == requestToken) running = false
            }
        }
    }

    val lengthChoices = withCurrentChoice(AI_REPLY_LENGTHS, options.length)
    val lengthIndex = lengthChoices.indexOfFirst { it.first == options.length }.coerceAtLeast(0)
    val toneChoices = withCurrentChoice(AI_REPLY_TONES, options.tone)
    val toneIndex = toneChoices.indexOfFirst { it.first == options.tone }.coerceAtLeast(0)
    val languageChoices = withCurrentChoice(AI_REPLY_LANGUAGES, options.language)
    val languageIndex = languageChoices.indexOfFirst { it.first == options.language }.coerceAtLeast(0)
    val currentResult = result
    val currentConfig = config

    Column(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f, fill = true),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header", contentType = "header") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "AI 回复助手",
                            kind = CouiTextKind.ItemTitle,
                            color = palette.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button) {
                                    cancelRequest()
                                    visible.value = false
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            T("关闭", 13, true, palette.accentOnSurface)
                        }
                    }
                    Text(
                        text = if (preparing) "正在准备邮件内容…" else "$contextDescription\nAI 生成内容需核实后使用，不会自动发送。",
                        kind = CouiTextKind.ItemSummary,
                        color = palette.onSurfaceVariant,
                    )
                }
            }

            if (currentConfig == null) {
                item(key = "config", contentType = "status") {
                    T(
                        s = when {
                            loadingConfig -> "正在读取 AI 服务配置…"
                            error.isNotBlank() -> error
                            else -> "尚未配置 AI 服务，请先在设置中添加服务。"
                        },
                        n = 14,
                        c = palette.onSurfaceVariant,
                        m = Modifier.fillMaxWidth(),
                        lines = 4,
                    )
                }
            }

            item(key = "intent", contentType = "input") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Field(
                        label = "回复意图（最多 $AI_REPLY_INTENT_LIMIT 字）",
                        value = intent,
                        enabled = enabled,
                        multiline = true,
                        limit = AI_REPLY_INTENT_LIMIT,
                        change = { updateIntent(it) },
                    )
                    T(
                        s = "${intent.length}/$AI_REPLY_INTENT_LIMIT",
                        n = 12,
                        c = palette.onSurfaceVariant,
                        m = Modifier.fillMaxWidth(),
                    )
                }
            }

            item(key = "quick-intents", contentType = "quick") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "快捷意图（点击填入）",
                        kind = CouiTextKind.ItemSummary,
                        color = palette.onSurfaceVariant,
                    )
                    AI_REPLY_QUICK_INTENTS.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pair.forEach { quick ->
                                Action(
                                    label = quick,
                                    enabled = enabled,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    val next = when {
                                        intent.isBlank() -> quick
                                        intent.contains(quick) -> intent
                                        else -> intent.trimEnd() + "\n" + quick
                                    }.take(AI_REPLY_INTENT_LIMIT)
                                    updateIntent(next)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            item(key = "options", contentType = "options") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ChoiceRow(
                        title = "回复长度",
                        labels = lengthChoices.map { it.second },
                        selected = lengthIndex,
                        enabled = enabled,
                    ) { idx ->
                        if (idx in lengthChoices.indices) {
                            val value = lengthChoices[idx].first
                            updateOptions(
                                AiTaskOptions(
                                    length = value,
                                    language = options.language,
                                    tone = options.tone,
                                )
                            )
                        }
                    }
                    ChoiceRow(
                        title = "语气",
                        labels = toneChoices.map { it.second },
                        selected = toneIndex,
                        enabled = enabled,
                    ) { idx ->
                        if (idx in toneChoices.indices) {
                            val value = toneChoices[idx].first
                            updateOptions(
                                AiTaskOptions(
                                    length = options.length,
                                    language = options.language,
                                    tone = value,
                                )
                            )
                        }
                    }
                    ChoiceRow(
                        title = "语言",
                        labels = languageChoices.map { it.second },
                        selected = languageIndex,
                        enabled = enabled,
                    ) { idx ->
                        if (idx in languageChoices.indices) {
                            val value = languageChoices[idx].first
                            updateOptions(
                                AiTaskOptions(
                                    length = options.length,
                                    language = value,
                                    tone = options.tone,
                                )
                            )
                        }
                    }
                }
            }

            if (currentResult != null) {
                item(key = "result", contentType = "result") {
                    val resultShape = RoundedCornerShape(14.dp)
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .background(palette.card, resultShape)
                            .border(1.dp, palette.outlineVariant, resultShape)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "回复草稿 · AI 生成，需核实后使用",
                            kind = CouiTextKind.ItemSummary,
                            color = palette.onSurfaceVariant,
                        )
                        SelectionContainer {
                            BasicText(
                                text = currentResult.text,
                                modifier = Modifier.fillMaxWidth(),
                                style = TextStyle(
                                    color = palette.onSurface,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp,
                                ),
                            )
                        }
                        Text(
                            text = "不会自动发送；请核对内容后手动用于回复。",
                            kind = CouiTextKind.ItemSummary,
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
            }

            item(key = "actions", contentType = "actions") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        running -> {
                            T(
                                s = "正在生成回复草稿…",
                                n = 14,
                                c = palette.onSurfaceVariant,
                                m = Modifier.fillMaxWidth(),
                                lines = 2,
                            )
                            Action("取消生成", modifier = Modifier.fillMaxWidth()) { cancelRequest() }
                        }
                        currentResult == null -> {
                            Action(
                                label = "生成回复",
                                enabled = enabled && currentConfig != null && !loadingConfig,
                                primary = true,
                                modifier = Modifier.fillMaxWidth(),
                            ) { confirmVisible = true }
                        }
                        else -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Action(
                                    label = "复制",
                                    enabled = enabled,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (copyAiText(context, currentResult.text)) {
                                        toast.show("已复制回复草稿")
                                    } else {
                                        toast.show("复制失败，请长按草稿手动复制")
                                    }
                                }
                                Action(
                                    label = "重新生成",
                                    enabled = enabled && currentConfig != null,
                                    modifier = Modifier.weight(1f),
                                ) { confirmVisible = true }
                            }
                            Action(
                                label = "用于回复",
                                enabled = enabled && currentConfig != null,
                                primary = true,
                                modifier = Modifier.fillMaxWidth(),
                            ) { applyResult() }
                        }
                    }
                    if (error.isNotBlank() && currentConfig != null) {
                        T(
                            s = error,
                            n = 13,
                            c = palette.onSurfaceVariant,
                            m = Modifier.fillMaxWidth(),
                            lines = 4,
                        )
                    }
                }
            }
        }

        val confirmConfig = currentConfig
        if (confirmVisible && confirmConfig != null) {
            Confirm(
                title = "使用 AI 生成回复？",
                description = aiReplyConfirmText(confirmConfig.engine, options, subject, intent),
                button = "生成回复",
                close = { confirmVisible = false },
                accept = {
                    confirmVisible = false
                    startRequest()
                },
            )
        }
    }
}
