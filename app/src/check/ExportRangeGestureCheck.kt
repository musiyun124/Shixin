package app.shixin.mail

import kotlin.math.abs

/**
 * ExportRangeGestures.kt 纯 JVM 专项测试（不触碰 Android / WebView / Compose / org.json）。
 *
 * 独立运行方式（F 接入 check-mail.sh 时可将 ExportRangeGestures.kt 与本文件加入 sources 后运行 main）：
 * 用 Kotlin 编译器编译 ExportConfig.kt / ExportPlan.kt / ExportRange.kt / ExportRangeGestures.kt
 * 与本文件（及最小纯 JVM 桩 ExportTranslationContent，classpath 含 kotlin-stdlib），
 * 然后执行主类 app.shixin.mail.ExportRangeGestureCheckKt。
 */
private var gestureAssertCount = 0

private fun expectGesture(cond: Boolean, msg: () -> String = { "gesture assertion failed" }) {
    gestureAssertCount++
    if (!cond) {
        val frame = Throwable().stackTrace.firstOrNull { it.methodName == "main" }
        throw AssertionError("[line ${frame?.lineNumber}] ${msg()}")
    }
}

private fun expectNear(actual: Double, expected: Double, tol: Double = 1e-6, label: String = "") {
    expectGesture(actual.isFinite() && abs(actual - expected) <= tol) {
        "$label expected=$expected actual=$actual"
    }
}

private fun testLayout(
    height: Double = 2000.0,
    cssWidth: Double = 400.0,
    fingerprint: String = "fp-gesture-1",
    anchors: List<Double> = listOf(0.0, 50.0, 100.0, 140.0, 160.0, 200.0, 500.0, 700.0, 2000.0),
    pairs: List<ExportPairBounds> = emptyList(),
    occupied: List<ExportOccupiedRange> = listOf(
        ExportOccupiedRange(10.0, 200.0),
        ExportOccupiedRange(500.0, 700.0),
        ExportOccupiedRange(1000.0, 1500.0),
    ),
    pairInvalid: Boolean = false,
    fixedCount: Int = 0,
): ExportRangeLayout = ExportRangeLayout(
    height = height,
    width = cssWidth,
    cssWidth = cssWidth,
    scale = 2.0,
    fingerprint = fingerprint,
    anchors = anchors,
    pairs = pairs,
    occupied = occupied,
    pairInvalid = pairInvalid,
    fixedCount = fixedCount,
    content = if (pairs.isNotEmpty()) ExportContent.BILINGUAL else ExportContent.ORIGINAL,
    language = "zh-CN",
)


private fun runCoordinateChecks() {
    // 1) 物理 px → CSS 与 CSS → 本地物理 px：宽 1080px 显示 400 CSS px，scale = 2.7，scrollY 物理 240px
    val viewW = 1080
    val scrollY = 240
    val css = rangeTouchLocalPxToCssY(localYPx = 300f, viewWidthPx = viewW, cssWidth = 400.0, scrollYPx = scrollY)
    expectNear(css, (300.0 + 240.0) / 2.7, label = "touch local px + physical scrollY -> css")
    val back = rangeCssYToLocalPx(css, viewW, 400.0, scrollY)
    expectNear(back.toDouble(), 300.0, tol = 1e-3, label = "css -> local px round trip")

    // 与 ExportRangeDom 的换算契约一致（同样的输入产生同样的结果）
    val domCss = exportCssYForTouchRef(300f, viewW, 400.0, 240f)
    expectNear(css, domCss, label = "matches ExportRangeDom exportCssYForTouch contract")

    // 非整数缩放（view 宽 983px，cssWidth 400 -> scale = 2.4575）与较大 scrollY
    val w2 = 983
    val s2 = 4321
    val c2 = rangeTouchLocalPxToCssY(15f, w2, 400.0, s2)
    expectNear(c2, (15.0 + s2) / (w2 / 400.0), label = "non integer scale touch")
    val l2 = rangeCssYToLocalPx(c2, w2, 400.0, s2)
    expectNear(l2.toDouble(), 15.0, tol = 1e-3, label = "non integer round trip")

    // 未夹取 rawCss 允许越界，rangeClampCss 夹取到 [0, height]
    expect(rangeTouchLocalPxToCssY(0f, viewW, 400.0, 0) == 0.0)
    expectNear(rangeClampCss(-50.0, 2000.0), 0.0)
    expectNear(rangeClampCss(9999.0, 2000.0), 2000.0)

    // 2) Overlay → WebView 本地物理 y：考虑安全区/顶栏/边框导致的 overlayTopInWindow 与 webTopInWindow 差
    // overlay 窗口顶 y=180，WebView 窗口顶 y=186（差 6px 边框/padding），overlay 本地 y=200 -> WebView 本地 y=194
    val webLocal = rangeOverlayToWebLocalYPx(overlayLocalYPx = 200f, overlayTopInWindowPx = 180f, webTopInWindowPx = 186)
    expectNear(webLocal.toDouble(), 194.0, label = "overlay offset -> web local px")
    val webLocal2 = rangeOverlayToWebLocalYPx(overlayLocalYPx = 50f, overlayTopInWindowPx = 240f, webTopInWindowPx = 180)
    expectNear(webLocal2.toDouble(), 110.0, label = "overlay window offset delta")

    // 3) 滚动偏移：同一 CSS 边界在滚动 600px 后相对 WebView 本地 y 减少 600px
    val lBefore = rangeCssYToLocalPx(1000.0, viewW, 400.0, 0)
    val lAfter = rangeCssYToLocalPx(1000.0, viewW, 400.0, 600)
    expectNear((lBefore - lAfter).toDouble(), 600.0, tol = 1e-3, label = "scrollY reduces local y by physical px")

    // 居中定位目标 scrollY 物理像素：cssY=1000 -> 物理 2700 - height/2(500) = 2200
    val centerScroll = rangeCenteredScrollYPx(1000.0, viewHeightPx = 1000, viewWidthPx = viewW, cssWidth = 400.0, maxScrollYPx = 9000)
    expectGesture(centerScroll == 2200, { "centerScroll expected 2200 got $centerScroll" })
    val clampedTop = rangeCenteredScrollYPx(10.0, 1000, viewW, 400.0, maxScrollYPx = 9000)
    val clampedBottom = rangeCenteredScrollYPx(1900.0, 1000, viewW, 400.0, maxScrollYPx = 4200)
    // scale=2.7：1900*2.7 - 500 = 4630，若上限为 4200 则夹取到 4200，上限为 9000 时保持 4630 不夹取
    val unclampedBottom = rangeCenteredScrollYPx(1900.0, 1000, viewW, 400.0, maxScrollYPx = 9000)
    expectGesture(clampedTop == 0 && clampedBottom == 4200, { "centered scroll clamped to [0, max]: top=$clampedTop bottom=$clampedBottom" })
    expectGesture(unclampedBottom == 4630 && unclampedBottom < 9000, { "centered scroll unclamped expected 4630 got $unclampedBottom" })

    // 4) 边沿自动滚动：上沿向上（负速度）、下沿向下（正速度）、中部 0、越界不溢出
    val topV = rangeAutoScrollVelocityPxPerSec(10f, 1000, edgeZonePx = 100f, maxSpeedPxPerSec = 800f)
    val bottomV = rangeAutoScrollVelocityPxPerSec(990f, 1000, edgeZonePx = 100f, maxSpeedPxPerSec = 800f)
    val midV = rangeAutoScrollVelocityPxPerSec(500f, 1000, edgeZonePx = 100f, maxSpeedPxPerSec = 800f)
    expectGesture(topV < 0f && bottomV > 0f && midV == 0f, { "edge auto scroll direction wrong" })
    expectNear(topV.toDouble(), -720.0, tol = 1e-3)
    expectNear(bottomV.toDouble(), 720.0, tol = 1e-3)
    expectGesture(rangeAutoScrollVelocityPxPerSec(-50f, 1000, 100f, 800f) < 0f)
    expectGesture(rangeAutoScrollVelocityPxPerSec(10f, 1000, 0f, 800f) == 0f)

    expectGesture(rangeScrollTargetYPx(100, -500f, maxScrollYPx = 2000) == 0)
    expectGesture(rangeScrollTargetYPx(1900, 500f, maxScrollYPx = 2000) == 2000)
    expectGesture(rangeScrollTargetYPx(100, 25.4f, maxScrollYPx = 2000) == 125)

    // 屏外边界状态：above/below 标记准确，且只在 [0, viewHeight] 内给出提示位置
    val (sa, sb, sp) = rangeHandleScreenState(100.0, 1000, viewW, 400.0, scrollYPx = 2000)
    val (ea, eb, ep) = rangeHandleScreenState(1500.0, 1000, viewW, 400.0, scrollYPx = 0)
    expectGesture(sa && !sb && sp == 0f, { "start above screen flagged" })
    expectGesture(!ea && eb && ep == 1000f, { "end below screen flagged" })
}


private fun runHitAndIntentChecks() {
    // 手柄命中：中央手柄横向范围内命中上/下；两侧普通正文区域不命中；真屏外不命中，避免误触。
    expectGesture(rangeHitTestHandle(100f, 200f, 400f, 800f, 100f, 700f, 50f, 100f, 16f) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(702f, 200f, 400f, 800f, 100f, 700f, 50f, 100f, 16f) == RangeBoundary.END)
    expectGesture(rangeHitTestHandle(300f, 40f, 400f, 800f, 100f, 700f, 50f, 100f, 16f) == null, { "正文左右两侧不误劫持" })
    expectGesture(rangeHitTestHandle(300f, 200f, 400f, 800f, 100f, 700f, 50f, 100f, 16f) == null)

    // P0 回归：首次默认全文 start=0、end=sh(800)，两个贴边手柄都必须绘制可见且能命中。
    val fullTop = rangeHandleVisual(0f, 800f, 16f)
    val fullBottom = rangeHandleVisual(800f, 800f, 16f)
    expectGesture(fullTop.visible && fullBottom.visible, { "start=0/end=sh 贴边手柄必须可见" })
    expectNear(fullTop.boundaryLocalYPx.toDouble(), 0.0, label = "起点边界线画真实位置 0")
    expectNear(fullTop.pillCenterLocalYPx.toDouble(), 16.0, label = "起点 pill 中心向内夹取安全边距")
    expectNear(fullBottom.boundaryLocalYPx.toDouble(), 800.0, label = "终点边界线画真实位置 sh")
    expectNear(fullBottom.pillCenterLocalYPx.toDouble(), 784.0, label = "终点 pill 中心向内夹取安全边距")

    // 0 和 800（真实边界线处）以及内夹后的 pill 中心处都必须命中对应手柄
    expectGesture(rangeHitTestHandle(0f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == RangeBoundary.START, { "y=0 必须命中起点" })
    expectGesture(rangeHitTestHandle(16f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == RangeBoundary.START, { "起点 pill 中心命中" })
    expectGesture(rangeHitTestHandle(800f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == RangeBoundary.END, { "y=800 必须命中终点" })
    expectGesture(rangeHitTestHandle(784f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == RangeBoundary.END, { "终点 pill 中心命中" })

    // -50 和 850 真屏外不命中；即使手指距内夹 pill 中心在 grabRadius 内（大半径近边场景）也绝不命中。
    expectGesture(rangeHitTestHandle(-50f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == null, { "y=-50 不命中" })
    expectGesture(rangeHitTestHandle(850f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == null, { "y=850 不命中" })
    expectGesture(rangeHitTestHandle(10f, 200f, 400f, 800f, -50f, 700f, 50f, 100f, 16f) == null, { "起点在-50真屏外不命中" })
    expectGesture(rangeHitTestHandle(790f, 200f, 400f, 800f, 100f, 850f, 50f, 100f, 16f) == null, { "终点在850真屏外不命中" })
    expectGesture(rangeHitTestHandle(-20f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == null, { "距 pill 中心仅 36px 但在 -1px 容差外仍不命中" })
    expectGesture(rangeHitTestHandle(820f, 200f, 400f, 800f, 0f, 800f, 50f, 100f, 16f) == null, { "距 pill 中心仅 36px 但在 sh+1px 容差外仍不命中" })

    // 可见容差边界 [-1, sh+1]：恰在容差内可见可命中，超出 1px 即不可见也不命中，且 chip 容差一致。
    expectGesture(rangeHandleVisual(-1f, 800f, 16f).visible && rangeHandleVisual(801f, 800f, 16f).visible)
    expectGesture(!rangeHandleVisual(-1.01f, 800f, 16f).visible && !rangeHandleVisual(801.01f, 800f, 16f).visible)
    expectGesture(!rangeHandleVisual(Float.NaN, 800f, 16f).visible)
    expectGesture(rangeHitTestHandle(10f, 200f, 400f, 800f, -1f, 700f, 50f, 100f, 16f) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(10f, 200f, 400f, 800f, -1.5f, 700f, 50f, 100f, 16f) == null, { "起点真屏外(-1.5px)不命中" })
    expectGesture(rangeHitTestHandle(790f, 200f, 400f, 800f, 100f, 801f, 50f, 100f, 16f) == RangeBoundary.END)
    expectGesture(rangeHitTestHandle(790f, 200f, 400f, 800f, 100f, 801.5f, 50f, 100f, 16f) == null, { "终点真屏外(801.5px)不命中" })
    // chip 与手柄可见性同容差：start=0 / end=sh 不显示屏外 chip；<-1 / >sh+1 才显示
    val cssW = 400.0
    val viewW = 1080 // scale = 2.7
    val (s0a, s0b, _) = rangeHandleScreenState(0.0, 800, viewW, cssW, scrollYPx = 0)
    val (e0a, e0b, _) = rangeHandleScreenState(800.0 / 2.7, 800, viewW, cssW, scrollYPx = 0)
    expectGesture(!s0a && !s0b && !e0a && !e0b, { "贴边可见手柄不显示浮动 chip" })
    val (saOut, _, _) = rangeHandleScreenState(-10.0 / 2.7, 800, viewW, cssW, scrollYPx = 0)
    val (_, ebOut, _) = rangeHandleScreenState(810.0 / 2.7, 800, viewW, cssW, scrollYPx = 0)
    expectGesture(saOut && ebOut, { "真屏外边界显示浮动 chip" })

    // 近邻：两手柄接近重叠时取距 pill 中心最近者；平局（195）按原规则归 START。
    expectGesture(rangeHitTestHandle(194f, 200f, 400f, 800f, 180f, 210f, 40f, 100f, 16f) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(195f, 200f, 400f, 800f, 180f, 210f, 40f, 100f, 16f) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(196f, 200f, 400f, 800f, 180f, 210f, 40f, 100f, 16f) == RangeBoundary.END)
    expectGesture(rangeHitTestHandle(205f, 200f, 400f, 800f, 180f, 210f, 40f, 100f, 16f) == RangeBoundary.END)
    // 贴边近邻：两个边界原始位置接近时，内夹后中心可能靠近，仍按 pill 中心距离裁决。
    expectGesture(rangeHitTestHandle(15f, 200f, 400f, 800f, 2f, 20f, 40f, 100f, 16f) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(19f, 200f, 400f, 800f, 2f, 20f, 40f, 100f, 16f) == RangeBoundary.END)

    // 高密度（3.5x 与 2.625x 非整数密度）：dp 换算成 px 后同一纯函数绘制与命中一致。
    val margin35 = 16f * 3.5f // 56px
    val radius35 = 26f * 3.5f // 91px
    val halfW35 = 92f * 3.5f
    val cx35 = 720f // canvasWidth=1440 的中心，横向半宽限制为 min(322, 1440*0.42)=322
    expectGesture(rangeHitTestHandle(0f, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(3000f, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == RangeBoundary.END)
    expectGesture(rangeHitTestHandle(margin35, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(3000f - margin35, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == RangeBoundary.END)
    expectGesture(rangeHitTestHandle(-50f, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == null)
    expectGesture(rangeHitTestHandle(3050f, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == null)
    expectGesture(rangeHitTestHandle(-30f, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == null, { "高密度下屏外也不因大半径误命中" })
    expectGesture(rangeHitTestHandle(3030f, cx35, 1440f, 3000f, 0f, 3000f, radius35, halfW35, margin35) == null)
    val margin2625 = 16f * 2.625f // 42px
    val radius2625 = 26f * 2.625f // 68.25px
    expectGesture(rangeHitTestHandle(0f, 525f, 1080f, 2400f, 0f, 2400f, radius2625, 241.5f, margin2625) == RangeBoundary.START)
    expectGesture(rangeHitTestHandle(2400f, 525f, 1080f, 2400f, 0f, 2400f, radius2625, 241.5f, margin2625) == RangeBoundary.END)
    expectGesture(rangeHitTestHandle(-50f, 525f, 1080f, 2400f, 0f, 2400f, radius2625, 241.5f, margin2625) == null)
    expectGesture(rangeHitTestHandle(2450f, 525f, 1080f, 2400f, 0f, 2400f, radius2625, 241.5f, margin2625) == null)

    // 按下处与真实边界偏移保持：贴边 start=0（pill 中心 42px）按在 y=30px 处（偏移 30px），
    // 过 touchSlop 移动 20px 到 y=50px 时：目标本地 y = fingerWebY - grabOffset = 50 - 30 = 20，
    // 恰好等于按下边界 0 + 手指位移 20，无 pill 中心跳变。
    val fingerDownWebY = 30f
    val grabOffset = fingerDownWebY - 0f
    val fingerMoveWebY = 50f // 向下移动 20px（超过 touchSlop）
    val targetCssMove = rangeDragTargetCssY(fingerMoveWebY, grabOffset, viewW, cssW, scrollYPx = 0)
    val targetLocalMove = rangeCssYToLocalPx(targetCssMove, viewW, cssW, scrollYPx = 0)
    expectNear(targetLocalMove.toDouble(), 20.0, tol = 1e-3, label = "拖拽起点为手指位移而非 pill 中心位移")
    expectNear(targetLocalMove.toDouble() - 0.0, (fingerMoveWebY - fingerDownWebY).toDouble(), tol = 1e-3)

    // 自动滚动：手指停在屏幕同一位置，scrollY 增加 270px（100 CSS px），边界 CSS 同步增加 100 CSS px，偏移保持不变。
    val cssBeforeScroll = rangeDragTargetCssY(fingerMoveWebY, grabOffset, viewW, cssW, scrollYPx = 0)
    val cssAfterScroll = rangeDragTargetCssY(fingerMoveWebY, grabOffset, viewW, cssW, scrollYPx = 270)
    expectNear(cssAfterScroll - cssBeforeScroll, 100.0, tol = 1e-6, label = "自动滚动按 scrollY 增量连续移动边界")
    val localAfterScroll = rangeCssYToLocalPx(cssAfterScroll, viewW, cssW, scrollYPx = 270)
    expectNear(localAfterScroll.toDouble(), 20.0, tol = 1e-3, label = "自动滚动后本地边界仍保持按下偏移")
    expectGesture(rangeDragTargetCssY(Float.NaN, 0f, viewW, cssW, 0).isNaN())

    // 手势意图：横向明显占优不抢滚动；纵向位移超过 touchSlop 才进入 MOVE_HANDLE
    expectGesture(rangeDragIntent(2f, 3f, touchSlopPx = 12f) == RangeDragIntent.UNDECIDED)
    expectGesture(rangeDragIntent(60f, 15f, touchSlopPx = 12f) == RangeDragIntent.SCROLL_WEBVIEW)
    expectGesture(rangeDragIntent(5f, -30f, touchSlopPx = 12f) == RangeDragIntent.MOVE_HANDLE)

    val s = RangeDragSession()
    s.onDown()
    expectGesture(!s.onMove(1f, 4f, 12f) && !s.isDraggingHandle)
    expectGesture(!s.onMove(40f, 8f, 12f) && !s.isDraggingHandle)
    expectGesture(!s.onMove(2f, 80f, 12f) && !s.isDraggingHandle, { "一旦判定横向滚动，本次手势锁死不再劫持" })
    s.onDown()
    expectGesture(!s.onMove(2f, 3f, 12f))
    expectGesture(s.onMove(3f, 20f, 12f) && s.isDraggingHandle)
    expectGesture(s.onMove(80f, 2f, 12f) && s.isDraggingHandle, { "开始拖手柄后横向偏移不切换为滚动" })
    s.onDown()
    expectGesture(!s.isDraggingHandle)
}

private fun runMoveSnapAndNudgeChecks() {
    val layout = testLayout()
    val full = rangeFullDraft(layout, bilingual = false)
    expectGesture(full.start == 0.0 && full.end == 2000.0)

    // 1) 吸附开启：100 附近 (容差 10) 吸附到 100；吸附关闭：落在自由位置 97.5
    val d0 = RangeDraft(50.0, 700.0)
    val snapped = rangeMoveBoundary(layout, d0, RangeBoundary.START, 103.0, snapEnabled = true, snapToleranceCss = 10.0, bilingual = false)
    expectGesture(snapped.accepted && snapped.snapped && snapped.draft.start == 100.0, { "should snap to 100: ${snapped.draft}" })

    val free = rangeMoveBoundary(layout, d0, RangeBoundary.START, 103.0, snapEnabled = false, snapToleranceCss = 10.0, bilingual = false)
    expectGesture(free.accepted && !free.snapped && free.draft.start == 103.0, { "snap off should be free: ${free.draft}" })

    // 普通模式允许自由精细调（±1 CSS px 微移），不强制整段
    val n1 = rangeNudge(layout, free.draft, RangeBoundary.START, 1.0, bilingual = false)
    val n2 = rangeNudge(layout, n1.draft, RangeBoundary.START, -10.0, bilingual = false)
    expectGesture(n1.accepted && abs(n1.draft.start - 104.0) < 1e-6, { "nudge +1: ${n1.draft}" })
    expectGesture(n2.accepted && abs(n2.draft.start - 94.0) < 1e-6, { "nudge -10: ${n2.draft}" })
    // 微调到纯空白深处被拒绝且不会跳进空白区
    val blankStart = RangeDraft(500.0, 700.0)
    val blankDraft = RangeDraft(205.0, 298.0)
    expectGesture(!layout.accepts(blankDraft.start, blankDraft.end, false), { "中间纯空白 (200..300) 本身不可选" })
    // 若当前选区有效 [500,700)，试图把终点拖进纯空白 250，工具夹取后必须仍含有效内容或拒绝
    val intoBlank = rangeMoveBoundary(layout, blankStart, RangeBoundary.START, 230.0, snapEnabled = false, bilingual = false)
    val movedDraft = intoBlank.draft
    if (intoBlank.accepted) {
        expectGesture(rangeHasOccupiedContent(layout, movedDraft.start, movedDraft.end), { "移动后绝不纯空白" })
    } else {
        expectGesture(movedDraft == blankStart)
    }

    // 2) 反向夹取：起点向下拖过终点，夹在 end - minSpan；终点向上拖过起点，夹在 start + minSpan，绝不交换
    val tight = RangeDraft(100.0, 200.0)
    val crossStart = rangeMoveBoundary(layout, tight, RangeBoundary.START, 999.0, snapEnabled = false, bilingual = false)
    expectGesture(crossStart.draft.start < crossStart.draft.end, { "start/end must never cross" })
    expectNear(crossStart.draft.start, 200.0 - EXPORT_RANGE_MIN_SPAN_CSS)
    val crossEnd = rangeMoveBoundary(layout, tight, RangeBoundary.END, 1.0, snapEnabled = false, bilingual = false)
    expectGesture(crossEnd.draft.start < crossEnd.draft.end, { "end < start forbidden" })
    expectNear(crossEnd.draft.end, 100.0 + EXPORT_RANGE_MIN_SPAN_CSS)

    // 3) 双语：只吸附到成对段落 top/bottom 且 layout.accepts 通过的位置；绝不按比例猜测段号
    val pairs = listOf(
        ExportPairBounds(1, 100.0, 150.0),
        ExportPairBounds(2, 160.0, 210.0),
        ExportPairBounds(3, 220.0, 270.0),
        ExportPairBounds(4, 280.0, 330.0),
    )
    val bi = testLayout(
        height = 400.0,
        pairs = pairs,
        occupied = pairs.map { ExportOccupiedRange(it.top, it.bottom) },
        anchors = listOf(0.0, 100.0, 150.0, 160.0, 210.0, 220.0, 270.0, 280.0, 330.0, 400.0),
    )
    val biDraft0 = RangeDraft(100.0, 210.0)
    expectGesture(rangeEvaluateConfirm(bi, biDraft0, bilingual = true).first != null)

    // 双语关吸附切进 pair 内部 -> 不能确认，明确提示整段
    val cutInside = rangeMoveBoundary(bi, biDraft0, RangeBoundary.END, 200.0, snapEnabled = false, bilingual = true)
    expectNear(cutInside.draft.end, 200.0)
    val (cutSel, cutReason) = rangeEvaluateConfirm(bi, cutInside.draft, bilingual = true)
    expectGesture(cutSel == null && cutReason != null && "整段" in cutReason, { "双语切进 pair 内部禁止确认: $cutReason" })

    // 双语开吸附靠近 pair2 下边界 210 (208) -> 吸附到 210 而非 208，且 selection 段号为 1..2
    val biSnapped = rangeMoveBoundary(bi, biDraft0, RangeBoundary.END, 208.0, snapEnabled = true, snapToleranceCss = 10.0, bilingual = true)
    expectGesture(biSnapped.snapped && biSnapped.draft.end == 210.0, { "bilingual snap to pair bottom: ${biSnapped.draft}" })
    val (biSel, _) = rangeEvaluateConfirm(bi, biSnapped.draft, bilingual = true)
    expectGesture(biSel != null && biSel.firstPair == 1 && biSel.lastPair == 2)

    // 双语微调按整段上下段界（含 top/bottom 锚点）移动：终点从 pair2.bottom=210 向下到下一个段界 pair3.top=220，
    // 仍完整覆盖第 1–2 段且不切入第 3 段（220..270）；再向下步进一次才到 pair3.bottom=270。
    val biNext = rangeNudge(bi, biDraft0, RangeBoundary.END, 1.0, bilingual = true)
    expectGesture(biNext.accepted && biNext.draft.end == 220.0, { "bilingual nudge next pair boundary: ${biNext.draft}" })
    val biNextSel = rangeEvaluateConfirm(bi, biNext.draft, bilingual = true).first
    expectGesture(biNextSel != null && biNextSel.firstPair == 1 && biNextSel.lastPair == 2)
    val biNext2 = rangeNudge(bi, biNext.draft, RangeBoundary.END, 1.0, bilingual = true)
    expectGesture(biNext2.accepted && biNext2.draft.end == 270.0, { "bilingual nudge second step to pair3.bottom: ${biNext2.draft}" })
    val biPrev = rangeNudge(bi, biDraft0, RangeBoundary.START, -1.0, bilingual = true)
    // pair1 前面没有更早合法段界，禁止切进 pair 前无对空白导致 selection 为 null 或跳不到时安全拒绝
    if (biPrev.accepted) {
        expectGesture(rangeEvaluateConfirm(bi, biPrev.draft, true).first != null)
    }

    // 双语无映射（pairs 为空或 pairInvalid）不能确认
    val noPairs = testLayout(pairs = emptyList())
    val (npSel, npReason) = rangeEvaluateConfirm(noPairs, RangeDraft(10.0, 1500.0), bilingual = true)
    expectGesture(npSel == null && npReason != null, { "无段落映射双语不可确认" })
    val badPairs = bi.copy(pairInvalid = true)
    expectGesture(rangeEvaluateConfirm(badPairs, RangeDraft(100.0, 210.0), true).first == null)

    // 文案包含真实段号，不含按百分比猜测的段号
    val summary = rangeBottomSummaryText(RangeDraft(100.0, 210.0), bi, bilingual = true)
    expectGesture("第 1–2 段" in summary, { "summary should name exact pair numbers: $summary" })
    expectGesture("%" !in summary, { "summary must not guess by percentage" })
}


private fun runRestoreAndConfirmChecks() {
    val layout = testLayout()
    val prev = layout.selection(500.0, 700.0, bilingual = false)!!.copy(
        expectedBodyTop = layout.bodyTop,
    )

    // 同指纹且当前排版仍合法 -> 恢复初值草稿（restoredInitial=true，但 confirm 仍需用户显式点击）
    val r1 = rangeInitialDraft(layout, prev, bilingual = false)
    expectGesture(r1.restoredInitial && r1.draft == RangeDraft(500.0, 700.0) && r1.notice != null)
    expectGesture(r1.notice!!.contains("尚未写回") || r1.notice!!.contains("确认"))

    // 指纹变化（内容/译文/排版 HTML 变化）-> 明确提醒排版/内容已变化，回完整草稿，不恢复旧选区
    val stale = prev.copy(fingerprint = "fp-old-stale")
    val r2 = rangeInitialDraft(layout, stale, bilingual = false)
    expectGesture(!r2.restoredInitial && r2.layoutChanged, { "stale fingerprint must set layoutChanged" })
    expectGesture(r2.draft == RangeDraft(0.0, layout.height))
    expectGesture(r2.notice != null && "变化" in r2.notice && "重新确认" in r2.notice)

    // 同指纹但上次选区在当前布局校验不通过（如双语对不齐） -> 不硬恢复，回退有效完整范围并提示
    val pairs = listOf(
        ExportPairBounds(1, 100.0, 150.0),
        ExportPairBounds(2, 160.0, 210.0),
    )
    val bi = testLayout(
        height = 400.0,
        pairs = pairs,
        occupied = pairs.map { ExportOccupiedRange(it.top, it.bottom) },
        anchors = listOf(0.0, 100.0, 150.0, 160.0, 210.0, 400.0),
    )
    val badInitial = bi.selection(100.0, 210.0, true)!!.copy(end = 205.0)
    val r3 = rangeInitialDraft(bi, badInitial, bilingual = true)
    expectGesture(!r3.restoredInitial && r3.layoutChanged && r3.notice != null)
    expectGesture(rangeEvaluateConfirm(bi, r3.draft, bilingual = true).first != null)

    // 固定定位文档：普通模式 selection 一律拒绝确认
    val fixed = testLayout(fixedCount = 1)
    val (fSel, fMsg) = rangeEvaluateConfirm(fixed, RangeDraft(0.0, 2000.0), bilingual = false)
    expectGesture(fSel == null && fMsg != null)

    // 超过导出长度上限：不可确认并提示缩小范围
    val maxCss = maxExportRangeCssHeight(ExportConfig())
    val tallLayout = layout.copy(
        height = maxCss + 500.0,
        occupied = listOf(ExportOccupiedRange(10.0, maxCss + 450.0)),
    )
    val tooLong = RangeDraft(0.0, maxCss + 100.0)
    val (tSel, tMsg) = rangeEvaluateConfirm(tallLayout, tooLong, bilingual = false, maxSpanCss = maxCss)
    expectGesture(tSel == null && tMsg != null && "缩小范围" in tMsg)

    // 初始未 ready（layout=null）不可确认
    expectGesture(rangeEvaluateConfirm(null, RangeDraft(0.0, 10.0), false).first == null)
}

private fun expect(cond: Boolean, msg: String = "expect failed") {
    expectGesture(cond) { msg }
}

// 与 ExportRangeDom.exportCssYForTouch 公式逐项核对（不链接 Android 类，在纯 JVM 中复算同样公式）
private fun exportCssYForTouchRef(localYPx: Float, viewWidthPx: Int, cssWidth: Double, scrollYPx: Float): Double {
    val scale = viewWidthPx.toDouble() / cssWidth
    return (localYPx.toDouble() + scrollYPx.toDouble()) / scale
}

fun main() {
    runCoordinateChecks()
    runHitAndIntentChecks()
    runMoveSnapAndNudgeChecks()
    runRestoreAndConfirmChecks()
    println("ExportRangeGestureCheck OK: $gestureAssertCount assertions passed")
}
