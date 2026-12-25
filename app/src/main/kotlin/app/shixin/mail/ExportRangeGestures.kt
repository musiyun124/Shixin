package app.shixin.mail

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 范围预览页纯 JVM 坐标换算、手势仲裁、吸附/微调与选区校验。
 * 不依赖 Android / WebView / Compose，可在 check-mail 类 JVM 测试中直接运行。
 *
 * 坐标约定（与 ExportRangeDom 一致）：
 * - layout.height / cssY 均为「完整含头导出文档」的 CSS 坐标（文档原点，与用户滚动无关）。
 * - WebView.scrollY 与本地手指 localYPx 均为物理像素；实测缩放 scale = viewWidthPx / layout.cssWidth。
 * - cssY = (localYPx + scrollYPx) / scale；localYPx = cssY * scale - scrollYPx。
 */
internal enum class RangeBoundary { START, END }

internal enum class RangeDragIntent { UNDECIDED, MOVE_HANDLE, SCROLL_WEBVIEW }

internal data class RangeDraft(val start: Double, val end: Double) {
    val span: Double get() = end - start
}

internal data class RangeMoveResult(
    val draft: RangeDraft,
    val accepted: Boolean,
    val snapped: Boolean,
    val invalidReason: String?,
)

internal data class RangeRestoreResult(
    val draft: RangeDraft,
    val restoredInitial: Boolean,
    val layoutChanged: Boolean,
    val notice: String?,
)

internal const val RANGE_DEFAULT_SNAP_TOLERANCE_CSS = 10.0

/** 实测 CSS→物理像素比例：优先 view.width / cssWidth，非法时才回退 layout.scale。 */
internal fun rangeEffectiveScale(
    viewWidthPx: Int,
    cssWidth: Double,
    fallbackScale: Double = 1.0,
): Double {
    if (viewWidthPx > 0 && cssWidth.isFinite() && cssWidth > 0.0) {
        return viewWidthPx.toDouble() / cssWidth
    }
    if (fallbackScale.isFinite() && fallbackScale > 0.0) return fallbackScale
    return 1.0
}

/** 相对 WebView 左上角的本地物理像素 y + WebView 物理 scrollY → 未夹取的文档 CSS y。 */
internal fun rangeTouchLocalPxToCssY(
    localYPx: Float,
    viewWidthPx: Int,
    cssWidth: Double,
    scrollYPx: Int,
    fallbackScale: Double = 1.0,
): Double {
    if (!localYPx.isFinite() || viewWidthPx <= 0) return Double.NaN
    if (!cssWidth.isFinite() || cssWidth <= 0.0) {
        if (!fallbackScale.isFinite() || fallbackScale <= 0.0) return Double.NaN
    }
    val scale = rangeEffectiveScale(viewWidthPx, cssWidth, fallbackScale)
    if (!scale.isFinite() || scale <= 0.0) return Double.NaN
    return (localYPx.toDouble() + scrollYPx.toDouble()) / scale
}

/** 文档 CSS y → 相对 WebView 左上角的本地物理像素 y。 */
internal fun rangeCssYToLocalPx(
    cssY: Double,
    viewWidthPx: Int,
    cssWidth: Double,
    scrollYPx: Int,
    fallbackScale: Double = 1.0,
): Float {
    if (!cssY.isFinite() || viewWidthPx <= 0) return Float.NaN
    val scale = rangeEffectiveScale(viewWidthPx, cssWidth, fallbackScale)
    return (cssY * scale - scrollYPx.toDouble()).toFloat()
}

internal fun rangeClampCss(cssY: Double, documentHeightCss: Double): Double {
    val h = if (documentHeightCss.isFinite() && documentHeightCss > 0.0) documentHeightCss else 0.0
    if (!cssY.isFinite()) return 0.0
    return cssY.coerceIn(0.0, h)
}

/** 手柄纵向位移判定：横向滑动明显占优时不劫持，留给横向/系统手势。 */
internal fun rangeDragIntent(
    totalDxPx: Float,
    totalDyPx: Float,
    touchSlopPx: Float,
): RangeDragIntent {
    if (!totalDxPx.isFinite() || !totalDyPx.isFinite() || !touchSlopPx.isFinite() || touchSlopPx < 0f) {
        return RangeDragIntent.UNDECIDED
    }
    val ax = abs(totalDxPx)
    val ay = abs(totalDyPx)
    if (ax < touchSlopPx && ay < touchSlopPx) return RangeDragIntent.UNDECIDED
    if (ax > ay * 1.5f) return RangeDragIntent.SCROLL_WEBVIEW
    if (ay >= touchSlopPx) return RangeDragIntent.MOVE_HANDLE
    return RangeDragIntent.UNDECIDED
}

/** 单次拖动手势的意图锁存器：一旦判定纵向拖手柄就锁定到抬起，避免中途切换导致抖动/抢滚动。 */
internal class RangeDragSession {
    private var resolved: Boolean = false
    private var moveHandle: Boolean = false

    val isDraggingHandle: Boolean
        get() = resolved && moveHandle

    fun onDown() {
        resolved = false
        moveHandle = false
    }

    /** 返回本次 move 是否应作为手柄拖动消费。 */
    fun onMove(totalDxPx: Float, totalDyPx: Float, touchSlopPx: Float): Boolean {
        if (resolved) return moveHandle
        when (rangeDragIntent(totalDxPx, totalDyPx, touchSlopPx)) {
            RangeDragIntent.UNDECIDED -> return false
            RangeDragIntent.MOVE_HANDLE -> {
                resolved = true
                moveHandle = true
                return true
            }
            RangeDragIntent.SCROLL_WEBVIEW -> {
                resolved = true
                moveHandle = false
                return false
            }
        }
    }
}


/** 选区是否与实测可见内容（文字行盒/图片/表格等）有真实重叠，排除纯空白。 */
internal fun rangeHasOccupiedContent(layout: ExportRangeLayout, start: Double, end: Double): Boolean {
    if (!start.isFinite() || !end.isFinite() || end <= start) return false
    var covered = 0.0
    for (o in layout.occupied) {
        if (!o.top.isFinite() || !o.bottom.isFinite() || o.bottom <= o.top) continue
        if (o.bottom <= start || o.top >= end) continue
        covered += minOf(end, o.bottom) - maxOf(start, o.top)
        if (covered >= EXPORT_MIN_COVERAGE_CSS) return true
    }
    return false
}

/** 排序去重后的吸附候选边界（仅用实测 DOM 几何，绝不按比例猜测段号或位置）。 */
internal fun rangeAnchorCandidates(layout: ExportRangeLayout, bilingual: Boolean): List<Double> {
    val raw = ArrayList<Double>()
    if (!bilingual) raw.addAll(layout.anchors)
    for (p in layout.pairs) {
        if (p.top.isFinite()) raw.add(p.top)
        if (p.bottom.isFinite()) raw.add(p.bottom)
    }
    raw.add(0.0)
    raw.add(layout.height)
    return raw.filter { it.isFinite() && it >= 0.0 && it <= layout.height }.distinct().sorted()
}

internal fun rangeFullDraft(layout: ExportRangeLayout, bilingual: Boolean): RangeDraft {
    val direct = RangeDraft(0.0, layout.height)
    if (layout.selection(direct.start, direct.end, bilingual) != null) return direct
    val pairs = layout.pairs.filter { it.top >= 0.0 && it.bottom <= layout.height && it.bottom > it.top }
        .sortedBy { it.top }
    if (bilingual && pairs.isNotEmpty()) {
        val byPair = RangeDraft(pairs.first().top, pairs.last().bottom)
        if (layout.selection(byPair.start, byPair.end, true) != null) return byPair
    }
    val occ = layout.occupied.filter { it.top.isFinite() && it.bottom.isFinite() && it.bottom > it.top }
        .sortedBy { it.top }
    if (occ.isNotEmpty()) {
        val firstTop = occ.first().top.coerceIn(0.0, layout.height)
        val lastBottom = occ.last().bottom.coerceIn(0.0, layout.height)
        val cand = RangeDraft(minOf(firstTop, layout.height), maxOf(firstTop, lastBottom))
        if (layout.isRangeValid(cand.start, cand.end) && rangeHasOccupiedContent(layout, cand.start, cand.end)) {
            return cand
        }
        for (o in occ) {
            if (layout.isRangeValid(o.top, o.bottom) && rangeHasOccupiedContent(layout, o.top, o.bottom)) {
                return RangeDraft(o.top.coerceIn(0.0, layout.height), o.bottom.coerceIn(0.0, layout.height))
            }
        }
    }
    return direct
}

internal fun rangeIsFullDraft(draft: RangeDraft, layout: ExportRangeLayout): Boolean =
    abs(draft.start) <= 0.5 && abs(draft.end - layout.height) <= 0.5

/**
 * 初值恢复：仅当指纹一致（同信同内容同排版快照）且边界仍合法时恢复上次已确认选区；
 * 指纹不一致说明排版/内容/语言已变，明确提醒重新确认并回到完整邮件范围（仍只是草稿）。
 */
internal fun rangeInitialDraft(
    layout: ExportRangeLayout,
    initial: ExportSelection?,
    bilingual: Boolean,
): RangeRestoreResult {
    val fallback = rangeFullDraft(layout, bilingual)
    if (initial == null) {
        return RangeRestoreResult(fallback, restoredInitial = false, layoutChanged = false, notice = null)
    }
    val modeMismatch = initial.content != null && initial.content != layout.content
    if (initial.fingerprint != layout.fingerprint || initial.fingerprint.isBlank() || modeMismatch) {
        return RangeRestoreResult(
            draft = fallback,
            restoredInitial = false,
            layoutChanged = true,
            notice = "邮件内容、翻译模式或排版已变化，未套用上次范围；请重新确认当前范围",
        )
    }
    val sel = layout.selection(initial.start, initial.end, bilingual)
    if (sel != null) {
        return RangeRestoreResult(
            draft = RangeDraft(sel.start, sel.end),
            restoredInitial = true,
            layoutChanged = false,
            notice = "已恢复本封邮件上次确认的范围（尚未写回，需点确认）",
        )
    }
    return RangeRestoreResult(
        draft = fallback,
        restoredInitial = false,
        layoutChanged = true,
        notice = "上次确认的范围已不符合当前排版/段落边界，已恢复完整范围，请重新调整并确认",
    )
}

/** 纯吸附：在 [lowerBound, upperBound] 内寻找距 rawCss 最近且在容差内的锚点。 */
internal fun rangeSnapToAnchors(
    rawCss: Double,
    candidates: List<Double>,
    lowerBound: Double,
    upperBound: Double,
    toleranceCss: Double,
): Pair<Double, Boolean> {
    val lo = minOf(lowerBound, upperBound).coerceAtLeast(0.0)
    val hi = maxOf(lowerBound, upperBound)
    val clamped = (if (rawCss.isFinite()) rawCss else lo).coerceIn(lo, hi)
    if (!toleranceCss.isFinite() || toleranceCss <= 0.0) return clamped to false
    var best: Double? = null
    var bestDist = Double.POSITIVE_INFINITY
    for (c in candidates) {
        if (!c.isFinite() || c < lo - 1e-6 || c > hi + 1e-6) continue
        val dist = abs(c - clamped)
        if (dist <= toleranceCss && dist < bestDist - 1e-6) {
            best = c.coerceIn(lo, hi)
            bestDist = dist
        }
    }
    return if (best != null) best to true else clamped to false
}

private fun rangeCandidateValid(
    layout: ExportRangeLayout,
    moving: RangeBoundary,
    candidate: Double,
    draft: RangeDraft,
    bilingual: Boolean,
): Boolean {
    if (!candidate.isFinite()) return false
    val s = if (moving == RangeBoundary.START) candidate else draft.start
    val e = if (moving == RangeBoundary.END) candidate else draft.end
    if (bilingual) return layout.accepts(s, e, true)
    return layout.isRangeValid(s, e) && rangeHasOccupiedContent(layout, s, e)
}

/**
 * 拖动/外部定位统一入口：
 * 1) 边界不交叉且保留最小跨度 EXPORT_RANGE_MIN_SPAN_CSS（反向拖动被夹取，不交换 start/end）；
 * 2) 选区始终与可见内容重叠（不允许纯空白选区）；文档级 fixed/unsafe 不阻止查看边界但会禁止确认；
 * 3) 吸附开启时优先吸附到满足上述约束的锚点（双语只吸附到成对段落 top/bottom 且 layout.accepts 通过的位置）；
 * 4) 吸附关闭时普通/仅译文自由落点；双语仍严格由 layout.accepts 在确认时把关整段匹配。
 */
internal fun rangeMoveBoundary(
    layout: ExportRangeLayout,
    draft: RangeDraft,
    moving: RangeBoundary,
    rawCss: Double,
    snapEnabled: Boolean,
    snapToleranceCss: Double = RANGE_DEFAULT_SNAP_TOLERANCE_CSS,
    bilingual: Boolean,
): RangeMoveResult {
    val h = if (layout.height.isFinite() && layout.height > 0.0) layout.height else 0.0
    if (h <= 0.0) {
        return RangeMoveResult(draft, accepted = false, snapped = false, invalidReason = "邮件排版高度无效")
    }
    val minSpan = EXPORT_RANGE_MIN_SPAN_CSS.coerceAtLeast(0.5)
    val lo: Double
    val hi: Double
    if (moving == RangeBoundary.START) {
        lo = 0.0
        hi = (draft.end - minSpan).coerceIn(0.0, h)
    } else {
        lo = (draft.start + minSpan).coerceIn(0.0, h)
        hi = h
    }
    val safeRaw = (if (rawCss.isFinite()) rawCss else (lo + hi) / 2.0).coerceIn(lo, hi)
    val tolerance = if (snapToleranceCss.isFinite()) snapToleranceCss.coerceAtLeast(0.0) else 0.0

    if (snapEnabled && tolerance > 0.0) {
        val candidates = rangeAnchorCandidates(layout, bilingual)
        val validSnaps = candidates.filter { c ->
            abs(c - safeRaw) <= tolerance && c in lo..hi &&
                rangeCandidateValid(layout, moving, c, draft, bilingual)
        }
        if (validSnaps.isNotEmpty()) {
            val curVal = if (moving == RangeBoundary.START) draft.start else draft.end
            val best = validSnaps.minWithOrNull(compareBy<Double>({ abs(it - safeRaw) }, { abs(it - curVal) }))!!
            return RangeMoveResult(
                draft = if (moving == RangeBoundary.START) draft.copy(start = best) else draft.copy(end = best),
                accepted = true,
                snapped = true,
                invalidReason = null,
            )
        }
    }

    // 未吸附到合法锚点：夹取到 [lo, hi]；若该处是纯空白（普通模式），就近在容差内退到不纯空白处。
    var target = safeRaw
    val rawValid = run {
        val s = if (moving == RangeBoundary.START) target else draft.start
        val e = if (moving == RangeBoundary.END) target else draft.end
        layout.isRangeValid(s, e) && rangeHasOccupiedContent(layout, s, e)
    }
    if (!rawValid) {
        var found: Double? = null
        val steps = 24
        val searchRadius = minOf(maxOf(tolerance, 24.0), (hi - lo) / 2.0)
        for (i in 1..steps) {
            val delta = searchRadius * i / steps
            val options = listOf(target - delta, target + delta)
            for (cand in options) {
                val cc = cand.coerceIn(lo, hi)
                if (rangeCandidateValid(layout, moving, cc, draft, bilingual = false)) {
                    found = cc
                    break
                }
            }
            if (found != null) break
        }
        if (found == null) {
            val reason = if (rangeHasOccupiedContent(layout, draft.start, draft.end)) {
                "此处为空白区域或已达相邻边界"
            } else {
                "选区需包含至少一处有效内容"
            }
            return RangeMoveResult(draft, accepted = false, snapped = false, invalidReason = reason)
        }
        target = found
    }

    val next = if (moving == RangeBoundary.START) draft.copy(start = target) else draft.copy(end = target)
    val ok = layout.isRangeValid(next.start, next.end) && rangeHasOccupiedContent(layout, next.start, next.end)
    return RangeMoveResult(
        draft = if (ok) next else draft,
        accepted = ok,
        snapped = false,
        invalidReason = if (ok) null else "选区需保留有效内容且边界不交叉",
    )
}

internal fun rangeCanNudge(
    layout: ExportRangeLayout,
    draft: RangeDraft,
    moving: RangeBoundary,
    deltaCss: Double,
    bilingual: Boolean,
): Boolean = rangeNudge(layout, draft, moving, deltaCss, bilingual).accepted

/**
 * 精细微调：普通/仅译文按 deltaCss（如 ±1 / ±10 CSS px）自由微调（不吸附，但仍不交叉、不纯空白）；
 * 双语始终按整段边界步进到上/下一个合法成对段界（绝不切进段落内部）。
 */
internal fun rangeNudge(
    layout: ExportRangeLayout,
    draft: RangeDraft,
    moving: RangeBoundary,
    deltaCss: Double,
    bilingual: Boolean,
): RangeMoveResult {
    if (!deltaCss.isFinite() || abs(deltaCss) < 1e-9) {
        return RangeMoveResult(draft, accepted = false, snapped = false, invalidReason = null)
    }
    if (bilingual) {
        val cur = if (moving == RangeBoundary.START) draft.start else draft.end
        val anchors = rangeAnchorCandidates(layout, bilingual = true)
            .filter { it > 0.0 && it < layout.height }
        val ordered = if (deltaCss > 0) {
            anchors.filter { it > cur + 1e-3 }.sorted()
        } else {
            anchors.filter { it < cur - 1e-3 }.sortedDescending()
        }
        for (cand in ordered) {
            val s = if (moving == RangeBoundary.START) cand else draft.start
            val e = if (moving == RangeBoundary.END) cand else draft.end
            if (layout.accepts(s, e, true)) {
                return RangeMoveResult(
                    draft = RangeDraft(s, e),
                    accepted = true,
                    snapped = true,
                    invalidReason = null,
                )
            }
        }
        return RangeMoveResult(draft, accepted = false, snapped = false, invalidReason = "已到可调整段落边界")
    }
    val target = (if (moving == RangeBoundary.START) draft.start else draft.end) + deltaCss
    val next = rangeMoveBoundary(
        layout = layout,
        draft = draft,
        moving = moving,
        rawCss = target,
        snapEnabled = false,
        bilingual = false,
    )
    // 微调必须确实移动，若被空白回退让步导致原地不动则标记未接受（按钮可禁用）。
    val movedDelta = if (moving == RangeBoundary.START) next.draft.start - draft.start else next.draft.end - draft.end
    val moved = movedDelta * deltaCss > 1e-6
    return if (next.accepted && moved) next else next.copy(accepted = false)
}


/** 选区是否覆盖 layout.pairs 的每一个 pair（用于识别「完整邮件正文段落」）。 */
internal fun rangeCoversAllPairs(draft: RangeDraft, layout: ExportRangeLayout): Boolean {
    if (layout.pairs.isEmpty()) return false
    for (p in layout.pairs) {
        if (p.top < draft.start - 1e-4 || p.bottom > draft.end + 1e-4) return false
    }
    return true
}

/**
 * 生成「确认」前的最终复核：只通过 layout.selection() 生成 ExportSelection。
 * 双语必须整段匹配（accepts + selection 内 firstPair/lastPair 非空）；否则不可确认并给出明确原因。
 * 同时提示导出长度上限（来自 ExportRange.kt 的 maxExportRangeCssHeight），但不偷偷改选区。
 */
internal fun rangeEvaluateConfirm(
    layout: ExportRangeLayout?,
    draft: RangeDraft,
    bilingual: Boolean,
    maxSpanCss: Double? = null,
): Pair<ExportSelection?, String?> {
    val l = layout ?: return null to "邮件预览尚未就绪，请等待加载或重试"
    if (l.fingerprint.isBlank()) return null to "预览指纹缺失，请重新加载预览"
    if (bilingual) {
        if (l.pairInvalid || l.pairs.isEmpty()) {
            return null to EXPORT_BILINGUAL_UNPAIRED_REASON
        }
    }
    val sel = l.selection(draft.start, draft.end, bilingual)
        ?: return null to when {
            bilingual -> "双语必须完整包含整段配对（原文与译文不可切开），请拖动到段落边界或开启吸附"
            !l.accepts(draft.start, draft.end, false) -> "当前范围不可导出（可能包含固定定位、无有效内容或过窄）"
            else -> "选区无效，请调整上下边界"
        }
    if (bilingual && (sel.firstPair == null || sel.lastPair == null || sel.firstPair > sel.lastPair)) {
        return null to "双语选区缺少有效段落配对，无法确认"
    }
    if (maxSpanCss != null && maxSpanCss.isFinite() && maxSpanCss > 0.0 &&
        draft.span > maxSpanCss + 0.01
    ) {
        return null to "所选范围过长（超出单次最多 12 张长图上限），请缩小范围"
    }
    return sel to null
}

internal fun rangePairSummary(draft: RangeDraft, layout: ExportRangeLayout): String? {
    if (layout.pairs.isEmpty()) return null
    val touching = layout.touchingPairs(draft.start, draft.end)
    if (touching.isEmpty()) return "未覆盖任何段落"
    val ids = touching.map { it.id }.sorted()
    val contiguous = ids.size == (ids.last() - ids.first() + 1)
    val first = ids.first()
    val last = ids.last()
    val rangeText = if (first == last) "第 $first 段" else "第 $first–$last 段（共 ${ids.size} 段）"
    val orderNote = if (contiguous) "按纵向顺序" else "（段号不连续）"
    return if (layout.pairInvalid || !contiguous) "$rangeText · 段落映射不完整" else "$rangeText · $orderNote"
}

/** 中文文案集中在此，界面直接标明「吸附到段落/元素边界」与段号，不用模糊百分比代替段号。 */
internal fun rangeBottomSummaryText(
    draft: RangeDraft,
    layout: ExportRangeLayout?,
    bilingual: Boolean,
): String {
    val l = layout ?: return "正在测量邮件段落…"
    val startLabel = if (bilingual) {
        val nextPair = l.pairs.sortedBy { it.top }.firstOrNull { abs(it.top - draft.start) < 1.5 }
        if (nextPair != null) "第 ${nextPair.id} 段起始边界" else "自由位置"
    } else "文档内位置"
    val endLabel = if (bilingual) {
        val prevPair = l.pairs.sortedBy { it.bottom }.lastOrNull { abs(it.bottom - draft.end) < 1.5 }
        if (prevPair != null) "第 ${prevPair.id} 段结束边界" else "自由位置"
    } else "文档内位置"
    val pairPart = if (bilingual) {
        rangePairSummary(draft, l)?.let { " · $it" }.orEmpty()
    } else {
        val p = rangePairSummary(draft, l)
        if (p != null && !p.startsWith("未覆盖")) "\n参考段落（按实测段落框）：$p" else ""
    }
    val hCss = draft.span
    return "起点：$startLabel（${String.format(java.util.Locale.US, "%.0f", draft.start)} CSS px）\n" +
        "终点：$endLabel（${String.format(java.util.Locale.US, "%.0f", draft.end)} CSS px）\n" +
        "高度：${String.format(java.util.Locale.US, "%.0f", hCss)} CSS px$pairPart"
}

/**
 * 手柄拖至预览容器上/下边缘时的自动滚动速度（物理像素/秒，正值向下滚）。
 * 边缘死区 edgeZonePx 内速度随深入程度线性增强，离开边缘立即为 0，绝不残留惯性误滚。
 */
internal fun rangeAutoScrollVelocityPxPerSec(
    fingerLocalYPx: Float,
    viewportHeightPx: Int,
    edgeZonePx: Float,
    maxSpeedPxPerSec: Float,
): Float {
    if (viewportHeightPx <= 0 || !fingerLocalYPx.isFinite()) return 0f
    if (!edgeZonePx.isFinite() || edgeZonePx <= 0f || !maxSpeedPxPerSec.isFinite() || maxSpeedPxPerSec <= 0f) return 0f
    val zone = minOf(edgeZonePx.toDouble(), viewportHeightPx / 2.0)
    val y = fingerLocalYPx.toDouble()
    val topDepth = (zone - y) / zone
    val bottomDepth = (y - (viewportHeightPx - zone)) / zone
    return when {
        topDepth > 0.0 -> (-maxSpeedPxPerSec * topDepth.coerceIn(0.0, 1.0)).toFloat()
        bottomDepth > 0.0 -> (maxSpeedPxPerSec * bottomDepth.coerceIn(0.0, 1.0)).toFloat()
        else -> 0f
    }
}

/** 把物理像素滚轮目标换算成 scrollTo 的物理像素目标 y（WebView.scrollY 单位为物理像素）。 */
internal fun rangeScrollTargetYPx(
    currentScrollYPx: Int,
    deltaYPx: Float,
    maxScrollYPx: Int,
): Int {
    if (!deltaYPx.isFinite()) return currentScrollYPx.coerceAtLeast(0)
    val sum = currentScrollYPx.toLong() + deltaYPx.roundToInt().toLong()
    return sum.coerceIn(0L, maxOf(0, maxScrollYPx).toLong()).toInt()
}


/** 计算把文档 cssY 定位到预览可视区纵向中心所需的 WebView.scrollY（物理像素，夹取在 [0, maxScrollYPx]）。 */
internal fun rangeCenteredScrollYPx(
    cssY: Double,
    viewHeightPx: Int,
    viewWidthPx: Int,
    cssWidth: Double,
    maxScrollYPx: Int,
    fallbackScale: Double = 1.0,
): Int {
    if (viewHeightPx <= 0 || viewWidthPx <= 0) return 0
    val scale = rangeEffectiveScale(viewWidthPx, cssWidth, fallbackScale)
    if (!scale.isFinite() || scale <= 0.0 || !cssY.isFinite()) return 0
    val target = (cssY * scale - viewHeightPx / 2.0).roundToInt()
    return target.coerceIn(0, maxOf(0, maxScrollYPx))
}

/** 边界贴边可视容差（物理 px）：绘制、手柄命中与屏外 chip 判定共用同一阈值。 */
internal const val RANGE_EDGE_TOLERANCE_PX = 1f

/**
 * 单个手柄的绘制/命中共享几何：
 * - visible：真实边界落在 [-1px, canvasHeightPx + 1px] 内（含 start=0 / end=sh 贴边）。
 * - boundaryLocalYPx：真实边界线位置（不随 pill 内夹移动），不可见时为 NaN。
 * - pillCenterLocalYPx：可见时向内夹取安全边距后的 pill 中心 y；不可见时为 NaN（不画也不命中）。
 */
internal data class RangeHandleVisual(
    val boundaryLocalYPx: Float,
    val pillCenterLocalYPx: Float,
    val visible: Boolean,
)

internal fun rangeHandleVisual(
    boundaryLocalYPx: Float,
    canvasHeightPx: Float,
    pillSafeMarginPx: Float,
): RangeHandleVisual {
    if (!boundaryLocalYPx.isFinite() || !canvasHeightPx.isFinite() || canvasHeightPx <= 0f ||
        !pillSafeMarginPx.isFinite() || pillSafeMarginPx < 0f
    ) {
        return RangeHandleVisual(Float.NaN, Float.NaN, false)
    }
    val visible = boundaryLocalYPx >= -RANGE_EDGE_TOLERANCE_PX &&
        boundaryLocalYPx <= canvasHeightPx + RANGE_EDGE_TOLERANCE_PX
    if (!visible) return RangeHandleVisual(Float.NaN, Float.NaN, false)
    val safe = minOf(pillSafeMarginPx, canvasHeightPx / 2f)
    val pillCenter = boundaryLocalYPx.coerceIn(safe, (canvasHeightPx - safe).coerceAtLeast(safe))
    return RangeHandleVisual(boundaryLocalYPx, pillCenter, true)
}

/**
 * 边界在预览可视区内的指示位置：仅当真实边界超出 [-1px, sh+1px]（与手柄不可见同容差）时标记屏外 chip，
 * 避免边界贴边可见可拖时浮动 chip 与手柄重叠；clamped 始终在 [0, viewHeight] 内。
 */
internal fun rangeHandleScreenState(
    boundaryCss: Double,
    viewHeightPx: Int,
    viewWidthPx: Int,
    cssWidth: Double,
    scrollYPx: Int,
    fallbackScale: Double = 1.0,
): Triple<Boolean, Boolean, Float> {
    val local = rangeCssYToLocalPx(boundaryCss, viewWidthPx, cssWidth, scrollYPx, fallbackScale)
    val above = local.isFinite() && local < -RANGE_EDGE_TOLERANCE_PX
    val below = local.isFinite() && viewHeightPx > 0 && local > viewHeightPx + RANGE_EDGE_TOLERANCE_PX
    val clamped = when {
        !local.isFinite() || viewHeightPx <= 0 -> 0f
        above -> 0f
        below -> viewHeightPx.toFloat()
        else -> local.coerceIn(0f, viewHeightPx.toFloat())
    }
    return Triple(above, below, clamped)
}

/**
 * 拖拽目标 CSS y：保持按下时手指相对「真实边界本地 y」的偏移，
 * 使按在 pill 非中心或贴边内夹 pill 上时越过 touchSlop 不跳变；自动滚动改变 scrollYPx 时同样连续跟随。
 */
internal fun rangeDragTargetCssY(
    fingerWebLocalYPx: Float,
    grabOffsetWebPx: Float,
    viewWidthPx: Int,
    cssWidth: Double,
    scrollYPx: Int,
    fallbackScale: Double = 1.0,
): Double {
    if (!fingerWebLocalYPx.isFinite() || !grabOffsetWebPx.isFinite()) return Double.NaN
    return rangeTouchLocalPxToCssY(
        localYPx = fingerWebLocalYPx - grabOffsetWebPx,
        viewWidthPx = viewWidthPx,
        cssWidth = cssWidth,
        scrollYPx = scrollYPx,
        fallbackScale = fallbackScale,
    )
}


/**
 * Overlay（Compose 遮罩层）本地物理 y → WebView 本地物理 y。
 * overlayTopInWindowPx 取 LayoutCoordinates.localToWindow(Offset(0,0)).y，
 * webTopInWindowPx 取 webView.getLocationInWindow() 的 y，二者同为 Dialog 窗口坐标系的物理像素，
 * 天然消掉安全区/边框/padding 偏移，绝不按屏高估算。
 */
internal fun rangeOverlayToWebLocalYPx(
    overlayLocalYPx: Float,
    overlayTopInWindowPx: Float,
    webTopInWindowPx: Int,
): Float = overlayLocalYPx + overlayTopInWindowPx - webTopInWindowPx.toFloat()

/**
 * 手柄命中判定：与绘制共用 rangeHandleVisual 的 pill 中心与 ±1px 可见容差，
 * 限制在中央手柄横向区域 + 纵向半径内；真屏外（<-1 或 >sh+1）不命中，避免误挡 WebView 纵向浏览与边缘 chip。
 */
internal fun rangeHitTestHandle(
    localYPx: Float,
    localXPx: Float,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    startLocalYPx: Float,
    endLocalYPx: Float,
    grabRadiusYPx: Float,
    maxGrabHalfWidthPx: Float,
    pillSafeMarginPx: Float,
): RangeBoundary? {
    if (canvasWidthPx <= 0f || canvasHeightPx <= 0f || grabRadiusYPx <= 0f ||
        !canvasWidthPx.isFinite() || !canvasHeightPx.isFinite() || !grabRadiusYPx.isFinite() ||
        !maxGrabHalfWidthPx.isFinite() || maxGrabHalfWidthPx <= 0f
    ) {
        return null
    }
    if (!localYPx.isFinite() || !localXPx.isFinite()) return null
    if (localYPx < -RANGE_EDGE_TOLERANCE_PX || localYPx > canvasHeightPx + RANGE_EDGE_TOLERANCE_PX) return null
    val cx = canvasWidthPx / 2f
    val halfW = minOf(maxGrabHalfWidthPx, canvasWidthPx * 0.42f)
    if (abs(localXPx - cx) > halfW) return null
    val startVisual = rangeHandleVisual(startLocalYPx, canvasHeightPx, pillSafeMarginPx)
    val endVisual = rangeHandleVisual(endLocalYPx, canvasHeightPx, pillSafeMarginPx)
    val dStart = if (startVisual.visible) abs(localYPx - startVisual.pillCenterLocalYPx) else Float.POSITIVE_INFINITY
    val dEnd = if (endVisual.visible) abs(localYPx - endVisual.pillCenterLocalYPx) else Float.POSITIVE_INFINITY
    val withinStart = dStart <= grabRadiusYPx
    val withinEnd = dEnd <= grabRadiusYPx
    return when {
        withinStart && withinEnd -> if (dStart <= dEnd) RangeBoundary.START else RangeBoundary.END
        withinStart -> RangeBoundary.START
        withinEnd -> RangeBoundary.END
        else -> null
    }
}
