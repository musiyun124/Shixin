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

internal const val EML_MAX_SIZE_INFO_NOTICE = "单封原始邮件上限 16 MiB（16 MB），超大附件邮件请前往网页邮箱下载"
internal const val EML_MANUAL_SAVE_INFO_NOTICE = "当前仅显示已加载的邮件信息；点击「下载」后才会下载并写入 Download/拾信"

/**
 * Pure explicit-save gate for original EML export. Selecting EML never produces a save token;
 * only an explicit Save click with [beginExplicitSave] returning non-null may fetch and write.
 * Tokens make late callbacks after cancel / close / mail switch harmless.
 */
internal data class EmlSaveUiState(
    val phase: EmlPhase = EmlPhase.IDLE,
    val token: Long = 0L,
    val error: String? = null,
    val savedName: String? = null,
    val savedBytes: Long? = null,
) {
    val working: Boolean get() = phase == EmlPhase.WORKING
}

internal class EmlSaveController {
    private val gate = ExportRequestGate()
    var state: EmlSaveUiState = EmlSaveUiState()
        private set

    /** Selecting EML shows info only and resets any previous EML run. Returns no download token. */
    fun selectEmlInfo(): EmlSaveUiState {
        gate.invalidate()
        state = EmlSaveUiState()
        return state
    }

    /** Leaving EML or closing the sheet cancels and clears everything so nothing leaks to another view. */
    fun leaveEml(): EmlSaveUiState {
        gate.invalidate()
        state = EmlSaveUiState()
        return state
    }

    /** Guarded by an explicit button click. Null means do NOT fetch or touch the file system. */
    fun beginExplicitSave(explicitSaveClicked: Boolean): Long? {
        if (!explicitSaveClicked || state.working) return null
        val token = gate.next()
        state = EmlSaveUiState(phase = EmlPhase.WORKING, token = token)
        return token
    }

    /** Cancels in-flight work; user-initiated cancel lands in CANCELLED so 重试下载 is offered. */
    fun cancel(userRequested: Boolean): Boolean {
        val wasWorking = state.working
        gate.invalidate()
        state = if (userRequested && (wasWorking || state.phase != EmlPhase.IDLE)) {
            state.copy(
                phase = EmlPhase.CANCELLED,
                token = 0L,
                error = "已取消下载，可点击重试下载",
                savedName = null,
                savedBytes = null,
            )
        } else {
            EmlSaveUiState()
        }
        return wasWorking
    }

    /** True only for the still-current explicit save; caller must also re-check sheet visibility/mode. */
    fun onSuccess(token: Long, name: String, bytes: Long): Boolean {
        if (!gate.isCurrent(token) || state.token != token || !state.working) return false
        state = state.copy(
            phase = EmlPhase.DONE,
            error = null,
            savedName = name,
            savedBytes = bytes,
        )
        return true
    }

    fun onFailure(token: Long, message: String, cancelled: Boolean = false): Boolean {
        if (!gate.isCurrent(token) || state.token != token) return false
        state = state.copy(
            phase = if (cancelled) EmlPhase.CANCELLED else EmlPhase.FAILED,
            token = 0L,
            error = message.ifBlank { "原始邮件下载失败，请稍后重试" },
            savedName = null,
            savedBytes = null,
        )
        return true
    }

    fun reset() {
        gate.invalidate()
        state = EmlSaveUiState()
    }
}

/**
 * Metadata-only size probe state for the original-mail panel.
 *
 * Opening the panel for a mail whose cached `rawSize` is still null asks the server once for
 * `RFC822.SIZE` (IMAP) or `sizeEstimate` (Gmail, labelled 约). This is display metadata only: it
 * never starts a download, never writes a file and never shares anything. A single probe is in
 * flight at a time; closing the panel, switching method or switching mail cancels it, and a late
 * result for a stale token is ignored.
 */
internal data class EmlSizeUiState(
    val loading: Boolean = false,
    val bytes: Long? = null,
    val approx: Boolean = false,
    val failed: Boolean = false,
) {
    val settled: Boolean get() = bytes != null || failed
}

internal class EmlSizeController {
    private val gate = ExportRequestGate()
    var state: EmlSizeUiState = EmlSizeUiState()
        private set

    /**
     * Returns a probe token, or null when no probe may run: the size is already known, a probe is
     * already running, or a previous probe already answered (success or failure) for this mail.
     */
    fun begin(alreadyKnown: Boolean): Long? {
        if (alreadyKnown || state.loading || state.settled) return null
        val token = gate.next()
        state = EmlSizeUiState(loading = true)
        return token
    }

    /** True only for the still-current probe; the caller then persists the size to the cache. */
    fun onLoaded(token: Long, bytes: Long, approx: Boolean): Boolean {
        if (!gate.isCurrent(token) || !state.loading) return false
        state = if (bytes > 0L) {
            EmlSizeUiState(bytes = bytes, approx = approx)
        } else {
            EmlSizeUiState(failed = true)
        }
        return bytes > 0L
    }

    /** Failure, no network or no usable account: fall back to 下载时获取 and do not retry by itself. */
    fun onFailed(token: Long): Boolean {
        if (!gate.isCurrent(token) || !state.loading) return false
        state = EmlSizeUiState(failed = true)
        return true
    }

    /** Leaving the panel or switching mail/method cancels the probe and forgets its result. */
    fun reset() {
        gate.invalidate()
        state = EmlSizeUiState()
    }
}

/**
 * Height budget for compact export panel & preview, in dp. COUI 17.0.1 facts accounted for:
 * - BottomSheet drag handle is fixed 16dp (CouiSheetDefaults.handleHeight); we pass titleContent=null
 *   so SheetToolbar's 11dp top + 24dp vertical padding and 50dp min toolbar do NOT apply.
 * - BottomSheet's outer content Column applies windowInsetsPadding(navigationBars.bottom) INSIDE
 *   sheetHeight, so we reserve 24dp here and never double-pad navigationBars in content.
 * - COUI Switch outer modifier has sizeIn(minWidth=48.dp, minHeight=48.dp), so logo row budgets 48dp.
 * - COUI Button enforces defaultMinSize(minHeight=44.dp); compact buttons budget 44dp (or custom 44dp CTA).
 * - Text rows use explicit compact lineHeight (17/14sp) instead of fontPadding-heavy defaults.
 */
internal data class ExportCompactBudget(
    val sheetHeightDp: Float,
    val fixedTopDp: Float,
    val imageOptionsDp: Float,
    val footerDp: Float,
    val estimatedTotalDp: Float,
    val screenFraction: Float,
)

internal const val EXPORT_COMPACT_SHEET_FRACTION = 0.73f
internal const val EXPORT_COMPACT_MAX_FRACTION = 0.94f
internal const val EXPORT_FOOTER_MAX_PULL_NAV_DP = 32f
internal const val EXPORT_SHEET_MIN_HEIGHT_DP = 260f

internal fun exportCompactBudget(
    screenHeightDp: Float,
    fontScale: Float = 1f,
    hasBlockNotice: Boolean = true,
): ExportCompactBudget {
    val safeScreen = screenHeightDp.takeIf { it.isFinite() && it > 0f } ?: 915f
    val scaleExtra = if (fontScale > 1f) (fontScale - 1f).coerceIn(0f, 1.5f) * 180f else 0f
    val handleDp = 16f
    val customHeaderDp = 50f // max(25+2+14=41 text col, 38 close btn) + 1 top + 6 bottom padding
    val methodBlockDp = 46f * 2f + 6f + 4f + 4f // two 46dp cards + 6dp gap + 4dp card pad + 4dp spacer = 106dp
    val fixedTopDp = handleDp + customHeaderDp + methodBlockDp // 172dp

    // Middle (vertically scrollable if ever needed): label(4+16+5=25) + content pills 34 + hint(4+15+3=22)
    // + divider(4+1+6=11) + label 21 + 3 scope rows (3*36=108) + divider 11 + label 21 + quality 34 + switch row 48 + bottom 4.
    // The component sum is 339dp, but the real rendered middle block on the test device
    // (1264x2780, density 2.9744) measures ~310dp: the old budget over-reserved ~29dp, which the
    // weight(1f, fill = true) body showed as empty space between the content and the pinned footer.
    // exportMeasuredSheetHeightDp() replaces this estimate with the measured content height at runtime.
    val imageOptionsDp = 310f
    // Footer pinned outside scroll: vpad 12 + gaps + (optional 15dp reason) + 27dp banner + 44dp CTA.
    val footerDp = (if (hasBlockNotice) 110f else 89f)
    val navBarAllowanceDp = 24f
    val estimatedTotalDp = fixedTopDp + imageOptionsDp + footerDp + navBarAllowanceDp + scaleExtra

    val maxAllowed = minOf(safeScreen * EXPORT_COMPACT_MAX_FRACTION, (safeScreen - 28f).coerceAtLeast(320f))
    // Content-adaptive: never pad the sheet to a fixed fraction of the screen just because it is tall.
    val target = minOf(maxAllowed, maxOf(320f, estimatedTotalDp)).coerceAtLeast(minOf(320f, maxAllowed))
    return ExportCompactBudget(
        sheetHeightDp = target,
        fixedTopDp = fixedTopDp,
        imageOptionsDp = imageOptionsDp,
        footerDp = footerDp,
        estimatedTotalDp = estimatedTotalDp,
        screenFraction = target / safeScreen,
    )
}

/**
 * Natural height of the original-mail panel (no fixed 73% screen padding).
 * Header + method cards + local metadata card + footer are measured separately from the
 * long-image options, so the buttons sit right below the info instead of at the screen bottom.
 */
internal fun exportEmlCompactHeightDp(
    screenHeightDp: Float,
    fontScale: Float = 1f,
    phase: EmlPhase = EmlPhase.IDLE,
): Float {
    val safeScreen = screenHeightDp.takeIf { it.isFinite() && it > 0f } ?: 915f
    val scaleExtra = if (fontScale > 1f) (fontScale - 1f).coerceIn(0f, 1.5f) * 180f else 0f
    val fixedTopDp = 16f + 50f + 46f * 2f + 6f + 4f + 4f
    // Info card measured ~182dp on the test device (the old 214dp left ~32dp of empty space under
    // the card); WORKING adds the "正在下载…" line + progress bar (~36dp).
    val infoDp = if (phase == EmlPhase.WORKING) 218f else 182f
    // Single-button footer: 4dp top + 44dp button + 8dp bottom = 56dp. DONE / FAILED / CANCELLED
    // add one 15dp notice line plus a 6dp gap = 77dp.
    val footerDp = if (phase == EmlPhase.IDLE || phase == EmlPhase.WORKING) 56f else 77f
    val natural = fixedTopDp + infoDp + footerDp + 24f + scaleExtra
    val maxAllowed = minOf(safeScreen * EXPORT_COMPACT_MAX_FRACTION, (safeScreen - 28f).coerceAtLeast(320f))
    return minOf(maxAllowed, maxOf(260f, natural))
}

/**
 * Content-adaptive sheet height built from runtime-measured heights instead of the static budget.
 *
 * [measuredTopDp] is the compact header + method cards block, [measuredBodyDp] the natural height
 * of the scrollable options/info body (measured inside `verticalScroll`, so it is the full content
 * height and not the viewport) and [measuredFooterDp] the true pinned footer height (the reported
 * height plus the footer pull). COUI's BottomSheet reserves [navBarInsetDp] inside `sheetHeight`.
 *
 * Returns 0f while any measurement is missing/invalid so callers keep the static budget for the
 * first frame and never oscillate: the measured body height does not depend on the sheet height,
 * and when the content is taller than the screen cap the sheet simply stays capped and scrolls.
 */
internal fun exportMeasuredSheetHeightDp(
    measuredTopDp: Float,
    measuredBodyDp: Float,
    measuredFooterDp: Float,
    navBarInsetDp: Float,
    screenHeightDp: Float,
    footerPullDp: Float = 0f,
): Float {
    if (!measuredTopDp.isFinite() || !measuredBodyDp.isFinite() || !measuredFooterDp.isFinite()) return 0f
    if (measuredTopDp <= 0f || measuredBodyDp <= 0f || measuredFooterDp <= 0f) return 0f
    val safeScreen = screenHeightDp.takeIf { it.isFinite() && it > 0f } ?: 915f
    val nav = if (navBarInsetDp.isFinite() && navBarInsetDp > 0f) navBarInsetDp else 24f
    val natural = measuredTopDp + measuredBodyDp + measuredFooterDp + nav
    val maxAllowed = minOf(safeScreen * EXPORT_COMPACT_MAX_FRACTION, (safeScreen - 28f).coerceAtLeast(320f))
    val base = minOf(maxAllowed, maxOf(320f, natural))
    return exportSheetHeightDp(base, footerPullDp)
}

/**
 * Downward pull for every pinned footer inside the export BottomSheet.
 *
 * COUI 17.0.1 `BottomSheet` pads its content column with `WindowInsets.navigationBars.only(Bottom)`
 * (~24dp on the gesture-nav test device) and our footers add their own 8dp bottom padding, so the
 * lowest button floated ~32dp above the screen bottom. Pulling the footer down by exactly the
 * navigation-bar inset consumes that reserved strip and leaves the ~8dp padding visible.
 *
 * Three-button navigation is never pulled (its inset is ~40dp+, the buttons would sit in the
 * system button bar), so only gesture-navigation heights up to [EXPORT_FOOTER_MAX_PULL_NAV_DP]
 * are pulled. Non-finite / non-positive values pull nothing.
 */
internal fun exportFooterPullDp(navigationBarBottomDp: Float): Float = when {
    !navigationBarBottomDp.isFinite() -> 0f
    navigationBarBottomDp <= 0f -> 0f
    navigationBarBottomDp > EXPORT_FOOTER_MAX_PULL_NAV_DP -> 0f
    else -> navigationBarBottomDp
}

/**
 * Final height of a content-adaptive export panel whose pinned footer is pulled down by
 * [footerPullDp].
 *
 * `Modifier.exportFooterPull` reports `height - pull` and places the footer content `pull` lower, so
 * the sheet itself has to shrink by the same amount. Otherwise the sheet keeps its old height, the
 * scroll body above the footer absorbs the freed strip (weight fill = true) and the 24dp that used
 * to sit below the buttons reappears as a gap between the content and the buttons.
 *
 * The result never exceeds the base height and never drops below [EXPORT_SHEET_MIN_HEIGHT_DP]
 * (or the base height when the base is already shorter than that floor).
 */
internal fun exportSheetHeightDp(baseHeightDp: Float, footerPullDp: Float): Float {
    if (!baseHeightDp.isFinite() || baseHeightDp <= 0f) return 0f
    val pull = if (footerPullDp.isFinite() && footerPullDp > 0f) footerPullDp else 0f
    return (baseHeightDp - pull).coerceAtLeast(minOf(EXPORT_SHEET_MIN_HEIGHT_DP, baseHeightDp))
}
