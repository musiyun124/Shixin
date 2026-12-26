package app.shixin.mail

private var sheetAssertCount = 0

private fun expectSheet(cond: Boolean, msg: () -> Any = { "ExportSheetCheck assertion failed" }) {
    sheetAssertCount++
    if (!cond) {
        val line = Throwable().stackTrace.firstOrNull { it.methodName == "main" }?.lineNumber
        throw AssertionError("[line $line] ${msg()}")
    }
}

fun main() {
    val ctxOrig = ExportSelectionContext(42L, "简体中文", "google", ExportContent.ORIGINAL, "v1")
    val sel = ExportSelection(
        start = 120.0,
        end = 980.5,
        fingerprint = "fp1",
        firstPair = 2,
        lastPair = 8,
        language = "简体中文",
        content = ExportContent.ORIGINAL,
    )

    // Defaults match reference and requirements.
    val initial = ExportSheetUiState()
    expectSheet(initial.method == ExportMethod.IMAGE)
    expectSheet(initial.config.content == ExportContent.ORIGINAL)
    expectSheet(initial.config.quality == ExportQuality.HD)
    expectSheet(!initial.config.showLogo)
    expectSheet(initial.config.scope == ExportScope.FULL && initial.config.selection == null)
    expectSheet(
        exportDynamicSummary(initial.config, true) ==
            "输出格式：PNG · 导出范围：完整邮件 · 内容：原文"
    )

    // BODY scope summary and generate block on unloaded body.
    val bodyState = exportSheetChooseFixedScope(initial, ExportScope.BODY)
    expectSheet(
        exportDynamicSummary(bodyState.config, true) ==
            "输出格式：PNG · 导出范围：仅邮件正文 · 内容：原文"
    )
    expectSheet(
        exportImageStartBlockReason(bodyState, ctxOrig, mailBodyLoaded = false, checkingTranslation = false, contentWarning = null) ==
            EXPORT_BODY_NOT_LOADED_NOTICE
    )
    expectSheet(
        exportImageStartBlockReason(bodyState, ctxOrig, mailBodyLoaded = true, checkingTranslation = false, contentWarning = null) == null
    )

    // CUSTOM confirm, summary, and cancel-does-not-write.
    val customConfirmed = exportSheetConfirmCustomSelection(initial, sel, ctxOrig)
    expectSheet(customConfirmed.config.scope == ExportScope.CUSTOM)
    expectSheet(customConfirmed.config.selection == sel && !customConfirmed.selectionInvalid)
    expectSheet(exportCustomSelectionUsable(customConfirmed, ctxOrig))
    expectSheet(
        exportDynamicSummary(customConfirmed.config, true) ==
            "输出格式：PNG · 导出范围：自定义截取范围 · 内容：原文"
    )
    expectSheet(
        exportDynamicSummary(customConfirmed.config, false).contains("自定义（待选范围）")
    )
    val cancelled = exportSheetCancelCustomDraft(initial)
    expectSheet(cancelled == initial && cancelled.config.selection == null)
    expectSheet(exportSheetCancelCustomDraft(customConfirmed) == customConfirmed)

    // Quality and Logo changes must NOT clear confirmed selection.
    val hdChanged = exportSheetChangeQuality(customConfirmed, ExportQuality.STANDARD)
    expectSheet(hdChanged.config.selection == sel && hdChanged.config.scope == ExportScope.CUSTOM)
    expectSheet(exportCustomSelectionUsable(hdChanged, ctxOrig))
    val logoChanged = exportSheetChangeShowLogo(hdChanged, true)
    expectSheet(logoChanged.config.selection == sel && logoChanged.config.showLogo)
    expectSheet(exportCustomSelectionUsable(logoChanged, ctxOrig))

    // Content / language / translation version change invalidates selection and NEVER silently reverts scope to FULL.
    val contentChanged = exportSheetChangeContent(customConfirmed, ExportContent.BILINGUAL)
    expectSheet(contentChanged.config.scope == ExportScope.CUSTOM)
    expectSheet(contentChanged.config.selection == null && contentChanged.selectionInvalid)
    expectSheet(contentChanged.selectionNotice == EXPORT_SELECTION_INVALID_NOTICE)
    val ctxBi = ctxOrig.copy(content = ExportContent.BILINGUAL)
    expectSheet(
        exportImageStartBlockReason(contentChanged, ctxBi, mailBodyLoaded = true, checkingTranslation = false, contentWarning = null)
            == EXPORT_SELECTION_INVALID_NOTICE
    )
    // ORIGINAL selection ignores translation language/version changes; TRANSLATED selection still invalidates.
    val origLangKept = exportSheetContextChanged(customConfirmed, ctxOrig.copy(language = "英语"))
    expectSheet(origLangKept.config.scope == ExportScope.CUSTOM && origLangKept.config.selection == sel && !origLangKept.selectionInvalid)
    val customTransForLang = exportSheetConfirmCustomSelection(
        initial.copy(config = initial.config.copy(content = ExportContent.TRANSLATED)),
        sel.copy(content = ExportContent.TRANSLATED, language = "简体中文"),
        ctxOrig.copy(content = ExportContent.TRANSLATED, translationVersion = "v1"),
    )
    val ctxTransForLang = ctxOrig.copy(content = ExportContent.TRANSLATED, translationVersion = "v1")
    val langChanged = exportSheetContextChanged(customTransForLang, ctxTransForLang.copy(language = "英语"))
    expectSheet(langChanged.config.scope == ExportScope.CUSTOM && langChanged.config.selection == null && langChanged.selectionInvalid)
    val verChanged = exportSheetContextChanged(customTransForLang, ctxTransForLang.copy(translationVersion = "v2"))
    expectSheet(verChanged.config.scope == ExportScope.CUSTOM && verChanged.config.selection == null)
    // Reconciliation is idempotent (no recomposition loop).
    expectSheet(exportSheetContextChanged(langChanged, ctxTransForLang.copy(language = "英语")) == langChanged)

    // P0 regression: TRANSLATED / BILINGUAL with available translation (contentWarning = null) MUST NOT be blocked.
    val transContentState = exportSheetChangeContent(initial, ExportContent.TRANSLATED)
    expectSheet(
        exportImageStartBlockReason(transContentState, ctxOrig.copy(content = ExportContent.TRANSLATED), true, false, contentWarning = null) == null,
        { "TRANSLATED with contentWarning=null must be allowed to generate" },
    )
    val biContentState = exportSheetChangeContent(initial, ExportContent.BILINGUAL)
    expectSheet(
        exportImageStartBlockReason(biContentState, ctxBi, true, false, contentWarning = null) == null,
        { "BILINGUAL with contentWarning=null must be allowed to generate" },
    )
    // Negative controls: unavailable / checking / blank warning DO block.
    expectSheet(
        exportImageStartBlockReason(transContentState, ctxOrig, true, false, contentWarning = EXPORT_NO_TRANSLATION_REASON)
            == EXPORT_NO_TRANSLATION_REASON
    )
    expectSheet(
        exportImageStartBlockReason(transContentState, ctxOrig, true, true, contentWarning = null) == "正在检查译文…"
    )
    expectSheet(
        exportImageStartBlockReason(biContentState, ctxBi, true, false, contentWarning = "") == EXPORT_NO_TRANSLATION_REASON
    )

    // Draft / current context mismatch must not allow old selection usage.
    // (ORIGINAL selection is immune to translation language changes; check on TRANSLATED selection.)
    val oldCtxState = exportSheetConfirmCustomSelection(
        initial.copy(config = initial.config.copy(content = ExportContent.TRANSLATED)),
        sel.copy(content = ExportContent.TRANSLATED),
        ctxOrig.copy(content = ExportContent.TRANSLATED),
    )
    expectSheet(!exportCustomSelectionUsable(oldCtxState, ctxOrig.copy(content = ExportContent.TRANSLATED, language = "日语")))

    // ExportRequestGate de-duplication and stale-callback suppression.
    val gate = ExportRequestGate()
    val t1 = gate.next()
    expectSheet(gate.isCurrent(t1))
    val t2 = gate.next()
    expectSheet(!gate.isCurrent(t1) && gate.isCurrent(t2))
    gate.invalidate()
    expectSheet(!gate.isCurrent(t2))

    // Formatting helpers.
    expectSheet(formatExportFileSize(512L) == "512 B")
    expectSheet(formatExportFileSize(2048L) == "2.0 KB")
    expectSheet(formatExportFileSize(16L * 1024L * 1024L) == "16.00 MB")
    expectSheet(exportContentLabel(ExportContent.BILINGUAL) == "双语（原文 + 译文）")

    // Reader bilingual switch eligibility: pure read-only gating.
    expectSheet(
        !readerBilingualSwitchAvailable(false, true, true, false, null, null, null, null, false, false, "", "")
    )

    // ① EML cancel during exit animation: never leave WORKING stuck when sheet reopens within 380ms.
    expectSheet(
        exportEmlPhaseAfterCancel(EmlPhase.WORKING, resetToIdle = false, hadActiveJob = true) == EmlPhase.CANCELLED
    )
    expectSheet(
        exportEmlPhaseAfterCancel(EmlPhase.WORKING, resetToIdle = false, hadActiveJob = false) == EmlPhase.CANCELLED
    )
    expectSheet(
        exportEmlPhaseAfterCancel(EmlPhase.WORKING, resetToIdle = true, hadActiveJob = true) == EmlPhase.IDLE
    )
    expectSheet(
        exportEmlPhaseAfterCancel(EmlPhase.DONE, resetToIdle = false, hadActiveJob = false) == EmlPhase.DONE
    )

    // ② Regenerate / retry must validate via startBlockReason and build fresh request; keep CUSTOM.
    data class FakeReq(val tag: String, val cfg: ExportConfig)
    val freshCustomCfg = customConfirmed.config.copy(quality = ExportQuality.STANDARD, showLogo = true)
    val freshCustom = exportFreshImageStartRequest(
        config = freshCustomCfg,
        state = customConfirmed.copy(config = freshCustomCfg),
        currentContext = ctxOrig,
        mailBodyLoaded = true,
        checkingTranslation = false,
        contentWarning = null,
    ) { FakeReq("latest-snapshot", it) }
    expectSheet(freshCustom != null && freshCustom.tag == "latest-snapshot")
    expectSheet(freshCustom!!.cfg.scope == ExportScope.CUSTOM && freshCustom.cfg.selection == sel)
    expectSheet(freshCustom.cfg.quality == ExportQuality.STANDARD && freshCustom.cfg.showLogo)

    // Blocked CUSTOM (stale context / invalid selection) must return null so caller never starts old request.
    val changedSourceCtx = ctxOrig.copy(sourceVersion = "src-v2")
    expectSheet(
        exportFreshImageStartRequest(
            config = customConfirmed.config,
            state = customConfirmed,
            currentContext = changedSourceCtx,
            mailBodyLoaded = true,
            checkingTranslation = false,
            contentWarning = null,
        ) { FakeReq("should-not-run", it) } == null
    )
    // Non-CUSTOM must strip any leftover selection so old CUSTOM selection is never reused.
    val fullWithLeftoverSel = initial.copy(config = initial.config.copy(scope = ExportScope.FULL, selection = sel))
    val freshFull = exportFreshImageStartRequest(
        config = fullWithLeftoverSel.config,
        state = fullWithLeftoverSel,
        currentContext = ctxOrig,
        mailBodyLoaded = true,
        checkingTranslation = false,
        contentWarning = null,
    ) { FakeReq("fresh-full", it) }
    expectSheet(freshFull != null && freshFull.cfg.scope == ExportScope.FULL && freshFull.cfg.selection == null)

    // Retry when translation unavailable or body unloaded returns null (blocked), available returns fresh.
    val transCfg = ExportConfig(content = ExportContent.TRANSLATED, scope = ExportScope.FULL)
    expectSheet(
        exportFreshImageStartRequest(
            config = transCfg,
            state = ExportSheetUiState(config = transCfg),
            currentContext = ctxOrig.copy(content = ExportContent.TRANSLATED),
            mailBodyLoaded = true,
            checkingTranslation = false,
            contentWarning = EXPORT_NO_TRANSLATION_REASON,
        ) { FakeReq("no-trans", it) } == null
    )
    expectSheet(
        exportFreshImageStartRequest(
            config = transCfg,
            state = ExportSheetUiState(config = transCfg),
            currentContext = ctxOrig.copy(content = ExportContent.TRANSLATED),
            mailBodyLoaded = true,
            checkingTranslation = false,
            contentWarning = null,
        ) { FakeReq("has-trans", it) }?.tag == "has-trans"
    )

    // ③ loadKey / selectionContext cover same UID+slot new generation and body/html changes.
    val baseLetter = Letter(uid = 7L, from = "a@b", title = "t", time = 1L, unread = false, star = false, body = "aaaa", slot = 2, html = "<p>x</p>")
    val sameLenDiffBody = baseLetter.copy(body = "bbbb")
    val sameLenDiffHtml = baseLetter.copy(html = "<p>y</p>")
    val stamp1 = exportSourceStamp(baseLetter, "gen1")
    expectSheet(stamp1 == exportSourceStamp(baseLetter.copy(unread = true), "gen1")) // flags don't change body/html
    expectSheet(stamp1 != exportSourceStamp(sameLenDiffBody, "gen1"))
    expectSheet(stamp1 != exportSourceStamp(sameLenDiffHtml, "gen1"))
    expectSheet(stamp1 != exportSourceStamp(baseLetter, "gen2"))
    expectSheet(exportSourceStampChanged(stamp1, exportSourceStamp(sameLenDiffBody, "gen1")))
    expectSheet(!exportSourceStampChanged(stamp1, stamp1))

    val genCtxChanged = ctxOrig.copy(accountGeneration = "gen2")
    val genInvalidated = exportSheetContextChanged(customConfirmed, genCtxChanged)
    expectSheet(genInvalidated.config.scope == ExportScope.CUSTOM && genInvalidated.config.selection == null && genInvalidated.selectionInvalid)
    expectSheet(!exportCustomSelectionUsable(customConfirmed, changedSourceCtx))
    val bodyInvalidated = exportSheetContextChanged(customConfirmed, changedSourceCtx)
    expectSheet(bodyInvalidated.selectionInvalid && bodyInvalidated.config.selection == null)

    // ORIGINAL selection must NOT close or invalidate on translation progress / language / engine refresh.
    val origProgressCtx = ctxOrig.copy(
        language = "英语",
        engine = "ai",
        translationVersion = "a:progress-99",
    )
    expectSheet(exportCustomSelectionMatchesContext(ctxOrig, origProgressCtx))
    expectSheet(exportDraftContextStillValid(ctxOrig, origProgressCtx))
    expectSheet(exportCustomSelectionUsable(customConfirmed, origProgressCtx))
    expectSheet(exportSheetContextChanged(customConfirmed, origProgressCtx) == customConfirmed)
    // ORIGINAL must also tolerate selection.language differing from currentContext.language.
    val selOldLang = sel.copy(language = "英语")
    val customOldLang = exportSheetConfirmCustomSelection(initial, selOldLang, ctxOrig)
    expectSheet(exportCustomSelectionUsable(customOldLang, origProgressCtx))
    // ORIGINAL selection still invalidates when body/html or generation changes.
    expectSheet(!exportDraftContextStillValid(ctxOrig, changedSourceCtx))
    expectSheet(!exportDraftContextStillValid(ctxOrig, genCtxChanged))
    // Translated content selection still invalidates on translation version / engine change.
    val selTrans = sel.copy(content = ExportContent.TRANSLATED)
    val ctxTransOrig = ctxOrig.copy(content = ExportContent.TRANSLATED, translationVersion = "t1")
    val customTrans = exportSheetConfirmCustomSelection(
        initial.copy(config = initial.config.copy(content = ExportContent.TRANSLATED)),
        selTrans,
        ctxTransOrig,
    )
    expectSheet(exportCustomSelectionUsable(customTrans, ctxTransOrig))
    expectSheet(!exportCustomSelectionUsable(customTrans, ctxTransOrig.copy(translationVersion = "t2")))
    expectSheet(!exportCustomSelectionUsable(customTrans, ctxTransOrig.copy(engine = "ai")))

    // ④ Custom scope disabled with reason when non-ORIGINAL has no translation; ORIGINAL contentWarning is null.
    expectSheet(
        exportCustomContentBlockReason(true, ExportContent.ORIGINAL, checkingTranslation = true, translationAvailable = false, "") == null
    )
    expectSheet(
        exportCustomContentBlockReason(true, ExportContent.TRANSLATED, false, translationAvailable = false, EXPORT_NO_TRANSLATION_REASON) ==
            EXPORT_NO_TRANSLATION_REASON
    )
    expectSheet(
        exportCustomContentBlockReason(true, ExportContent.BILINGUAL, false, translationAvailable = false, "") ==
            EXPORT_CUSTOM_TRANSLATION_UNAVAILABLE_NOTICE
    )
    expectSheet(
        exportCustomContentBlockReason(true, ExportContent.TRANSLATED, checkingTranslation = true, translationAvailable = false, "") ==
            "正在检查译文…"
    )
    expectSheet(
        exportCustomContentBlockReason(true, ExportContent.TRANSLATED, checkingTranslation = false, translationAvailable = true, "") == null
    )
    expectSheet(
        exportCustomContentBlockReason(false, ExportContent.ORIGINAL, checkingTranslation = false, translationAvailable = false, "") ==
            EXPORT_BODY_NOT_LOADED_NOTICE
    )
    // Defensive: even if caller passes non-null contentWarning while ORIGINAL, original branch is unblocked.
    expectSheet(
        exportImageStartBlockReason(initial, ctxOrig, mailBodyLoaded = true, checkingTranslation = false, contentWarning = EXPORT_NO_TRANSLATION_REASON) == null
    )
    expectSheet(
        exportImageStartBlockReason(initial, ctxOrig, mailBodyLoaded = true, checkingTranslation = true, contentWarning = "正在检查译文…") == null
    )

    // ⑤ Content-adaptive compact sheet: no fixed 73% padding, small screens still cap + scroll,
    // large fonts expand only as needed, and the original-mail panel has its own natural height.
    val normalBudget = exportCompactBudget(915f, fontScale = 1f, hasBlockNotice = false)
    expectSheet(normalBudget.sheetHeightDp <= normalBudget.estimatedTotalDp + 0.01f)
    expectSheet(normalBudget.sheetHeightDp >= 320f)
    expectSheet(normalBudget.sheetHeightDp < 915f * 0.73f)
    val normalBlockBudget = exportCompactBudget(915f, fontScale = 1f, hasBlockNotice = true)
    expectSheet(normalBlockBudget.sheetHeightDp >= normalBudget.sheetHeightDp)
    expectSheet(normalBlockBudget.sheetHeightDp <= normalBlockBudget.estimatedTotalDp + 0.01f)
    expectSheet(normalBlockBudget.sheetHeightDp <= 915f * 0.78f)
    val smallScreenBudget = exportCompactBudget(640f, fontScale = 1f, hasBlockNotice = true)
    expectSheet(smallScreenBudget.sheetHeightDp <= 640f * EXPORT_COMPACT_MAX_FRACTION + 0.01f)
    expectSheet(smallScreenBudget.sheetHeightDp <= 640f - 28f + 0.01f)
    val largeFontBudget = exportCompactBudget(915f, fontScale = 1.5f, hasBlockNotice = true)
    expectSheet(largeFontBudget.sheetHeightDp <= largeFontBudget.estimatedTotalDp + 0.01f)
    expectSheet(largeFontBudget.estimatedTotalDp > normalBlockBudget.estimatedTotalDp)
    val tinyScreenBudget = exportCompactBudget(300f, fontScale = 1.3f, hasBlockNotice = true)
    expectSheet(tinyScreenBudget.sheetHeightDp.isFinite() && tinyScreenBudget.sheetHeightDp <= 300f)
    expectSheet(exportCompactBudget(Float.NaN).sheetHeightDp.isFinite())
    val emlIdle = exportEmlCompactHeightDp(915f, fontScale = 1f, phase = EmlPhase.IDLE)
    val emlDone = exportEmlCompactHeightDp(915f, fontScale = 1f, phase = EmlPhase.DONE)
    expectSheet(emlIdle < normalBudget.sheetHeightDp && emlDone > emlIdle)
    expectSheet(emlIdle <= 915f * 0.60f)
    expectSheet(exportEmlCompactHeightDp(Float.NaN).isFinite())

    // ⑥ Bottom-sheet footer pull: COUI BottomSheet already reserves the navigation-bar inset under
    // its content and our footers add 8dp, so the lowest button floated ~32dp above the screen edge.
    // Gesture navigation (<= 32dp) is pulled by exactly its inset -> 8dp visible gap; three-button
    // navigation (40dp+) is never pulled so the buttons stay out of the system button bar.
    expectSheet(exportFooterPullDp(24f) == 24f, { "24dp gesture inset must be pulled" })
    expectSheet(exportFooterPullDp(16f) == 16f, { "16dp gesture inset must be pulled" })
    expectSheet(exportFooterPullDp(32f) == 32f, { "32dp is still gesture navigation" })
    expectSheet(exportFooterPullDp(32.5f) == 0f, { "just above the gesture ceiling must not be pulled" })
    expectSheet(exportFooterPullDp(40f) == 0f, { "three-button navigation must not be pulled" })
    expectSheet(exportFooterPullDp(48f) == 0f)
    expectSheet(exportFooterPullDp(0f) == 0f, { "no inset means no pull" })
    expectSheet(exportFooterPullDp(-8f) == 0f)
    expectSheet(exportFooterPullDp(Float.NaN) == 0f)
    expectSheet(exportFooterPullDp(Float.POSITIVE_INFINITY) == 0f)
    expectSheet(exportFooterPullDp(Float.NEGATIVE_INFINITY) == 0f)
    // 24dp inset + 8dp footer padding - 24dp pull = the 8dp gap the fix targets.
    expectSheet(24f + 8f - exportFooterPullDp(24f) == 8f, { "gesture footer gap must land on 8dp" })
    expectSheet(48f + 8f - exportFooterPullDp(48f) == 56f, { "three-button footer keeps the full inset" })

    // ⑦ The panel height must shrink by the same pull. Otherwise the panel keeps its old height, the
    // scroll body above the footer absorbs the freed strip (weight fill = true) and the 24dp that
    // used to sit below the buttons reappears as a gap between the content and the buttons.
    expectSheet(exportSheetHeightDp(516f, 24f) == 492f, { "pulled footer must shorten the sheet by the same amount" })
    expectSheet(exportSheetHeightDp(516f, 24f) + 24f == 516f, { "panel height + pull must equal the un-pulled height" })
    expectSheet(exportSheetHeightDp(516f, 0f) == 516f, { "three-button navigation keeps the full height" })
    expectSheet(exportSheetHeightDp(516f, 48f) == 468f)
    expectSheet(exportSheetHeightDp(272f, 24f) == EXPORT_SHEET_MIN_HEIGHT_DP, { "short panels stop at the 260dp floor" })
    expectSheet(exportSheetHeightDp(200f, 24f) == 200f, { "panel is never taller than its base height" })
    expectSheet(exportSheetHeightDp(516f, Float.NaN) == 516f, { "non-finite pull leaves the height untouched" })
    expectSheet(exportSheetHeightDp(516f, -5f) == 516f)
    expectSheet(exportSheetHeightDp(Float.NaN, 24f) == 0f)
    expectSheet(exportSheetHeightDp(0f, 24f) == 0f)
    // Original-mail panel at 915dp/1x: natural height 172+206+56+24 = 458dp -> 434dp after a 24dp pull.
    // (v0.6.142 calibration from the real 1264x2780 / density 2.9744 screenshot 130389: the last
    // info ink ends 378.2dp below the panel top, the single-button footer is 4+44+8 = 56dp and COUI
    // reserves 24dp for the navigation bar, so the panel that fits the content is 458dp -> 434dp.)
    expectSheet(emlIdle == 458f, { "exportEmlCompactHeightDp(915f, 1f, IDLE) expected 458dp, got $emlIdle" })
    expectSheet(exportSheetHeightDp(emlIdle, 24f) == 434f, { "pulled original-mail panel must be 434dp" })
    expectSheet(exportSheetHeightDp(emlIdle, 24f) == emlIdle - 24f)
    expectSheet(normalBudget.imageOptionsDp == 319f, { "image options budget must be the calibrated 319dp, got ${normalBudget.imageOptionsDp}" })
    expectSheet(exportEmlCompactHeightDp(915f, 1f, EmlPhase.WORKING) == 172f + 242f + 56f + 24f)
    expectSheet(exportEmlCompactHeightDp(915f, 1f, EmlPhase.DONE) == 172f + 206f + 77f + 24f)
    expectSheet(exportEmlCompactHeightDp(915f, 1f, EmlPhase.FAILED) == 172f + 206f + 77f + 24f)
    expectSheet(exportEmlCompactHeightDp(915f, 1f, EmlPhase.CANCELLED) == 172f + 206f + 77f + 24f)
    // Long-image options panel at 915dp/1x without a block notice: 172+319+89+24 = 604dp -> 580dp.
    expectSheet(normalBudget.sheetHeightDp == 604f, { "exportCompactBudget(915f, 1f, false) expected 604dp, got ${normalBudget.sheetHeightDp}" })
    expectSheet(normalBlockBudget.sheetHeightDp == 625f, { "block notice adds the 21dp reason line: expected 625dp, got ${normalBlockBudget.sheetHeightDp}" })
    expectSheet(normalBudget.footerDp == 89f && normalBlockBudget.footerDp == 110f, { "footer budget stays 89dp / 110dp" })
    expectSheet(exportSheetHeightDp(normalBudget.sheetHeightDp, 24f) == 580f, { "pulled long-image panel must be 580dp" })
    expectSheet(exportSheetHeightDp(normalBudget.sheetHeightDp, 24f) == normalBudget.sheetHeightDp - 24f)
    expectSheet(normalBudget.sheetHeightDp - 24f >= EXPORT_SHEET_MIN_HEIGHT_DP)

    // ⑧ v0.6.142 calibration against the real regression screenshots (130388 long-image options,
    // 130389 original mail; 1264x2780 at density 2.9744, panel top 168px = 56.5dp). v0.6.141 let
    // the panel grow to the 878dp screen cap with a 302dp / 448dp hole above the pinned footer, so
    // the static budget now has to match the measured content + footer + nav allowance again.
    val measuredLongImageContentDp = 490.5f // last options ink (switch row) 547.0dp - panel top 56.5dp
    val measuredLongImageFooterDp = 89.3f   // 4dp top + 27dp banner + 6dp gap + 44dp button + 8dp bottom
    val measuredEmlContentDp = 378.2f       // last notice ink 434.7dp - panel top 56.5dp
    val measuredEmlFooterDp = 56f           // 4dp top + 44dp button + 8dp bottom
    expectSheet(
        kotlin.math.abs(normalBudget.sheetHeightDp - (measuredLongImageContentDp + measuredLongImageFooterDp + 24f)) <= 1f,
        { "long-image budget must match the measured content+footer+nav, got ${normalBudget.sheetHeightDp}" },
    )
    expectSheet(
        kotlin.math.abs(emlIdle - (measuredEmlContentDp + measuredEmlFooterDp + 24f)) <= 1f,
        { "original-mail budget must match the measured content+footer+nav, got $emlIdle" },
    )
    // Both panels stay compact: 580dp / 434dp, far below the 878dp screen cap of the regression.
    expectSheet(
        exportSheetHeightDp(normalBudget.sheetHeightDp, 24f) < 915f * EXPORT_COMPACT_MAX_FRACTION - 200f,
        { "long-image panel must not be pushed to the screen cap again" },
    )
    expectSheet(
        exportSheetHeightDp(emlIdle, 24f) < 915f * EXPORT_COMPACT_MAX_FRACTION - 300f,
        { "original-mail panel must not be pushed to the screen cap again" },
    )
    // Footer geometry after the pull: 580dp = 24dp nav + 172dp top + 319dp options + 65dp reported
    // footer (89dp real - 24dp pull); 434dp = 24dp nav + 172dp top + 206dp info + 32dp reported
    // footer (56dp real - 24dp pull). The footer's own 8dp padding still lands 8dp above the screen.
    expectSheet(580f - 24f - 172f - 319f == 65f && 89f - 24f == 65f)
    expectSheet(434f - 24f - 172f - 206f == 32f && 56f - 24f == 32f)
    expectSheet(24f + 8f - exportFooterPullDp(24f) == 8f)

    // ⑨ v0.6.142: no runtime height feedback anywhere in the export sheet. v0.6.141 fed
    // onSizeChanged heights of the header block, the scroll body and the footer back into
    // sheetHeight; the body is `Modifier.weight(1f, fill = true)`, so what it reported was the
    // VIEWPORT (which grows with the sheet) and the two fed each other until the panel hit the cap.
    val uiSource = java.io.File("app/src/main/kotlin/app/shixin/mail/ExportUi.kt")
        .takeIf { it.exists() }?.readText()?.let { stripKotlinCommentsForSheet(it) }
    val stateSource = java.io.File("app/src/main/kotlin/app/shixin/mail/ExportSheetState.kt")
        .takeIf { it.exists() }?.readText()?.let { stripKotlinCommentsForSheet(it) }
    if (uiSource != null) {
        expectSheet("onSizeChanged" !in uiSource, { "MailExportSheet must not feed onSizeChanged heights back" })
        expectSheet(
            "measuredTopDp" !in uiSource && "measuredBodyDp" !in uiSource && "measuredFooterDp" !in uiSource,
            { "measured* height states must stay deleted" },
        )
        expectSheet("exportMeasuredSheetHeightDp" !in uiSource, { "measured height helper must not be called" })
        expectSheet("onFooterHeightPx" !in uiSource && "onBodyHeightPx" !in uiSource, { "measurement callbacks must stay deleted" })
        expectSheet(
            Regex("exportSheetHeightDp\\(\\s*exportEmlCompactHeightDp\\(").containsMatchIn(uiSource),
            { "original-mail panel must use the calibrated budget + footerPull" },
        )
        expectSheet(
            Regex("else\\s*->\\s*exportSheetHeightDp\\(\\s*budget\\.sheetHeightDp\\s*,\\s*footerPull\\.value\\s*\\)\\.dp").containsMatchIn(uiSource),
            { "long-image panel must use the calibrated budget + footerPull" },
        )
        expectSheet(
            Regex("exportSheetHeightDp\\(\\s*\\(screenHeight\\.coerceAtLeast\\(1\\) \\* 0\\.92f\\)\\.coerceAtMost\\(1200f\\)\\s*,\\s*footerPull\\.value\\s*\\)")
                .containsMatchIn(uiSource),
            { "small-screen branch must keep the 92% cap minus the pull" },
        )
        expectSheet(
            Regex("if\\s*\\(\\s*measuredHeightDp").containsMatchIn(uiSource).not(),
            { "targetHeight must not prefer a measured height over the budget" },
        )
    }
    if (stateSource != null) {
        expectSheet("exportMeasuredSheetHeightDp" !in stateSource, { "measured height helper must be gone from ExportSheetState" })
        expectSheet("val imageOptionsDp = 319f" in stateSource, { "imageOptionsDp must be calibrated to 319dp" })
        expectSheet("val infoDp = if (phase == EmlPhase.WORKING) 242f else 206f" in stateSource, { "infoDp must be calibrated to 242/206dp" })
    }

    println("ExportSheetCheck OK: $sheetAssertCount assertions passed")
}

/** Strips // and /* */ comments so source assertions only look at real code. */
private fun stripKotlinCommentsForSheet(src: String): String =
    src.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("//[^\n]*"), "")
