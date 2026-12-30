package app.shixin.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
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

private fun withCurrentChoice(
    choices: List<Pair<String, String>>,
    current: String,
): List<Pair<String, String>> =
    if (choices.any { it.first == current }) choices
    else choices + (current to current.take(24).ifBlank { "默认" })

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

private data class LoadedSummaryConfig(
    val engine: Engine?,
    val options: AiTaskOptions?,
    val plainBody: String?,
    val generation: Long,
)

private data class AiSummaryConfig(
    val engine: Engine,
    val options: AiTaskOptions,
    val generation: Long,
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
internal fun AiDetailsSummary(
    vault: LocalVault,
    account: Account,
    mail: Letter,
    active: Boolean,
) {
    key(account.owner, account.generation, mail.identity, mail.messageId, mail.title, mail.body, mail.html) {
        AiDetailsSummaryContent(vault, mail, active)
    }
}

@Composable
private fun AiDetailsSummaryContent(
    vault: LocalVault,
    mail: Letter,
    active: Boolean,
) {
    val context = LocalContext.current
    val toast = LocalShixinToast.current
    val palette = colors
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestActive by rememberUpdatedState(active)
    var resumeEpoch by remember { mutableIntStateOf(0) }
    var reloadEpoch by remember { mutableIntStateOf(0) }
    val accepted = remember(vault) { peekAiConfiguration(vault)?.tasks?.get(AiTask.SUMMARY) }
    var config by remember { mutableStateOf<AiSummaryConfig?>(null) }
    var loadingConfig by remember { mutableStateOf(true) }
    val showLoadingConfig = rememberDelayedLoading(loadingConfig && config == null && accepted == null, vault)
    var session by remember { mutableStateOf(AiSummarySession()) }
    var error by remember { mutableStateOf("") }
    var requestJob by remember { mutableStateOf<Job?>(null) }

    fun isActive(): Boolean = latestActive &&
        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    fun cancelRequest(discard: Boolean = false) {
        session = session.cancel(discard)
        requestJob?.cancel()
        requestJob = null
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeEpoch++
            if (event == Lifecycle.Event.ON_STOP) cancelRequest()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose { cancelRequest(discard = true) }
    }
    LaunchedEffect(active) { if (!active) cancelRequest() }

    // Local settings/body preparation only. Opening details never creates an upload command.
    LaunchedEffect(active, reloadEpoch, resumeEpoch) {
        loadingConfig = true
        val loaded = try {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val snapshot = loadAiConfiguration(vault).tasks.getValue(AiTask.SUMMARY)
                val selection = snapshot.selection
                if (selection == null) LoadedSummaryConfig(null, null, null, 0L)
                else LoadedSummaryConfig(
                    selection.first.withModel(selection.second),
                    snapshot.options,
                    aiMailPlainBody(mail.body, mail.html),
                    aiSummaryGeneration(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { null }
        loadingConfig = false
        if (loaded == null) {
            // Keep the last accepted display/result on a refresh failure. A new request still
            // has to pass the independent current-config fingerprint/generation check below.
            cancelRequest()
            error = "无法读取 AI 服务配置，请稍后重试"
            return@LaunchedEffect
        }
        val engine = loaded.engine
        val options = loaded.options
        val plain = loaded.plainBody
        if (engine == null || options == null || plain == null) {
            cancelRequest(discard = true)
            config = null
            error = ""
            return@LaunchedEffect
        }
        if (aiSummaryGeneration() != loaded.generation) {
            reloadEpoch++
            return@LaunchedEffect
        }
        val next = AiSummaryConfig(
            engine, options, loaded.generation, plain,
            fingerprint("ai-summary-ui", aiEngineSignature(engine), options.length,
                options.language, options.tone, loaded.generation.toString()),
        )
        if (config == null) error = ""
        if (config != null && config?.key != next.key) {
            cancelRequest(discard = true)
            error = ""
        }
        config = next
    }

    fun startRequest() {
        val cfg = config ?: return
        if (!isActive() || loadingConfig || session.running) return
        try { validateAiMailInput(mail.title, cfg.plainBody) }
        catch (_: IllegalArgumentException) {
            error = "主题最多 2000 字、正文最多 60000 字；未发送内容"
            return
        }
        session = session.begin(isActive(), !loadingConfig, cfg.engine.name)
        val token = session.sequence
        requestJob?.cancel()
        error = ""
        requestJob = scope.launch {
            val generation = cfg.generation
            try {
                if (token != session.sequence || !isActive() || config?.key != cfg.key ||
                    aiSummaryGeneration() != generation) return@launch
                val verified = withContext(Dispatchers.IO) {
                    val snapshot = loadAiConfiguration(vault).tasks.getValue(AiTask.SUMMARY)
                    val selection = snapshot.selection ?: return@withContext false
                    val engine = selection.first.withModel(selection.second)
                    val opts = snapshot.options
                    aiEngineSignature(engine) == aiEngineSignature(cfg.engine) && opts == cfg.options
                }
                if (!verified) {
                    if (token == session.sequence) {
                        error = "AI 服务配置已变化，请重试"
                        reloadEpoch++
                    }
                    return@launch
                }
                // Check again after suspending; cancellation or a cache-clear cannot race an upload.
                if (token != session.sequence || !isActive() || config?.key != cfg.key ||
                    aiSummaryGeneration() != generation) return@launch
                val text = withContext(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    requestAiMail(cfg.engine, AiTask.SUMMARY, mail.title, cfg.plainBody, "", cfg.options)
                }
                if (token != session.sequence || !isActive() || config?.key != cfg.key ||
                    aiSummaryGeneration() != generation) return@launch
                if (text.isBlank()) error = "服务未返回摘要内容，请重试"
                else session = session.complete(token, text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == session.sequence && isActive() && config?.key == cfg.key &&
                    aiSummaryGeneration() == generation) {
                    error = aiUiErrorMessage(e, "生成摘要失败，请稍后重试")
                }
            } finally {
                session = session.finish(token)
                if (token == session.sequence && aiSummaryGeneration() != generation) reloadEpoch++
            }
        }
    }

    val currentSummary = session.output?.text
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier.fillMaxWidth().background(palette.card, shape)
            .border(1.dp, palette.outlineVariant, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = "AI 摘要", kind = CouiTextKind.ItemTitle, color = palette.onSurface)
        Text(
            text = when {
                showLoadingConfig && session.output == null && !session.running -> "正在读取 AI 服务配置…"
                config == null && error.isBlank() &&
                    (!loadingConfig || (accepted != null && accepted.selection == null)) ->
                    "尚未配置 AI 服务，请先在设置中添加服务。"
                else -> aiSummaryDisclosure(session, config?.engine?.name ?:
                    accepted?.selection?.first?.name?.takeIf { loadingConfig || error.isNotBlank() })
            },
            kind = CouiTextKind.ItemSummary,
            color = palette.onSurfaceVariant,
        )
        if (currentSummary != null) {
            SelectionContainer {
                BasicText(currentSummary, Modifier.fillMaxWidth(),
                    style = TextStyle(color = palette.onSurface, fontSize = 15.sp, lineHeight = 22.sp))
            }
        }
        if (error.isNotBlank()) T(error, 13, c = palette.onSurfaceVariant, lines = 4)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (session.running) {
                Action("取消生成", modifier = Modifier.weight(1f)) {
                    cancelRequest()
                    error = "已取消生成，可重试。"
                }
            } else {
                if (currentSummary != null) {
                    Action("复制", modifier = Modifier.weight(1f)) {
                        toast.show(if (copyAiText(context, currentSummary)) "已复制摘要" else "复制失败，请长按摘要手动复制")
                    }
                }
                Action(
                    label = if (currentSummary != null) "重新生成" else if (error.isNotBlank()) "重试" else "生成摘要",
                    enabled = active && !loadingConfig && config != null,
                    primary = currentSummary == null,
                    modifier = Modifier.weight(1f),
                ) { startRequest() }
                if (config == null && error.isNotBlank()) {
                    Action("重试读取配置", enabled = active && !loadingConfig, modifier = Modifier.weight(1f)) {
                        reloadEpoch++
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiReplyInlineAssistant(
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
    modifier: Modifier = Modifier,
) {
    if (!visible.value) return
    // The caller owns disclosure visibility and its single expand/collapse entry point.
    // Normal wrap-content layout: all vertical scrolling belongs to the reply editor.
    key(account.owner, account.generation, contextKey, subject, body) {
        AiReplyInlineContent(vault, subject, body, contextKey, visible, enabled,
            onApply, preparing, contextDescription, modifier)
    }
}

@Composable
private fun AiReplyInlineContent(
    vault: LocalVault,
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestEnabled by rememberUpdatedState(enabled)
    val latestPreparing by rememberUpdatedState(preparing)
    val latestOnApply by rememberUpdatedState(onApply)
    val latestContextKey by rememberUpdatedState(contextKey)
    val latestSubject by rememberUpdatedState(subject)
    val latestBody by rememberUpdatedState(body)

    var resumeEpoch by remember { mutableIntStateOf(0) }
    var reloadEpoch by remember { mutableIntStateOf(0) }
    val accepted = remember(vault) { peekAiConfiguration(vault)?.tasks?.get(AiTask.REPLY) }
    var config by remember { mutableStateOf<AiReplyConfig?>(null) }
    var loadingConfig by remember { mutableStateOf(true) }
    val showLoadingConfig = rememberDelayedLoading(loadingConfig && config == null && accepted == null, vault)
    val showPreparing = rememberDelayedLoading(preparing, contextKey)
    var options by remember { mutableStateOf(accepted?.options ?: defaultAiTaskOptions()) }
    var optionsLoaded by remember { mutableStateOf(false) }
    var optionsTouched by remember { mutableStateOf(false) }
    var intent by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<AiReplyResult?>(null) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var requestJob by remember { mutableStateOf<Job?>(null) }
    var requestToken by remember { mutableIntStateOf(0) }

    fun isActive(): Boolean = latestEnabled && visible.value && !latestPreparing &&
        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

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
            if (event == Lifecycle.Event.ON_STOP) cancelRequest()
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
            result = null
            error = ""
            optionsTouched = false
        }
    }

    LaunchedEffect(enabled, preparing) {
        if (!enabled || preparing) {
            cancelRequest()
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
                val snapshot = loadAiConfiguration(vault).tasks.getValue(AiTask.REPLY)
                val selection = snapshot.selection
                if (selection == null) {
                    LoadedReplyConfig(null, null, null, 0L)
                } else {
                    val engine = selection.first.withModel(selection.second)
                    val opts = snapshot.options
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
            // Preserve accepted content while failing closed in request/apply verification.
            cancelRequest()
            error = "无法读取 AI 服务配置，请稍后重试"
            return@LaunchedEffect
        }
        if (config == null) error = ""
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

    fun startRequest() {
        val cfg = config ?: return
        try { validateAiMailInput(latestSubject, latestBody, intent) }
        catch (_: IllegalArgumentException) { error = "主题最多 2000 字、正文最多 60000 字；未发送内容"; return }
        if (!isActive() || loadingConfig || running) return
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
        requestJob = scope.launch {
            val generation = cfg.generation
            try {
                if (token != requestToken) return@launch
                if (!isActive()) return@launch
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
                        error = "AI 服务配置已变化，请重试"
                        reloadEpoch++
                    }
                    return@launch
                }
                if (token != requestToken || !isActive() ||
                    config?.key != cfg.key || aiSummaryGeneration() != generation ||
                    latestContextKey != snapContext || latestSubject != snapSubject || latestBody != snapBody ||
                    intent != snapIntent || options != snapOptions
                ) return@launch
                val text = withContext(Dispatchers.IO) {
                    requestAiMail(cfg.engine, AiTask.REPLY, snapSubject, snapBody, snapIntent, snapOptions)
                }
                if (token != requestToken) return@launch
                if (!isActive()) return@launch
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
                if (token == requestToken && isActive() && config?.key == cfg.key &&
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

    fun matches(current: AiReplyResult): Boolean = aiReplySnapshotMatches(
        AiReplySnapshot(current.contextKey, current.subject, current.body, current.intent, current.options),
        AiReplySnapshot(latestContextKey, latestSubject, latestBody, intent, options),
    )

    fun applyResult() {
        val current = result ?: return
        if (!isActive()) return
        if (!matches(current)) {
            result = null
            error = "邮件内容、回复意图或选项已变化，请重新生成"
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
                if (token != requestToken || !isActive() || result != current ||
                    !matches(current) || config?.key != current.configKey ||
                    aiSummaryGeneration() != current.generation
                ) return@launch
                if (!verified) {
                    result = null
                    error = "AI 服务配置已变化，请重新生成"
                    reloadEpoch++
                    return@launch
                }
                latestOnApply(current.text)
                visible.value = false
                result = null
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

    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (showPreparing) "正在准备邮件内容…"
                else aiReplyDisclosure(currentConfig?.engine?.name ?:
                    accepted?.selection?.first?.name?.takeIf { loadingConfig || error.isNotBlank() }, contextDescription),
            kind = CouiTextKind.ItemSummary,
            color = palette.onSurfaceVariant,
        )

        if (currentConfig == null &&
            (showLoadingConfig || error.isNotBlank() || !loadingConfig ||
                (accepted != null && accepted.selection == null))) {
            T(
                s = when {
                    error.isNotBlank() -> error
                    showLoadingConfig -> "正在读取 AI 服务配置…"
                    else -> "尚未配置 AI 服务，请先在设置中添加服务。"
                },
                n = 14,
                c = palette.onSurfaceVariant,
                m = Modifier.fillMaxWidth(),
                lines = 4,
            )
        }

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

        if (running || currentResult == null) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (running) {
                    T("正在生成回复草稿…", 14, c = palette.onSurfaceVariant, lines = 2)
                    Action("取消生成", modifier = Modifier.fillMaxWidth()) {
                        cancelRequest()
                        error = "已取消生成，可重试。"
                    }
                } else {
                    Action(
                        label = if (error.isNotBlank()) "重试" else "生成回复",
                        enabled = enabled && !preparing && currentConfig != null && !loadingConfig,
                        primary = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) { startRequest() }
                    if (currentConfig == null && error.isNotBlank()) {
                        Action("重试读取配置", enabled = enabled && !loadingConfig, modifier = Modifier.fillMaxWidth()) {
                            reloadEpoch++
                        }
                    }
                }
            }
        }

        if (currentResult != null) {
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

        if (currentResult != null && !running) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                        enabled = enabled && !preparing && currentConfig != null && !loadingConfig,
                        modifier = Modifier.weight(1f),
                    ) { startRequest() }
                }
                Action(
                    label = "写入正文",
                    enabled = enabled && !preparing && currentConfig != null && !loadingConfig,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                ) { applyResult() }
            }
        }
        if (error.isNotBlank() && currentConfig != null) {
            T(error, 13, c = palette.onSurfaceVariant, m = Modifier.fillMaxWidth(), lines = 4)
        }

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
}
