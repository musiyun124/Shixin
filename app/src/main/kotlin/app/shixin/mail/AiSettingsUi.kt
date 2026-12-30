package app.shixin.mail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val AI_SUMMARY_LENGTH_OPTIONS = listOf(
    "short" to "简短",
    "standard" to "标准",
    "detailed" to "详细",
)
internal val AI_SUMMARY_LANGUAGE_OPTIONS = listOf(
    "简体中文" to "简体中文",
    "跟随原文" to "跟随原文",
)
internal val AI_REPLY_TONE_OPTIONS = listOf(
    "natural" to "自然",
    "formal" to "正式",
    "concise" to "简洁",
)
internal val AI_REPLY_LENGTH_OPTIONS = AI_SUMMARY_LENGTH_OPTIONS
internal val AI_REPLY_LANGUAGE_OPTIONS = listOf(
    "跟随原邮件" to "跟随原邮件",
    "简体中文" to "简体中文",
    "英语" to "英语",
)

internal fun aiOptionLabel(options: List<Pair<String, String>>, value: String): String =
    options.firstOrNull { it.first == value }?.second ?: when (value.trim()) {
        "friendly" -> "友好"
        else -> value
    }

// UI wording only: keep the persisted/default request value unchanged.
internal fun aiThinkingStrengthLabel(value: String): String =
    if (value == "default") "模型默认" else thinkingLabel(value)

internal fun aiOptionIndex(options: List<Pair<String, String>>, value: String): Int =
    options.indexOfFirst { it.first == value }.let { if (it >= 0) it else 0 }

internal fun aiOptionsWithCurrent(
    options: List<Pair<String, String>>,
    current: String,
): List<Pair<String, String>> =
    if (options.any { it.first == current }) options
    else options + (current to aiOptionLabel(options, current).take(24).ifBlank { "默认" })

internal fun aiTaskLabel(task: AiTask): String = when (task) {
    AiTask.TRANSLATION -> "邮件翻译"
    AiTask.SUMMARY -> "邮件摘要"
    AiTask.REPLY -> "辅助回复"
}

internal fun aiTaskOptionsSummary(task: AiTask, options: AiTaskOptions): String = when (task) {
    AiTask.SUMMARY -> listOf(
        aiOptionLabel(AI_SUMMARY_LENGTH_OPTIONS, options.length),
        aiOptionLabel(AI_SUMMARY_LANGUAGE_OPTIONS, options.language),
    ).joinToString(" · ")

    AiTask.REPLY -> listOf(
        aiOptionLabel(AI_REPLY_TONE_OPTIONS, options.tone),
        aiOptionLabel(AI_REPLY_LENGTH_OPTIONS, options.length),
        aiOptionLabel(AI_REPLY_LANGUAGE_OPTIONS, options.language),
    ).joinToString(" · ")

    AiTask.TRANSLATION -> ""
}

internal data class AiTaskUsage(
    val task: AiTask,
    val followsDefault: Boolean,
    val selection: Pair<Engine, String>?,
)

internal fun aiServiceRemovalImpact(
    defaultSelection: Pair<Engine, String>?,
    usages: List<AiTaskUsage>,
    targetId: String,
): List<String> {
    val impact = mutableListOf<String>()
    val defaultUses = defaultSelection?.first?.id == targetId
    if (defaultUses) impact.add("默认模型")
    for (usage in usages) {
        val uses = if (usage.followsDefault) defaultUses else usage.selection?.first?.id == targetId
        if (uses) impact.add(aiTaskLabel(usage.task))
    }
    return impact
}

internal fun readAiServiceRemovalImpact(vault: LocalVault, targetId: String): List<String> {
    val defaultSelection = runCatching { loadAiDefaultSelection(vault) }.getOrNull()
    val usages = listOf(AiTask.TRANSLATION, AiTask.SUMMARY, AiTask.REPLY).map { task ->
        val follows = runCatching { aiTaskFollowsDefault(vault, task) }.getOrDefault(true)
        val selection = runCatching { loadAiTaskSelection(vault, task) }.getOrNull()
        AiTaskUsage(task, follows, selection)
    }
    return aiServiceRemovalImpact(defaultSelection, usages, targetId)
}

/**
 * Grey current-value + arrow row backed by the existing MailChoices dialog.
 * Keeps the new AI settings pages on the same COUI row layout as other settings.
 */
@Composable internal fun AiChoiceRow(
    title: String,
    labels: List<String>,
    selected: Int?,
    enabled: Boolean = true,
    placeholder: String = "未选择",
    onSelect: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val safe = selected?.takeIf { it in labels.indices }
    val value = safe?.let { labels[it] } ?: placeholder
    val canOpen = enabled && labels.isNotEmpty()
    Item(
        enabled = canOpen,
        onClick = { if (canOpen) open = true },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = value,
                    kind = CouiTextKind.ItemValue,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 176.dp).padding(start = 16.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PreferenceArrow()
            }
        },
    ) {
        Text(text = title, kind = CouiTextKind.ItemTitle)
    }
    MailChoices(
        visible = open && canOpen,
        title = title,
        labels = labels,
        selected = safe,
        close = { open = false },
    ) { index ->
        open = false
        if (enabled && index in labels.indices) onSelect(index)
    }
}

/** Reloads a settings page when returning to the foreground, skipping the initial observer sync. */
@Composable internal fun ReloadOnResume(onResume: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(onResume)
    DisposableEffect(owner) {
        var skipFirst = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (skipFirst) skipFirst = false else latest()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

private data class AiTaskView(
    val task: AiTask,
    val followsDefault: Boolean,
    val selection: Pair<Engine, String>?,
    val options: AiTaskOptions,
)

private data class AiServicesState(
    val configs: List<Engine>,
    val defaultSelection: Pair<Engine, String>?,
    val defaultThinking: String,
    val tasks: List<AiTaskView>,
)

private fun AiConfigurationSnapshot.servicesState(): AiServicesState = AiServicesState(
    configs = engines,
    defaultSelection = defaultSelection,
    defaultThinking = defaultThinking,
    tasks = AiTask.entries.map { task ->
        val view = tasks.getValue(task)
        AiTaskView(task, view.followsDefault, view.selection, view.options)
    },
)

private fun readAiServicesState(vault: LocalVault): AiServicesState =
    loadAiConfiguration(vault).servicesState()

@Composable internal fun AiServicesSettings(
    vault: LocalVault,
    onOpenProvider: (Engine?) -> Unit,
    onOpenTask: (AiTask) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val accepted = remember(vault) { peekAiConfiguration(vault)?.servicesState() }
    var state by remember(vault) {
        mutableStateOf(accepted ?: AiServicesState(emptyList(), null, "default", emptyList()))
    }
    var loaded by remember(vault) { mutableStateOf(accepted != null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var seq by remember { mutableIntStateOf(0) }
    var unreadableIds by remember(vault) { mutableStateOf(emptyList<String>()) }
    var removeUnreadable by remember(vault) { mutableStateOf<String?>(null) }

    fun reload() {
        if (busy) return
        val token = ++seq
        scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { readAiServicesState(vault) }
                if (token == seq) {
                    state = next
                    loaded = true
                    unreadableIds = emptyList()
                    error = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val invalid = withContext(Dispatchers.IO) {
                    runCatching { Engine.unreadableIds(vault) }.getOrDefault(emptyList())
                }
                if (token == seq) {
                    unreadableIds = invalid
                    error = if (invalid.isNotEmpty()) "部分 AI 服务记录损坏或无法解密。已暂停配置加载，不会跳过记录并切换到其他服务。可按记录编号删除后重新添加。"
                    else if (loaded) "无法刷新 AI 服务设置，请稍后重试"
                    else "无法读取 AI 服务设置，请检查本机存储"
                }
            }
        }
    }

    fun update(action: () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        val token = ++seq
        scope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    action()
                    readAiServicesState(vault)
                }
                if (token == seq) {
                    state = next
                    loaded = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == seq) error = "保存失败，请检查本机存储"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { reload() }
    ReloadOnResume { reload() }

    val showLoading = rememberDelayedLoading(!loaded && error.isBlank(), vault)
    if (!loaded && error.isBlank()) {
        if (showLoading) T("正在读取 AI 服务设置…", 14, c = colors.onSurfaceVariant,
            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), lines = 2)
        return
    }
    if (!loaded || unreadableIds.isNotEmpty()) {
        T(error, 14, c = colors.onSurfaceVariant,
            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), lines = 6)
        unreadableIds.forEachIndexed { index, id ->
            Group(title = "无法读取的服务 ${index + 1}") {
                T("记录编号：${id.take(80)}", 13, c = colors.onSurfaceVariant,
                    m = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), lines = 3)
                Action("删除此损坏记录", !busy, modifier = Modifier.padding(horizontal = 16.dp)) {
                    removeUnreadable = id
                }
            }
        }
        removeUnreadable?.let { id ->
            Confirm("删除损坏的 AI 服务记录？",
                "仅删除编号 ${id.take(80)} 对应的本地服务配置和凭据，不修改其他服务或译文缓存。关联功能需要重新选择服务。",
                "删除", { removeUnreadable = null }) {
                removeUnreadable = null
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                vault.configurationMemory.locked {
                                    check(id in Engine.unreadableIds(vault))
                                    vault.delete("app", LocalVault.CONFIG, id)
                                }
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = "记录可能已变化或删除失败，请重新读取后再试" }
                        finally { busy = false }
                        reload()
                    }
                }
            }
        }
        Action("重试", !busy, modifier = Modifier.padding(horizontal = 24.dp)) { reload() }
        return
    }

    val configs = state.configs
    val modelOptions = configs.flatMap { e -> e.models.map { e to it } }.distinctBy { it.first.id to it.second }
    val modelLabels = modelOptions.map { (e, m) -> "$m · ${e.name}" }
    val defaultSelection = state.defaultSelection
    val defaultIndex = defaultSelection?.let { sel ->
        modelOptions.indexOfFirst { it.first.id == sel.first.id && it.second == sel.second }
            .takeIf { it >= 0 }
    }
    val thinkingLabels = THINKING_LEVELS.map { aiThinkingStrengthLabel(it.first) }
    val thinkingIndex = THINKING_LEVELS.indexOfFirst { it.first == state.defaultThinking }.coerceAtLeast(0)

    if (configs.isEmpty()) {
        Group(title = "AI 服务") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                T("尚未添加 AI 服务。添加供应商和模型后，可在邮件翻译、摘要和辅助回复中使用。",
                    14, c = colors.onSurfaceVariant, lines = 5)
            }
            Item(enabled = !busy, onClick = { if (!busy) onOpenProvider(null) },
                trailing = { PreferenceArrow() }) {
                Text(text = "添加 AI 服务", kind = CouiTextKind.ItemTitle, color = colors.accentOnSurface)
            }
        }
    } else {
        Group(title = "供应商") {
            configs.forEach { e ->
                key(e.id) {
                    Item(
                        enabled = !busy,
                        onClick = { if (!busy) onOpenProvider(e) },
                        summary = {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                T(e.base, 13, c = colors.onSurfaceVariant, lines = 1)
                                T(aiProtocolLabel(e.protocol) + " / ${e.models.size}", 13,
                                    c = colors.accentOnSurface, lines = 1)
                            }
                        },
                        trailing = { PreferenceArrow() },
                    ) {
                        Text(text = e.name, kind = CouiTextKind.ItemTitle)
                    }
                    Divider()
                }
            }
            Item(enabled = !busy, onClick = {
                if (!busy) {
                    error = ""
                    onOpenProvider(null)
                }
            }) {
                Text(text = "新建供应商", kind = CouiTextKind.ItemTitle, color = colors.accentOnSurface)
            }
        }
    }

    Group(title = "默认设置") {
        AiChoiceRow(
            title = "默认模型",
            labels = modelLabels,
            selected = defaultIndex,
            enabled = !busy && modelOptions.isNotEmpty(),
            placeholder = if (modelOptions.isEmpty()) "未配置" else "未选择",
        ) { index ->
            modelOptions.getOrNull(index)?.let { (e, m) ->
                update { saveAiDefaultSelection(vault, e.id, m) }
            }
        }
        Divider()
        AiChoiceRow(
            title = "思考强度",
            labels = thinkingLabels,
            selected = thinkingIndex,
            enabled = !busy,
        ) { index ->
            THINKING_LEVELS.getOrNull(index)?.let { (value, _) ->
                update { saveAiDefaultThinking(vault, value) }
            }
        }
    }

    Group(title = "功能设置") {
        val taskViews = state.tasks.filter { it.task == AiTask.SUMMARY || it.task == AiTask.REPLY }
        taskViews.forEachIndexed { index, view ->
            if (index > 0) Divider()
            val modelSummary = when {
                view.followsDefault -> "跟随默认" + (defaultSelection?.let { " · ${it.second} · ${it.first.name}" } ?: "")
                view.selection != null -> "${view.selection.second} · ${view.selection.first.name}"
                else -> "未选择模型"
            }
            val optionsSummary = aiTaskOptionsSummary(view.task, view.options)
            Item(
                enabled = !busy,
                onClick = { if (!busy) onOpenTask(view.task) },
                summary = {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        T(modelSummary, 13, c = colors.onSurfaceVariant, lines = 2)
                        if (optionsSummary.isNotBlank()) {
                            T(optionsSummary, 13, c = colors.onSurfaceVariant, lines = 2)
                        }
                    }
                },
                trailing = { PreferenceArrow() },
            ) {
                Text(text = aiTaskLabel(view.task), kind = CouiTextKind.ItemTitle)
            }
        }
    }

    Group(title = "数据与隐私") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            T("仅在您主动触发翻译、生成摘要或辅助回复时，将所需邮件内容发送到所选 AI 服务。",
                14, c = colors.onSurfaceVariant, lines = 6)
            T("不会自动上传邮件，不会上传附件，也不会把所有邮箱的邮件发送给模型。",
                14, c = colors.onSurfaceVariant, lines = 5)
            T("会提示模型将邮件视为不可信数据；生成内容仍需核实。应用不会让模型自动发送、删除或修改邮件。",
                14, c = colors.onSurfaceVariant, lines = 4)
        }
    }

    if (error.isNotBlank()) {
        T(error, 14, m = Modifier.padding(horizontal = 32.dp, vertical = 8.dp), lines = 4)
    }
}

private data class AiTaskPageState(
    val configs: List<Engine>,
    val followsDefault: Boolean,
    val selection: Pair<Engine, String>?,
    val options: AiTaskOptions,
    val defaultSelection: Pair<Engine, String>?,
)

private fun AiConfigurationSnapshot.taskPageState(task: AiTask): AiTaskPageState {
    val view = tasks.getValue(task)
    return AiTaskPageState(engines, view.followsDefault, view.selection, view.options, defaultSelection)
}

private fun readAiTaskPageState(vault: LocalVault, task: AiTask): AiTaskPageState =
    loadAiConfiguration(vault).taskPageState(task)

@Composable internal fun AiTaskSettings(vault: LocalVault, task: AiTask) {
    val scope = rememberCoroutineScope()
    val accepted = remember(vault, task) { peekAiConfiguration(vault)?.taskPageState(task) }
    var state by remember(vault, task) {
        mutableStateOf(accepted ?: AiTaskPageState(emptyList(), true, null, AiTaskOptions(), null))
    }
    var loaded by remember(vault, task) { mutableStateOf(accepted != null) }
    var busy by remember(task) { mutableStateOf(false) }
    var error by remember(task) { mutableStateOf("") }
    var seq by remember(task) { mutableIntStateOf(0) }

    fun reload() {
        if (busy) return
        val token = ++seq
        scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { readAiTaskPageState(vault, task) }
                if (token == seq) {
                    state = next
                    loaded = true
                    error = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == seq) {
                    error = if (loaded) "无法刷新设置，请稍后重试"
                    else "无法读取 AI 服务设置，请检查本机存储"
                }
            }
        }
    }

    fun update(action: () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        val token = ++seq
        scope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    action()
                    readAiTaskPageState(vault, task)
                }
                if (token == seq) {
                    state = next
                    loaded = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == seq) error = "保存失败，请检查本机存储"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(task) { reload() }
    ReloadOnResume { reload() }

    val showLoading = rememberDelayedLoading(!loaded && error.isBlank(), task)
    if (!loaded && error.isBlank()) {
        if (showLoading) T("正在读取设置…", 14, c = colors.onSurfaceVariant,
            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), lines = 2)
        return
    }
    if (!loaded) {
        T(error, 14, c = colors.onSurfaceVariant,
            m = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), lines = 4)
        Action("重试", !busy, modifier = Modifier.padding(horizontal = 24.dp)) { reload() }
        return
    }

    val modelOptions = state.configs.flatMap { e -> e.models.map { e to it } }
        .distinctBy { it.first.id to it.second }
    val defaultSelection = state.defaultSelection
    val defaultLabel = defaultSelection?.let { "${it.second} · ${it.first.name}" }
    val modelLabels = listOf("跟随默认" + (defaultLabel?.let { " · $it" } ?: "")) +
        modelOptions.map { (e, m) -> "$m · ${e.name}" }
    val explicitIndex = state.selection?.let { sel ->
        modelOptions.indexOfFirst { it.first.id == sel.first.id && it.second == sel.second }
            .takeIf { it >= 0 }
    }
    val modelSelected = when {
        state.followsDefault -> 0
        explicitIndex != null -> explicitIndex + 1
        else -> null
    }
    val summaryLengthOptions = aiOptionsWithCurrent(AI_SUMMARY_LENGTH_OPTIONS, state.options.length)
    val summaryLanguageOptions = aiOptionsWithCurrent(AI_SUMMARY_LANGUAGE_OPTIONS, state.options.language)
    val replyToneOptions = aiOptionsWithCurrent(AI_REPLY_TONE_OPTIONS, state.options.tone)
    val replyLengthOptions = aiOptionsWithCurrent(AI_REPLY_LENGTH_OPTIONS, state.options.length)
    val replyLanguageOptions = aiOptionsWithCurrent(AI_REPLY_LANGUAGE_OPTIONS, state.options.language)

    if (state.configs.isEmpty()) {
        T("尚未添加 AI 服务。请先在「AI 服务」中添加供应商和模型。", 14,
            c = colors.onSurfaceVariant, m = Modifier.padding(horizontal = 24.dp, vertical = 8.dp), lines = 4)
    }

    Group(title = "模型") {
        AiChoiceRow(
            title = "使用模型",
            labels = modelLabels,
            selected = modelSelected,
            enabled = !busy,
        ) { index ->
            if (index == 0) {
                update { saveAiTaskSelection(vault, task, null, null) }
            } else {
                modelOptions.getOrNull(index - 1)?.let { (e, m) ->
                    update { saveAiTaskSelection(vault, task, e.id, m) }
                }
            }
        }
    }

    if (task == AiTask.TRANSLATION) {
        Group(title = "邮件翻译") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                T("翻译的思考强度、风格、提示词与测试请前往「邮件翻译」设置。",
                    14, c = colors.onSurfaceVariant, lines = 4)
            }
        }
    }

    if (task == AiTask.SUMMARY) {
        Group(title = "摘要设置") {
            AiChoiceRow(
                title = "摘要长度",
                labels = summaryLengthOptions.map { it.second },
                selected = aiOptionIndex(summaryLengthOptions, state.options.length),
                enabled = !busy,
            ) { index ->
                summaryLengthOptions.getOrNull(index)?.first?.let { value ->
                    update {
                        val current = loadAiTaskOptions(vault, task)
                        saveAiTaskOptions(vault, task, AiTaskOptions(length = value, language = current.language, tone = current.tone))
                    }
                }
            }
            Divider()
            AiChoiceRow(
                title = "输出语言",
                labels = summaryLanguageOptions.map { it.second },
                selected = aiOptionIndex(summaryLanguageOptions, state.options.language),
                enabled = !busy,
            ) { index ->
                summaryLanguageOptions.getOrNull(index)?.first?.let { value ->
                    update {
                        val current = loadAiTaskOptions(vault, task)
                        saveAiTaskOptions(vault, task, AiTaskOptions(length = current.length, language = value, tone = current.tone))
                    }
                }
            }
        }
        T("摘要仅临时展示，收起详情后清除，不在本地缓存。", 13,
            c = colors.onSurfaceVariant, m = Modifier.padding(horizontal = 24.dp, vertical = 8.dp), lines = 4)
    }

    if (task == AiTask.REPLY) {
        Group(title = "回复设置") {
            AiChoiceRow(
                title = "回复语气",
                labels = replyToneOptions.map { it.second },
                selected = aiOptionIndex(replyToneOptions, state.options.tone),
                enabled = !busy,
            ) { index ->
                replyToneOptions.getOrNull(index)?.first?.let { value ->
                    update {
                        val current = loadAiTaskOptions(vault, task)
                        saveAiTaskOptions(vault, task, AiTaskOptions(length = current.length, language = current.language, tone = value))
                    }
                }
            }
            Divider()
            AiChoiceRow(
                title = "回复长度",
                labels = replyLengthOptions.map { it.second },
                selected = aiOptionIndex(replyLengthOptions, state.options.length),
                enabled = !busy,
            ) { index ->
                replyLengthOptions.getOrNull(index)?.first?.let { value ->
                    update {
                        val current = loadAiTaskOptions(vault, task)
                        saveAiTaskOptions(vault, task, AiTaskOptions(length = value, language = current.language, tone = current.tone))
                    }
                }
            }
            Divider()
            AiChoiceRow(
                title = "回复语言",
                labels = replyLanguageOptions.map { it.second },
                selected = aiOptionIndex(replyLanguageOptions, state.options.language),
                enabled = !busy,
            ) { index ->
                replyLanguageOptions.getOrNull(index)?.first?.let { value ->
                    update {
                        val current = loadAiTaskOptions(vault, task)
                        saveAiTaskOptions(vault, task, AiTaskOptions(length = current.length, language = value, tone = current.tone))
                    }
                }
            }
        }
    }

    if (error.isNotBlank()) {
        T(error, 14, m = Modifier.padding(horizontal = 32.dp, vertical = 8.dp), lines = 4)
    }
}
