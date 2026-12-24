package app.shixin.mail

internal enum class MailTab(val title: String, val inboxFilter: Int? = null, val filterLabel: String = title) {
    ALL("全部", 0, "全部邮件"), UNREAD("未读", 1, "未读邮件"), STARRED("星标", 2, "星标邮件"),
    VIP("VIP", 3, "VIP邮件"),
    TRASH("回收站"), SENT("已发送"), SPAM("垃圾箱"), DRAFTS("草稿");

    val remote get() = inboxFilter == null
    val heading get() = when (this) {
        DRAFTS -> "服务器草稿"
        else -> title
    }
}

// The single 筛选 menu: local quick filters first, then read-only server categories.
internal val MAIL_MORE_TABS = listOf(MailTab.SENT, MailTab.DRAFTS, MailTab.TRASH, MailTab.SPAM)
internal val FILTER_TABS = listOf(MailTab.ALL, MailTab.UNREAD, MailTab.STARRED, MailTab.VIP) + MAIL_MORE_TABS

internal class MailTabLayout(selected: MailTab) {
    val items = FILTER_TABS
    val hasSelection = selected != MailTab.ALL
    // The button always names the current filter; default is 全部邮件.
    val buttonLabel = selected.filterLabel
}

internal data class FolderMessage(val mail: Letter, val ref: String, val path: String = "", val validity: Long = 0L) {
    val key get() = "remote:${mail.slot}:$ref"
}
internal data class FolderPage(val items: List<FolderMessage>, val next: String? = null)
internal fun FolderPage.appendPage(page: FolderPage): FolderPage =
    FolderPage((items + page.items).distinctBy { it.key }, page.next?.takeUnless { it == next })

internal fun folderResults(pages: Collection<FolderPage>, search: String): List<FolderMessage> {
    val query = search.trim()
    return pages.asSequence().flatMap { it.items.asSequence() }.filter {
        query.isEmpty() || it.mail.title.contains(query, true) || it.mail.from.contains(query, true)
    }.sortedByDescending { it.mail.time }.toList()
}

// Pure request state shared by remote folder paging and the local inbox footer.
internal data class FolderLoadState(
    val loading: Boolean = false,
    val older: Boolean = false,
    val request: Int = 0
) {
    val olderLoading get() = loading && older
    fun acceptReload(append: Boolean): FolderLoadState? =
        if (loading) null else copy(loading = true, older = append, request = request + 1)
    fun finish(): FolderLoadState = finish(request)
    fun finish(expected: Int): FolderLoadState =
        if (expected != request) this else if (!loading && !older) this else copy(loading = false, older = false)
}

internal fun canStartLocalSync(busy: Boolean): Boolean = !busy
internal data class LocalOlderScope(val slot: Int, val filter: MailTab)
internal fun localOlderLoading(
    loadingOlder: Boolean,
    busy: Boolean,
    activeKind: Int,
    started: LocalOlderScope?,
    slot: Int,
    filter: MailTab
): Boolean = loadingOlder && busy && activeKind == 1 && started != null &&
    started.slot == slot && started.filter == filter

// Pull-up "load older" gesture state. Kept pure so offline checks cover the exact
// thresholds, damping, release-once and failure/no-more transitions used by the UI.
internal const val OLDER_PULL_THRESHOLD_DP = 64f
internal const val OLDER_PULL_MAX_REVEAL_DP = 56f
internal const val OLDER_PULL_DAMPING = 0.75f
internal const val OLDER_PULL_MESSAGE_MS = 1800L

internal data class OlderPullSpec(
    val threshold: Float = OLDER_PULL_THRESHOLD_DP,
    val maxReveal: Float = OLDER_PULL_MAX_REVEAL_DP,
    val damping: Float = OLDER_PULL_DAMPING
) {
    val maxDrag: Float get() = if (damping <= 0f) maxReveal else maxReveal / damping
}

internal fun olderPullReveal(raw: Float, spec: OlderPullSpec = OlderPullSpec()): Float =
    (raw.coerceAtLeast(0f) * spec.damping).coerceAtMost(spec.maxReveal)

internal enum class OlderPullPhase { Idle, Dragging, Loading, Failed, Done }
internal enum class OlderPullMessage { Failed, Done }
internal enum class OlderPullOutcome { More, NoMore, Failed, Cancelled }

internal data class OlderPullState(
    val raw: Float = 0f,
    val phase: OlderPullPhase = OlderPullPhase.Idle,
    val message: OlderPullMessage? = null,
    val epoch: Int = 0
)

internal data class OlderPullRelease(val state: OlderPullState, val load: Boolean)
internal data class OlderPullDragDown(val state: OlderPullState, val consumed: Float)

internal fun OlderPullState.dragUp(
    delta: Float,
    gate: Boolean,
    spec: OlderPullSpec = OlderPullSpec()
): OlderPullState {
    if (delta <= 0f || !gate) return this
    if (phase == OlderPullPhase.Loading) return this
    val base = if (phase == OlderPullPhase.Failed || phase == OlderPullPhase.Done) 0f else raw
    val nextRaw = (base + delta).coerceAtMost(spec.maxDrag)
    if (nextRaw <= 0f) return this
    val nextEpoch = if (phase != OlderPullPhase.Dragging) epoch + 1 else epoch
    return copy(raw = nextRaw, phase = OlderPullPhase.Dragging, message = null, epoch = nextEpoch)
}

internal fun OlderPullState.dragDown(
    delta: Float,
    spec: OlderPullSpec = OlderPullSpec()
): OlderPullDragDown {
    if (delta <= 0f || phase != OlderPullPhase.Dragging) return OlderPullDragDown(this, 0f)
    val consumed = delta.coerceAtMost(raw)
    val nextRaw = (raw - consumed).coerceAtLeast(0f)
    val next = if (nextRaw <= 0f) copy(raw = 0f, phase = OlderPullPhase.Idle, message = null, epoch = epoch + 1)
    else copy(raw = nextRaw)
    return OlderPullDragDown(next, consumed)
}

internal fun OlderPullState.release(
    gate: Boolean,
    more: Boolean,
    spec: OlderPullSpec = OlderPullSpec()
): OlderPullRelease {
    if (phase != OlderPullPhase.Dragging) return OlderPullRelease(this, false)
    if (!gate || raw < spec.threshold) {
        return OlderPullRelease(copy(raw = 0f, phase = OlderPullPhase.Idle, message = null, epoch = epoch + 1), false)
    }
    if (!more) {
        return OlderPullRelease(copy(raw = 0f, phase = OlderPullPhase.Done, message = OlderPullMessage.Done, epoch = epoch + 1), false)
    }
    return OlderPullRelease(copy(raw = 0f, phase = OlderPullPhase.Loading, message = null, epoch = epoch + 1), true)
}

internal fun OlderPullState.requestLoad(gate: Boolean, more: Boolean): OlderPullRelease {
    if (!gate || phase == OlderPullPhase.Loading) return OlderPullRelease(this, false)
    if (!more) {
        return OlderPullRelease(copy(raw = 0f, phase = OlderPullPhase.Done, message = OlderPullMessage.Done, epoch = epoch + 1), false)
    }
    return OlderPullRelease(copy(raw = 0f, phase = OlderPullPhase.Loading, message = null, epoch = epoch + 1), true)
}

internal fun OlderPullState.cancelGesture(): OlderPullState =
    if (phase == OlderPullPhase.Dragging) copy(raw = 0f, phase = OlderPullPhase.Idle, message = null, epoch = epoch + 1)
    else this

internal fun OlderPullState.finish(outcome: OlderPullOutcome): OlderPullState {
    if (phase != OlderPullPhase.Loading) return this
    val nextPhase = when (outcome) {
        OlderPullOutcome.Failed -> OlderPullPhase.Failed
        OlderPullOutcome.NoMore -> OlderPullPhase.Done
        OlderPullOutcome.More, OlderPullOutcome.Cancelled -> OlderPullPhase.Idle
    }
    val nextMessage = when (outcome) {
        OlderPullOutcome.Failed -> OlderPullMessage.Failed
        OlderPullOutcome.NoMore -> OlderPullMessage.Done
        OlderPullOutcome.More, OlderPullOutcome.Cancelled -> null
    }
    return copy(raw = 0f, phase = nextPhase, message = nextMessage, epoch = epoch + 1)
}

internal fun OlderPullState.dismiss(epoch: Int): OlderPullState =
    if (this.epoch == epoch && (phase == OlderPullPhase.Failed || phase == OlderPullPhase.Done))
        copy(phase = OlderPullPhase.Idle, message = null, epoch = this.epoch + 1)
    else this

// Loading older mail stays available whenever any mailbox still has more pages.
// Only a known-complete, non-empty list may drag to the terminal "all loaded"
// state; unknown/partial/first-empty states must not claim completion.
internal fun olderPullCanShowMore(more: Boolean, complete: Boolean, hasContent: Boolean): Boolean =
    more || (complete && hasContent)

// The footer is a list item, not a reflection of the current scroll position.
// Keep its slot during append, even if the last cursor has already been consumed.
internal fun olderFooterVisible(
    accounts: Boolean, selecting: Boolean, paging: Boolean,
    more: Boolean, complete: Boolean, hasContent: Boolean
): Boolean = accounts && !selecting && (paging || olderPullCanShowMore(more, complete, hasContent))

internal enum class OlderFooter(val label: String) {
    Pull("上拉加载更早邮件"), Release("松开加载更多"), Loading("正在读取…"),
    Failed("加载失败，上拉重试"), Done("已全部加载")
}

internal fun olderFooterStatus(more: Boolean, paging: Boolean, phase: OlderPullPhase, armed: Boolean): OlderFooter = when {
    paging || phase == OlderPullPhase.Loading -> OlderFooter.Loading
    !more -> OlderFooter.Done
    phase == OlderPullPhase.Failed -> OlderFooter.Failed
    phase == OlderPullPhase.Dragging && armed -> OlderFooter.Release
    else -> OlderFooter.Pull
}

internal enum class MailCardEdge { Single, First, Middle, Last }

// Only the last connected day gives its bottom corners to the inline footer.
internal fun mailCardEdge(index: Int, count: Int, footerFollows: Boolean): MailCardEdge = when {
    count == 1 && !footerFollows -> MailCardEdge.Single
    index == 0 -> MailCardEdge.First
    index == count - 1 && !footerFollows -> MailCardEdge.Last
    else -> MailCardEdge.Middle
}

internal const val OLDER_FOOTER_GAP_DP = 16

// COUI Scaffold uses the measured bar OR the remaining system inset when the
// bar slot is empty. The list supplies just one additional card gap in either case.
internal enum class MailBottomSpace(val includeBar: Boolean, val gapDp: Int) {
    WithBar(true, OLDER_FOOTER_GAP_DP), SystemOnly(false, 8)
}

internal fun hideMailBar(mailPage: Boolean, autoHide: Boolean, visible: Boolean, selecting: Boolean): Boolean =
    mailPage && autoHide && !visible && !selecting

// The hidden bar's reserved slot itself is the blank space, so release it as
// soon as the slide-out animation finishes without waiting for finger-up,
// fling settle or pull spring-back. While the slide is still running, keep the
// slot to avoid a jump. When the bar shows again, remember(hideBar) resets the
// bottom space back to WithBar.
internal fun canReleaseMailBar(hideBar: Boolean, slideFinished: Boolean): Boolean = hideBar && slideFinished

// Shrink the list's bottom padding from the reserved bar height down to the
// system bottom inset as slide progress goes 0 -> 1, clamped on both ends.
internal fun mailBarShrinkPx(padBottomPx: Float, systemBottomPx: Float, progress: Float): Float =
    (padBottomPx - systemBottomPx).coerceAtLeast(0f) * progress.coerceIn(0f, 1f)

// A hiding bar already uses the released 8dp end gap, so at progress = 1 the
// footer sits at (system bottom inset + 8dp) both before and after SystemOnly
// replaces WithBar. A visible bar keeps the current space's gap.
internal fun mailBarGapDp(hideBar: Boolean, space: MailBottomSpace): Int =
    if (hideBar) MailBottomSpace.SystemOnly.gapDp else space.gapDp

// Fill only the existing end gap. The list translates by the same amount, so
// neither measured content height nor the bottom edge changes while pulling.
internal fun olderFooterStretch(reveal: Float, maxReveal: Float, gap: Int): Float =
    if (maxReveal <= 0f) 0f else (reveal / maxReveal).coerceIn(0f, 1f) * gap

internal fun olderPullGate(
    interactive: Boolean,
    scopeMatches: Boolean,
    accounts: Boolean,
    selecting: Boolean,
    busy: Boolean,
    loading: Boolean,
    atBottom: Boolean,
    more: Boolean,
    complete: Boolean,
    hasContent: Boolean
): Boolean = interactive && scopeMatches && accounts && !selecting && !busy && !loading && atBottom &&
    olderPullCanShowMore(more, complete, hasContent)

// Local inbox completion requires every visible mailbox to have synced at least
// once (the minimum last-sync timestamp is positive), not just any one mailbox.
internal fun localOlderComplete(last: Long, accountCount: Int): Boolean =
    accountCount > 0 && last > 0L

internal fun olderPullScopeMatches(started: LocalOlderScope, slot: Int, filter: MailTab): Boolean =
    olderPullScopeMatches(started.slot, started.filter, slot, filter)

internal fun olderPullScopeMatches(slot: Int, filter: MailTab, currentSlot: Int, currentFilter: MailTab): Boolean =
    slot == currentSlot && filter == currentFilter

internal fun olderPullAccessible(canPull: Boolean, canLoad: Boolean): Boolean = canPull && canLoad

internal fun olderPullCanAccept(
    availableY: Float,
    userInput: Boolean,
    verticalDominant: Boolean,
    gate: Boolean
): Boolean = gate && userInput && verticalDominant && availableY < 0f

// Selection disables pull-up loading. Consume the remaining upward overscroll
// so the default stretch effect cannot expose a blank gap past the last row,
// without touching the pull state or starting a page load. Downward reverse
// drags, non-touch input and horizontal gestures are never consumed.
internal fun olderPullBlockingConsume(
    availableY: Float,
    userInput: Boolean,
    verticalDominant: Boolean,
    blockingPull: Boolean
): Float = if (blockingPull && userInput && verticalDominant && availableY < 0f) availableY else 0f

internal data class OlderSyncResult(val scope: LocalOlderScope, val token: Int, val outcome: OlderPullOutcome)
internal data class OlderLoadResult(val request: Int, val outcome: OlderPullOutcome)

internal fun localOlderOutcome(failed: Boolean, more: Boolean, visibleCount: Int, last: Long): OlderPullOutcome = when {
    failed -> OlderPullOutcome.Failed
    !more && visibleCount > 0 && last > 0 -> OlderPullOutcome.NoMore
    else -> OlderPullOutcome.More
}

internal fun remoteOlderOutcome(
    failed: Boolean,
    cancelled: Boolean,
    more: Boolean,
    complete: Boolean
): OlderPullOutcome = when {
    cancelled -> OlderPullOutcome.Cancelled
    failed -> OlderPullOutcome.Failed
    more -> OlderPullOutcome.More
    complete -> OlderPullOutcome.NoMore
    else -> OlderPullOutcome.More
}
