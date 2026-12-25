package app.shixin.mail

import java.util.Locale

internal enum class ExportMethod { IMAGE, EML }

internal enum class EmlPhase { IDLE, WORKING, DONE, FAILED, CANCELLED }

internal const val EXPORT_SELECTION_INVALID_NOTICE = "导出内容或翻译语言已变化，原自定义选区已失效，请重新选择范围"
internal const val EXPORT_SELECTION_MISSING_NOTICE = "请先选择自定义截取范围后再生成长图"
internal const val EXPORT_BODY_NOT_LOADED_NOTICE = "邮件正文尚未加载，暂不能生成长图；仍可直接导出原始邮件 EML"
internal const val EXPORT_CUSTOM_TRANSLATION_UNAVAILABLE_NOTICE =
    "当前所选内容无可用译文，暂不能选择自定义截取范围；请先选择原文，或先在阅读页完成翻译"

/** Structured selection binding context; compared by fields (never parsed from delimited strings). */
internal data class ExportSelectionContext(
    val mailIdentity: Long,
    val language: String,
    val engine: String,
    val content: ExportContent,
    val translationVersion: String,
    val accountGeneration: String = "",
    val sourceVersion: String = "",
)

internal data class ExportSourceStamp(
    val uid: Long,
    val slot: Int,
    val accountGeneration: String,
    val bodyLength: Int,
    val bodyHash: Int,
    val htmlLength: Int,
    val htmlHash: Int,
)

/** O(1) amortized on JVM/ART (String caches hashCode); never joins or scans body/html per recomposition. */
internal fun exportSourceStamp(
    mail: Letter,
    accountGeneration: String,
): ExportSourceStamp = ExportSourceStamp(
    uid = mail.uid,
    slot = mail.slot,
    accountGeneration = accountGeneration,
    bodyLength = mail.body?.length ?: -1,
    bodyHash = mail.body?.hashCode() ?: 0,
    htmlLength = mail.html?.length ?: -1,
    htmlHash = mail.html?.hashCode() ?: 0,
)

internal fun exportSourceStampChanged(previous: ExportSourceStamp?, current: ExportSourceStamp): Boolean =
    previous != null && previous != current

internal fun exportCustomSelectionMatchesContext(
    selectionContext: ExportSelectionContext?,
    currentContext: ExportSelectionContext,
): Boolean {
    if (selectionContext == null) return false
    if (selectionContext.mailIdentity != currentContext.mailIdentity ||
        selectionContext.accountGeneration != currentContext.accountGeneration ||
        selectionContext.content != currentContext.content ||
        selectionContext.sourceVersion != currentContext.sourceVersion
    ) return false
    if (currentContext.content == ExportContent.ORIGINAL) return true
    return selectionContext.engine == currentContext.engine &&
        selectionContext.language == currentContext.language &&
        selectionContext.translationVersion == currentContext.translationVersion
}

internal fun exportCustomContentBlockReason(
    mailBodyLoaded: Boolean,
    content: ExportContent,
    checkingTranslation: Boolean,
    translationAvailable: Boolean,
    translationReason: String,
): String? = when {
    !mailBodyLoaded -> EXPORT_BODY_NOT_LOADED_NOTICE
    content == ExportContent.ORIGINAL -> null
    checkingTranslation -> "正在检查译文…"
    !translationAvailable -> translationReason.ifBlank { EXPORT_CUSTOM_TRANSLATION_UNAVAILABLE_NOTICE }
    else -> null
}

/** ORIGINAL drafts/selections are immune to translation progress, language/engine, and cache refreshes. */
internal fun exportDraftContextStillValid(
    draftContext: ExportSelectionContext,
    currentContext: ExportSelectionContext,
): Boolean = exportCustomSelectionMatchesContext(draftContext, currentContext)

/** In-flight EML must land in CANCELLED (retryable) or IDLE when cancelled without resetting. */
internal fun exportEmlPhaseAfterCancel(
    phase: EmlPhase,
    resetToIdle: Boolean,
    hadActiveJob: Boolean,
): EmlPhase = when {
    resetToIdle -> EmlPhase.IDLE
    phase == EmlPhase.WORKING || hadActiveJob -> EmlPhase.CANCELLED
    else -> phase
}

/**
 * Re-generate / retry always use the latest request snapshot when [startBlockReason] allows;
 * returns null request when blocked so callers never fall back to manager's old lastRequest.
 */
internal fun <T> exportFreshImageStartRequest(
    config: ExportConfig,
    state: ExportSheetUiState,
    currentContext: ExportSelectionContext,
    mailBodyLoaded: Boolean,
    checkingTranslation: Boolean,
    contentWarning: String?,
    buildRequest: (ExportConfig) -> T,
): T? {
    val block = exportImageStartBlockReason(
        state = state.copy(config = config),
        currentContext = currentContext,
        mailBodyLoaded = mailBodyLoaded,
        checkingTranslation = checkingTranslation,
        contentWarning = contentWarning,
    )
    if (block != null) return null
    val safeConfig = if (config.scope == ExportScope.CUSTOM) config else config.copy(selection = null)
    return buildRequest(safeConfig)
}

/** Pure state for the export panel; range draft is kept outside and only committed on confirm. */
internal data class ExportSheetUiState(
    val method: ExportMethod = ExportMethod.IMAGE,
    val config: ExportConfig = ExportConfig(),
    val selectionInvalid: Boolean = false,
    val selectionNotice: String? = null,
    val selectionContext: ExportSelectionContext? = null,
)

/** Monotonic request tokens so stale callbacks never overwrite a newer run or a closed sheet. */
internal class ExportRequestGate {
    private var sequence: Long = 0L
    private var active: Long = 0L

    fun next(): Long {
        sequence += 1L
        active = sequence
        return active
    }

    fun invalidate() {
        sequence += 1L
        active = sequence
    }

    fun isCurrent(token: Long): Boolean = token == active && token > 0L
}

internal fun exportContentLabel(content: ExportContent): String = when (content) {
    ExportContent.ORIGINAL -> "原文"
    ExportContent.TRANSLATED -> "译文"
    ExportContent.BILINGUAL -> "双语（原文 + 译文）"
}

internal fun exportScopeSummary(config: ExportConfig, selectionValid: Boolean): String = when (config.scope) {
    ExportScope.FULL -> "完整邮件"
    ExportScope.BODY -> "仅邮件正文"
    ExportScope.CUSTOM ->
        if (selectionValid && config.selection != null) "自定义截取范围" else "自定义（待选范围）"
}

internal fun exportDynamicSummary(config: ExportConfig, selectionValid: Boolean): String =
    "输出格式：PNG · 导出范围：${exportScopeSummary(config, selectionValid)} · 内容：${exportContentLabel(config.content)}"

internal fun exportSelectionValidBasic(sel: ExportSelection, config: ExportConfig): Boolean {
    if (!sel.start.isFinite() || !sel.end.isFinite() || sel.end <= sel.start) return false
    if (sel.content != null && sel.content != config.content) return false
    return true
}

internal fun exportCustomSelectionUsable(
    state: ExportSheetUiState,
    currentContext: ExportSelectionContext,
): Boolean {
    if (state.config.scope != ExportScope.CUSTOM || state.selectionInvalid) return false
    val sel = state.config.selection ?: return false
    if (!exportSelectionValidBasic(sel, state.config)) return false
    if (currentContext.content != ExportContent.ORIGINAL && sel.language != null && sel.language.isNotBlank() &&
        !bilingualLanguageMatches(sel.language, currentContext.language)
    ) return false
    return exportCustomSelectionMatchesContext(state.selectionContext, currentContext)
}

internal fun exportSheetChangeContent(state: ExportSheetUiState, content: ExportContent): ExportSheetUiState {
    if (state.config.content == content) return state
    val customActive = state.config.scope == ExportScope.CUSTOM
    // Never silently fall back to FULL: keep CUSTOM scope, invalidate selection and prompt reselect.
    return state.copy(
        config = state.config.copy(content = content, selection = null),
        selectionInvalid = customActive,
        selectionNotice = if (customActive) EXPORT_SELECTION_INVALID_NOTICE else null,
        selectionContext = if (customActive) null else state.selectionContext,
    )
}

internal fun exportSheetContextChanged(
    state: ExportSheetUiState,
    currentContext: ExportSelectionContext,
): ExportSheetUiState {
    if (state.config.scope != ExportScope.CUSTOM) {
        return if (state.config.selection != null || state.selectionInvalid) {
            state.copy(config = state.config.copy(selection = null), selectionInvalid = false, selectionNotice = null)
        } else state
    }
    if (!state.selectionInvalid && state.config.selection != null &&
        exportCustomSelectionUsable(state, currentContext)
    ) return state
    // Already invalidated for this exact context: do not recreate notice state on every recomposition.
    if (state.selectionInvalid && state.config.selection == null &&
        state.selectionNotice != null && state.selectionContext == null
    ) return state
    return state.copy(
        config = state.config.copy(selection = null),
        selectionInvalid = true,
        selectionNotice = EXPORT_SELECTION_INVALID_NOTICE,
        selectionContext = null,
    )
}

internal fun exportSheetChooseFixedScope(state: ExportSheetUiState, scope: ExportScope): ExportSheetUiState {
    require(scope != ExportScope.CUSTOM) { "CUSTOM scope must go through draft confirmation" }
    return state.copy(
        config = state.config.copy(scope = scope, selection = null),
        selectionInvalid = false,
        selectionNotice = null,
        selectionContext = null,
    )
}

/** Only called from ExportRangePage.onConfirm after caller re-checks context equality. */
internal fun exportSheetConfirmCustomSelection(
    state: ExportSheetUiState,
    selection: ExportSelection,
    currentContext: ExportSelectionContext,
): ExportSheetUiState {
    require(exportSelectionValidBasic(selection, state.config.copy(scope = ExportScope.CUSTOM))) {
        "Invalid export selection"
    }
    return state.copy(
        config = state.config.copy(scope = ExportScope.CUSTOM, selection = selection),
        selectionInvalid = false,
        selectionNotice = null,
        selectionContext = currentContext,
    )
}

/** Cancel/dismiss of range draft: state is returned untouched (never writes selection). */
internal fun exportSheetCancelCustomDraft(state: ExportSheetUiState): ExportSheetUiState = state

internal fun exportSheetChangeQuality(state: ExportSheetUiState, quality: ExportQuality): ExportSheetUiState =
    state.copy(config = state.config.copy(quality = quality))

internal fun exportSheetChangeShowLogo(state: ExportSheetUiState, showLogo: Boolean): ExportSheetUiState =
    state.copy(config = state.config.copy(showLogo = showLogo))

/**
 * Returns null when generation is allowed. When content is TRANSLATED/BILINGUAL and translation is
 * available, contentWarning is null -> returns null (never falls back to no-translation reason).
 */
internal fun exportImageStartBlockReason(
    state: ExportSheetUiState,
    currentContext: ExportSelectionContext,
    mailBodyLoaded: Boolean,
    checkingTranslation: Boolean,
    contentWarning: String?,
): String? {
    if (!mailBodyLoaded) return EXPORT_BODY_NOT_LOADED_NOTICE
    if (state.config.scope == ExportScope.CUSTOM &&
        !exportCustomSelectionUsable(state, currentContext)
    ) {
        return state.selectionNotice?.takeIf { it.isNotBlank() } ?: EXPORT_SELECTION_MISSING_NOTICE
    }
    if (state.config.content != ExportContent.ORIGINAL) {
        if (checkingTranslation) return "正在检查译文…"
        if (contentWarning != null) {
            return contentWarning.takeIf { it.isNotBlank() } ?: EXPORT_NO_TRANSLATION_REASON
        }
    }
    return null
}

/**
 * Local-only reader bilingual switch eligibility. Strictly read-only: never touches translation
 * jobs, request keys or translation state. Only complete Google / complete AI results qualify.
 */
internal fun readerBilingualSwitchAvailable(
    pageActive: Boolean,
    bodyLoaded: Boolean,
    googleActive: Boolean,
    aiActive: Boolean,
    googlePlan: GooglePlan?,
    googleResult: GoogleResult?,
    aiPlan: TextPlan?,
    aiValues: List<String>?,
    aiComplete: Boolean,
    aiSkipped: Boolean,
    googleError: String,
    aiError: String,
): Boolean {
    if (!pageActive || !bodyLoaded || (!googleActive && !aiActive)) return false
    if (googleActive && googlePlan != null && googleResult != null) {
        return googleError.isEmpty() && bilingualGoogleComplete(googlePlan, googleResult)
    }
    if (aiActive) {
        val p = aiPlan ?: return false
        val v = aiValues ?: return false
        return !aiSkipped && aiError.isEmpty() && aiComplete && bilingualAiValuesValid(p, v)
    }
    return false
}

internal fun readerBilingualPlainSafely(
    original: String,
    googlePlan: GooglePlan?,
    googleResult: GoogleResult?,
    aiPlan: TextPlan?,
    aiValues: List<String>?,
): String? = runCatching {
    readerBilingualPlain(original, googlePlan, googleResult, aiPlan, aiValues)
}.getOrNull()

internal fun formatExportFileSize(bytes: Long): String {
    if (bytes < 0L) return "大小未知"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}
