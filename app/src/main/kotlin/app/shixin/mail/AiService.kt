package app.shixin.mail

import org.json.JSONObject

internal enum class AiTask(val key: String) {
    TRANSLATION("translation"),
    SUMMARY("summary"),
    REPLY("reply"),
}

internal data class AiTaskOptions(
    val length: String = "standard",
    val language: String = "简体中文",
    val tone: String = "natural",
)

internal const val AI_DEFAULT_MODEL_KEY = "ai-default-model"
internal const val AI_DEFAULT_THINKING_KEY = "ai-default-thinking"
internal const val AI_SETTINGS_MIGRATION_KEY = "ai-settings-migration"
private const val AI_SETTINGS_MIGRATION_VERSION = "1"
private const val AI_SELECTION_FOLLOW = "follow"
private const val AI_LEGACY_SELECTION_KEY = "ai-legacy-translation-model"
private const val AI_SETTINGS_OWNER = "app"

internal fun aiTaskSelectionKey(task: AiTask): String = "ai-task-${task.key}-selection"
internal fun aiTaskOptionsKey(task: AiTask): String = "ai-task-${task.key}-options"

internal val AI_OPTION_LENGTHS = listOf("short", "standard", "detailed")
internal val AI_OPTION_TONES = listOf("natural", "formal", "friendly", "concise")
internal val AI_TASK_LANGUAGE_OPTIONS = TRANSLATION_LANGUAGES + listOf("跟随原文", "跟随原邮件")

internal fun normalizeAiTaskOptions(options: AiTaskOptions): AiTaskOptions {
    val length = when (options.length.trim().lowercase()) {
        "short", "brief", "concise", "简洁", "简短" -> "short"
        "detailed", "long", "full", "详细" -> "detailed"
        "standard", "medium", "normal", "适中", "标准" -> "standard"
        else -> "standard"
    }
    val tone = when (options.tone.trim().lowercase()) {
        "natural", "自然" -> "natural"
        "formal", "professional", "正式" -> "formal"
        "friendly", "warm", "友好", "亲切" -> "friendly"
        "concise", "direct", "简洁", "直接" -> "concise"
        else -> "natural"
    }
    val language = options.language.trim().takeIf { it in AI_TASK_LANGUAGE_OPTIONS } ?: "简体中文"
    return AiTaskOptions(length = length, language = language, tone = tone)
}

internal fun encodeAiTaskOptions(options: AiTaskOptions): String {
    val normalized = normalizeAiTaskOptions(options)
    return JSONObject()
        .put("v", 1)
        .put("length", normalized.length)
        .put("language", normalized.language)
        .put("tone", normalized.tone)
        .toString()
}

internal fun parseAiTaskOptions(raw: String?): AiTaskOptions {
    if (raw.isNullOrBlank()) return AiTaskOptions()
    return runCatching {
        val obj = JSONObject(raw)
        normalizeAiTaskOptions(
            AiTaskOptions(
                length = obj.optString("length", "standard"),
                language = obj.optString("language", "简体中文"),
                tone = obj.optString("tone", "natural"),
            )
        )
    }.getOrDefault(AiTaskOptions())
}

internal sealed interface AiSelectionState {
    data object Missing : AiSelectionState
    data object Follow : AiSelectionState
    data class Explicit(val engineId: String, val model: String) : AiSelectionState
    data object Invalid : AiSelectionState
}

internal fun encodeAiSelection(engineId: String, model: String): String {
    val id = engineId.trim()
    val cleanedModel = model.trim()
    require(id.isNotEmpty() && id.length <= 200 && id.none(Char::isISOControl)) { "请选择有效的服务" }
    require(
        cleanedModel.isNotEmpty() && cleanedModel.length <= 240 && cleanedModel.none(Char::isISOControl)
    ) { "请选择有效的模型" }
    return id + "\u0000" + cleanedModel
}

internal fun parseAiSelectionState(raw: String?): AiSelectionState {
    if (raw == null) return AiSelectionState.Missing
    if (raw == AI_SELECTION_FOLLOW) return AiSelectionState.Follow
    if (raw.isBlank()) return AiSelectionState.Invalid
    val separator = raw.indexOf('\u0000')
    if (separator <= 0 || separator >= raw.length - 1) return AiSelectionState.Invalid
    val engineId = raw.substring(0, separator).trim()
    val model = raw.substring(separator + 1).trim()
    if (engineId.isEmpty() || engineId.length > 200 || engineId.any(Char::isISOControl)) {
        return AiSelectionState.Invalid
    }
    if (model.isEmpty() || model.length > 240 || model.any(Char::isISOControl)) {
        return AiSelectionState.Invalid
    }
    return AiSelectionState.Explicit(engineId, model)
}

// Exact legacy translation model priority: saved model, then provider default, then first model.
private fun legacyModelPriority(engine: Engine, savedModel: String?): String? =
    savedModel?.trim()?.takeIf { it.isNotBlank() && it in engine.models }
        ?: engine.model.takeIf { it.isNotBlank() && it in engine.models }
        ?: engine.models.firstOrNull { it.isNotBlank() }

/**
 * Strict resolution for new AI default and explicit per-task selections. Any saved explicit
 * provider/model that no longer exists fails closed instead of switching providers.
 * The first-provider fallback is only used when there is no saved reference at all.
 */
internal fun resolveAiSelection(
    engines: List<Engine>,
    savedRaw: String?,
    thinking: String,
    allowFirstFallback: Boolean = true,
): Pair<Engine, String>? {
    val normalizedThinking = normalizeThinking(thinking)
    return when (val state = parseAiSelectionState(savedRaw)) {
        AiSelectionState.Missing -> {
            if (!allowFirstFallback) return null
            val engine = engines.firstOrNull() ?: return null
            val model = legacyModelPriority(engine, null) ?: return null
            engine.withModel(model, normalizedThinking) to model
        }
        is AiSelectionState.Explicit -> {
            val engine = engines.firstOrNull { it.id == state.engineId } ?: return null
            val model = state.model.takeIf { it in engine.models } ?: return null
            engine.withModel(model, normalizedThinking) to model
        }
        else -> null
    }
}

/**
 * Legacy translation keeps its old saved model priority and thinking, but an explicitly saved
 * provider id that no longer exists still fails closed rather than switching providers.
 */
internal fun resolveLegacyTranslationSelection(
    engines: List<Engine>,
    legacyRaw: String?,
    thinking: String,
): Pair<Engine, String>? {
    val normalizedThinking = normalizeThinking(thinking)
    return when (val state = parseAiSelectionState(legacyRaw)) {
        AiSelectionState.Missing -> {
            val engine = engines.firstOrNull() ?: return null
            val model = legacyModelPriority(engine, null) ?: return null
            engine.withModel(model, normalizedThinking) to model
        }
        is AiSelectionState.Explicit -> {
            val engine = engines.firstOrNull { it.id == state.engineId } ?: return null
            val model = legacyModelPriority(engine, state.model) ?: return null
            engine.withModel(model, normalizedThinking) to model
        }
        else -> null
    }
}

internal fun resolveAiTaskSelection(
    engines: List<Engine>,
    task: AiTask,
    taskRaw: String?,
    legacyRaw: String?,
    legacyThinking: String,
    defaultRaw: String?,
    defaultThinking: String,
    translationThinkingOverride: String? = null,
): Pair<Engine, String>? {
    val translationThinking = normalizeThinking(translationThinkingOverride ?: defaultThinking)
    fun defaultSelection(thinking: String) = resolveAiSelection(
        engines, defaultRaw, thinking, allowFirstFallback = true
    )
    val state = parseAiSelectionState(taskRaw)
    return when (task) {
        AiTask.TRANSLATION -> when (state) {
            AiSelectionState.Missing ->
                resolveLegacyTranslationSelection(engines, legacyRaw, legacyThinking)
            AiSelectionState.Follow -> defaultSelection(translationThinking)
            is AiSelectionState.Explicit ->
                resolveAiSelection(engines, taskRaw, translationThinking, allowFirstFallback = false)
            AiSelectionState.Invalid -> null
        }
        AiTask.SUMMARY, AiTask.REPLY -> when (state) {
            AiSelectionState.Missing, AiSelectionState.Follow -> defaultSelection(defaultThinking)
            is AiSelectionState.Explicit ->
                resolveAiSelection(engines, taskRaw, defaultThinking, allowFirstFallback = false)
            AiSelectionState.Invalid -> null
        }
    }
}

internal fun aiTaskFollowsDefaultState(task: AiTask, taskRaw: String?): Boolean {
    val state = parseAiSelectionState(taskRaw)
    return when (task) {
        AiTask.TRANSLATION -> state == AiSelectionState.Follow
        AiTask.SUMMARY, AiTask.REPLY ->
            state == AiSelectionState.Missing || state == AiSelectionState.Follow
    }
}

private fun readAiSetting(vault: LocalVault, key: String): String? =
    vault.read(AI_SETTINGS_OWNER, LocalVault.SETTINGS, key)

private fun writeAiSetting(vault: LocalVault, key: String, value: String) {
    vault.write(AI_SETTINGS_OWNER, LocalVault.SETTINGS, key, value)
}

/**
 * One-time, atomic and idempotent copy of the legacy translation default into the new shared
 * AI settings. Legacy translation keys are only read here and are never modified.
 */
private fun ensureAiSettingsMigrated(vault: LocalVault) {
    purgeLegacyAiSummaryCache(vault)
    if (readAiSetting(vault, AI_SETTINGS_MIGRATION_KEY) == AI_SETTINGS_MIGRATION_VERSION) return
    vault.atomic {
        if (readAiSetting(vault, AI_SETTINGS_MIGRATION_KEY) != AI_SETTINGS_MIGRATION_VERSION) {
            if (readAiSetting(vault, AI_DEFAULT_MODEL_KEY).isNullOrBlank()) {
                val legacySelection = readAiSetting(vault, TRANSLATION_MODEL_KEY)
                if (!legacySelection.isNullOrBlank()) {
                    writeAiSetting(vault, AI_DEFAULT_MODEL_KEY, legacySelection)
                }
            }
            if (readAiSetting(vault, AI_DEFAULT_THINKING_KEY).isNullOrBlank()) {
                val legacyThinking = readAiSetting(vault, TRANSLATION_THINKING_KEY)
                if (!legacyThinking.isNullOrBlank()) {
                    writeAiSetting(
                        vault,
                        AI_DEFAULT_THINKING_KEY,
                        normalizeThinking(legacyThinking),
                    )
                }
            }
            writeAiSetting(vault, AI_SETTINGS_MIGRATION_KEY, AI_SETTINGS_MIGRATION_VERSION)
        }
    }
}

internal fun loadAiDefaultThinking(vault: LocalVault): String =
    loadAiConfiguration(vault).defaultThinking

internal fun saveAiDefaultThinking(vault: LocalVault, value: String) {
    ensureAiSettingsMigrated(vault)
    writeAiSetting(vault, AI_DEFAULT_THINKING_KEY, normalizeThinking(value))
}

internal fun loadAiDefaultSelection(vault: LocalVault): Pair<Engine, String>? =
    loadAiConfiguration(vault).defaultSelection

internal fun saveAiDefaultSelection(vault: LocalVault, engineId: String, model: String) {
    ensureAiSettingsMigrated(vault)
    writeAiSetting(vault, AI_DEFAULT_MODEL_KEY, encodeAiSelection(engineId, model))
}

internal fun loadAiTaskSelection(vault: LocalVault, task: AiTask): Pair<Engine, String>? =
    loadAiConfiguration(vault).tasks.getValue(task).selection

internal fun saveAiTaskSelection(
    vault: LocalVault,
    task: AiTask,
    engineId: String?,
    model: String?,
) {
    ensureAiSettingsMigrated(vault)
    val value = if (engineId == null && model == null) {
        AI_SELECTION_FOLLOW
    } else {
        require(engineId != null && model != null) { "服务与模型需同时选择或同时跟随默认" }
        encodeAiSelection(engineId, model)
    }
    writeAiSetting(vault, aiTaskSelectionKey(task), value)
}

internal fun aiTaskFollowsDefault(vault: LocalVault, task: AiTask): Boolean =
    loadAiConfiguration(vault).tasks.getValue(task).followsDefault

internal fun loadAiTaskOptions(vault: LocalVault, task: AiTask): AiTaskOptions =
    loadAiConfiguration(vault).tasks.getValue(task).options

internal fun saveAiTaskOptions(vault: LocalVault, task: AiTask, options: AiTaskOptions) {
    ensureAiSettingsMigrated(vault)
    writeAiSetting(vault, aiTaskOptionsKey(task), encodeAiTaskOptions(options))
}

/** Immutable, process-local configuration only. Never holds generated text or mailbox data. */
internal data class AiTaskConfiguration(
    val followsDefault: Boolean,
    val selection: Pair<Engine, String>?,
    val options: AiTaskOptions,
)

internal data class AiConfigurationSnapshot(
    val engines: List<Engine>,
    val defaultSelection: Pair<Engine, String>?,
    val defaultThinking: String,
    val tasks: Map<AiTask, AiTaskConfiguration>,
    val translationStyle: String?,
    val translationPrompt: String?,
    val readerTranslationEngine: String,
    val translationTaskRaw: String?,
    val translationThinkingRaw: String?,
)

private object AiConfigurationSnapshotKey

// No DB, KeyStore or contended monitor access from composition. Display only.
internal fun peekAiConfiguration(vault: LocalVault): AiConfigurationSnapshot? =
    vault.configurationMemory.peek(AiConfigurationSnapshotKey)

internal fun loadAiConfiguration(vault: LocalVault): AiConfigurationSnapshot =
    vault.configurationMemory.locked {
        val first = vault.configurationMemory.read(AiConfigurationSnapshotKey) {
            readAiConfiguration(vault)
        }
        // A first migration/pin changes revision reentrantly and deliberately cannot publish.
        // Re-read once after commit so subsequent entry points can immediately peek the snapshot.
        if (peekAiConfiguration(vault) != null) first
        else vault.configurationMemory.read(AiConfigurationSnapshotKey) {
            // Normally all decrypted rows are already warm; failures still propagate, never default.
            readAiConfiguration(vault)
        }
    }

private fun readAiConfiguration(vault: LocalVault): AiConfigurationSnapshot {
    ensureAiSettingsMigrated(vault)
    val engines = Engine.readStored(vault)
    var defaultRaw = readAiSetting(vault, AI_DEFAULT_MODEL_KEY)
    val thinking = normalizeThinking(readAiSetting(vault, AI_DEFAULT_THINKING_KEY).orEmpty())
    val defaultSelection = resolveAiSelection(engines, defaultRaw, thinking, allowFirstFallback = true)
    if (defaultRaw == null && defaultSelection != null) {
        defaultRaw = encodeAiSelection(defaultSelection.first.id, defaultSelection.second)
        writeAiSetting(vault, AI_DEFAULT_MODEL_KEY, defaultRaw)
    }
    val old = readAiSetting(vault, TRANSLATION_MODEL_KEY)
    val pinned = readAiSetting(vault, AI_LEGACY_SELECTION_KEY)
    val legacyRaw = old ?: pinned ?: resolveLegacyTranslationSelection(engines, null, "default")?.let {
        encodeAiSelection(it.first.id, it.second).also { value ->
            writeAiSetting(vault, AI_LEGACY_SELECTION_KEY, value)
        }
    }
    val rawLegacyThinking = readAiSetting(vault, TRANSLATION_THINKING_KEY)
    val legacyThinking = normalizeThinking(rawLegacyThinking.orEmpty())
    val tasks = AiTask.entries.associateWith { task ->
        val taskRaw = readAiSetting(vault, aiTaskSelectionKey(task))
        val optionsRaw = readAiSetting(vault, aiTaskOptionsKey(task))
        AiTaskConfiguration(
            followsDefault = aiTaskFollowsDefaultState(task, taskRaw),
            selection = resolveAiTaskSelection(
                engines, task, taskRaw, legacyRaw, legacyThinking, defaultRaw, thinking,
                rawLegacyThinking?.let(::normalizeThinking)?.takeIf { it != "default" },
            ),
            options = if (optionsRaw == null && task == AiTask.REPLY) {
                AiTaskOptions(language = "跟随原邮件")
            } else parseAiTaskOptions(optionsRaw),
        )
    }
    return AiConfigurationSnapshot(
        engines, defaultSelection, thinking, tasks,
        translationStyle = readAiSetting(vault, TRANSLATION_STYLE_KEY),
        translationPrompt = readAiSetting(vault, TRANSLATION_PROMPT_KEY),
        readerTranslationEngine = readAiSetting(vault, READER_TRANSLATION_ENGINE_KEY)
            ?.takeIf { it == "ai" } ?: "google",
        translationTaskRaw = readAiSetting(vault, aiTaskSelectionKey(AiTask.TRANSLATION)),
        translationThinkingRaw = rawLegacyThinking,
    )
}

internal const val AI_SUMMARY_KIND = "ai-summary"
internal const val AI_SUMMARY_PURGE_KEY = "ai-summary-cache-purge"
internal const val AI_SUMMARY_PURGE_VERSION = "1"

/** One-time local upgrade policy, kept pure so rollback and re-entry can be tested. */
internal fun migrateLegacyAiSummaryCache(
    readMarker: () -> String?,
    transaction: (() -> Unit) -> Unit,
    deleteLegacyKind: () -> Unit,
    writeMarker: (String) -> Unit,
) {
    if (readMarker() == AI_SUMMARY_PURGE_VERSION) return
    transaction {
        if (readMarker() != AI_SUMMARY_PURGE_VERSION) {
            deleteLegacyKind()
            writeMarker(AI_SUMMARY_PURGE_VERSION)
        }
    }
}

/** AI/translation local settings loads reach this before the existing migration early return.
 * Only obsolete summaries are removed; the version marker commits in the same transaction.
 * No network, content decryption, account removal, or other-kind deletion is performed.
 */
private fun purgeLegacyAiSummaryCache(vault: LocalVault) = migrateLegacyAiSummaryCache(
    readMarker = { readAiSetting(vault, AI_SUMMARY_PURGE_KEY) },
    transaction = { action -> vault.atomic(action) },
    deleteLegacyKind = {
        vault.writableDatabase.delete("local_data", "kind=?", arrayOf(AI_SUMMARY_KIND))
    },
    writeMarker = { version -> writeAiSetting(vault, AI_SUMMARY_PURGE_KEY, version) },
)

private val AiSummaryLock = Any()
private var aiSummaryGenerationValue = 0L

internal fun aiSummaryGeneration(): Long = synchronized(AiSummaryLock) { aiSummaryGenerationValue }

/**
 * Always acquire configurationMemory before AiSummaryLock, including when verification
 * re-enters the configuration loader. Hold both only for validation/short DB work, never network.
 * Account removal shares AiSummaryLock, so a deleted owner's translation cannot reappear.
 */
internal fun withAiTranslationBoundary(
    vault: LocalVault,
    generation: Long,
    ensureActive: () -> Unit,
    verifyConfiguration: () -> Unit,
    commit: () -> Unit = {},
) = vault.configurationMemory.locked {
    synchronized(AiSummaryLock) {
        commitTranslationIfCurrent(generation, { aiSummaryGenerationValue }, ensureActive,
            verifyConfiguration, commit)
    }
}

internal fun removeAiAccountData(vault: LocalVault, owner: String): Int = vault.configurationMemory.locked {
    synchronized(AiSummaryLock) {
        aiSummaryGenerationValue++
        vault.writableDatabase.delete("local_data", "owner=?", arrayOf(owner))
    }
}

internal fun clearAiSummaries(vault: LocalVault) {
    vault.configurationMemory.locked {
        synchronized(AiSummaryLock) {
            aiSummaryGenerationValue++
            // Dedicated kind only: never touch accounts, settings, drafts, translations or other kinds.
            vault.writableDatabase.delete("local_data", "kind=?", arrayOf(AI_SUMMARY_KIND))
        }
    }
}
