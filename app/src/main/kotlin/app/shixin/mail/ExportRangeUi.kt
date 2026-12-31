package app.shixin.mail

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private val RANGE_SESSION_SEQ = AtomicLong(1L)

private class RangeWebSession(val id: Long) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val handler = Handler(Looper.getMainLooper())
    var view: WebView? = null
    var job: Job? = null
    var disposed: Boolean = false
    var pageFinished: Boolean = false
    var mainFrameError: String? = null
    var loadSeq: Int = 0
    var pageFinishedSeq: Int = -1
    var pageFinishedCallback: (() -> Unit)? = null

    fun clearWebView(destroy: Boolean) {
        pageFinishedCallback = null
        pageFinished = false
        pageFinishedSeq = -1
        mainFrameError = null
        val wv = view
        view = null
        if (wv != null) {
            val _ = runCatching { wv.stopLoading() }
            wv.setOnScrollChangeListener(null)
            wv.webViewClient = WebViewClient()
            wv.webChromeClient = WebChromeClient()
            (wv.parent as? ViewGroup)?.removeView(wv)
            if (destroy) {
                val _ = runCatching { wv.removeAllViews() }
                val _ = runCatching { wv.destroy() }
            }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        scope.cancel()
        job = null
        val wv = view
        val cleanup: () -> Unit = {
            clearWebView(destroy = true)
            wv?.let { old ->
                if (old.parent != null) {
                    val _ = runCatching { (old.parent as? ViewGroup)?.removeView(old) }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup() else handler.post { cleanup() }
    }
}

internal sealed interface ExportRangePhase {
    data object Preparing : ExportRangePhase
    data object Loading : ExportRangePhase
    data object Measuring : ExportRangePhase
    data class Ready(val layout: ExportRangeLayout) : ExportRangePhase
    data class Failed(val message: String) : ExportRangePhase
}

private val RangeScrimColor = Color(0x8C101820)

@Composable
internal fun ExportRangePage(
    manager: ExportManager,
    request: ExportRequest,
    initial: ExportSelection?,
    onCancel: () -> Unit,
    onConfirm: (ExportSelection) -> Unit,
) {
    val bilingual = request.config.content == ExportContent.BILINGUAL
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive
    val scope = rememberCoroutineScope()
    val latestOnCancel = rememberUpdatedState(onCancel)
    val latestOnConfirm = rememberUpdatedState(onConfirm)

    val session = remember { RangeWebSession(RANGE_SESSION_SEQ.getAndIncrement()) }
    var retryNonce by remember { mutableIntStateOf(0) }
    var phase by remember { mutableStateOf<ExportRangePhase>(ExportRangePhase.Preparing) }
    var draft by remember { mutableStateOf<RangeDraft?>(null) }
    var confirmSelection by remember { mutableStateOf<ExportSelection?>(null) }
    var invalidReason by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var layoutNotice by remember { mutableStateOf<String?>(null) }
    var snapEnabled by remember { mutableStateOf(true) }
    var activeBoundary by remember { mutableStateOf<RangeBoundary?>(null) }
    var startAbove by remember { mutableStateOf(false) }
    var startBelow by remember { mutableStateOf(false) }
    var endAbove by remember { mutableStateOf(false) }
    var endBelow by remember { mutableStateOf(false) }
    var scrollTick by remember { mutableIntStateOf(0) }
    var webWidthPx by remember { mutableIntStateOf(0) }
    var webHeightPx by remember { mutableIntStateOf(0) }

    fun cancelWholePage() {
        if (session.disposed) return
        session.dispose()
        latestOnCancel.value()
    }

    // 手势层与 WebView 窗口位置映射：仅存普通数组引用（非 Compose State），在事件回调按需读取，避免布局回写重组。
    val overlayCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val localContext = LocalContext.current

    DisposableEffect(session) {
        onDispose { session.dispose() }
    }

    fun maxScrollFor(wv: WebView, layout: ExportRangeLayout): Int {
        val scale = rangeEffectiveScale(wv.width, layout.cssWidth, layout.scale)
        val contentPx = (layout.height * scale).toInt().coerceAtLeast(wv.height)
        return (contentPx - wv.height).coerceAtLeast(0)
    }

    fun updateBoundaryIndicators(wv: WebView, layout: ExportRangeLayout, d: RangeDraft) {
        val (sa, sb, _) = rangeHandleScreenState(d.start, wv.height, wv.width, layout.cssWidth, wv.scrollY, layout.scale)
        val (ea, eb, _) = rangeHandleScreenState(d.end, wv.height, wv.width, layout.cssWidth, wv.scrollY, layout.scale)
        startAbove = sa
        startBelow = sb
        endAbove = ea
        endBelow = eb
    }

    fun applyDraft(
        wv: WebView?,
        layout: ExportRangeLayout,
        next: RangeDraft,
        snapped: Boolean,
        rejectedReason: String? = null,
    ) {
        draft = next
        val evaluated = rangeEvaluateConfirm(layout, next, bilingual, maxExportRangeCssHeight(request.config))
        confirmSelection = evaluated.first
        invalidReason = evaluated.second ?: rejectedReason
        if (snapped) {
            val label = if (bilingual) "已吸附到完整段落边界" else "已吸附到内容边界"
            notice = label
        }
        if (wv != null && wv.height > 0 && wv.width > 0) {
            updateBoundaryIndicators(wv, layout, next)
        }
    }

    fun moveBoundaryTo(boundary: RangeBoundary, rawCss: Double, keepActive: Boolean = true) {
        val ready = phase as? ExportRangePhase.Ready ?: return
        val cur = draft ?: return
        val wv = session.view
        val res = rangeMoveBoundary(
            layout = ready.layout,
            draft = cur,
            moving = boundary,
            rawCss = rawCss,
            snapEnabled = snapEnabled,
            bilingual = bilingual,
        )
        applyDraft(wv, ready.layout, res.draft, res.snapped, res.invalidReason)
        if (keepActive) activeBoundary = boundary
    }

    fun jumpToCss(cssY: Double) {
        val ready = phase as? ExportRangePhase.Ready ?: return
        val wv = session.view ?: return
        if (wv.width <= 0 || wv.height <= 0) return
        val target = rangeCenteredScrollYPx(
            cssY = cssY,
            viewHeightPx = wv.height,
            viewWidthPx = wv.width,
            cssWidth = ready.layout.cssWidth,
            maxScrollYPx = maxScrollFor(wv, ready.layout),
            fallbackScale = ready.layout.scale,
        )
        wv.scrollTo(0, target)
        wv.postOnAnimation {
            if (session.disposed || session.view !== wv) return@postOnAnimation
            draft?.let { updateBoundaryIndicators(wv, ready.layout, it) }
            scrollTick++
        }
    }

    var attachedWebView by remember { mutableStateOf<WebView?>(null) }
    val hostContextRef = remember { arrayOfNulls<android.content.Context>(1) }
    val webContainerRef = remember { arrayOfNulls<android.widget.FrameLayout>(1) }

    fun finishFailed(message: String, myLoadSeq: Int) {
        if (session.disposed || session.loadSeq != myLoadSeq) return
        phase = ExportRangePhase.Failed(message.ifBlank { "邮件预览失败，请重试" })
        invalidReason = null
        confirmSelection = null
        activeBoundary = null
        val dead = session.view
        session.view = null
        attachedWebView = null
        session.pageFinished = false
        session.pageFinishedSeq = -1
        if (dead != null) {
            val _ = runCatching {
                dead.setOnScrollChangeListener(null)
                dead.webViewClient = WebViewClient()
                dead.webChromeClient = WebChromeClient()
            }
            session.handler.post {
                (dead.parent as? ViewGroup)?.removeView(dead)
                val _ = runCatching { dead.stopLoading() }
                val _ = runCatching { dead.destroy() }
            }
        }
    }

    fun loadPreview() {
        if (session.disposed) return
        session.job?.cancel()
        attachedWebView = null
        session.clearWebView(destroy = true)
        val myLoadSeq = ++session.loadSeq
        session.pageFinished = false
        session.pageFinishedSeq = -1
        session.mainFrameError = null
        phase = ExportRangePhase.Preparing
        notice = null
        invalidReason = null
        confirmSelection = null
        layoutNotice = null
        activeBoundary = null
        startAbove = false
        startBelow = false
        endAbove = false
        endBelow = false

        session.job = session.scope.launch {
            try {
                val doc = manager.prepareRange(request)
                currentCoroutineContext().ensureActive()
                if (session.disposed || session.loadSeq != myLoadSeq) return@launch

                if (doc.warning != null && (
                        request.config.content == ExportContent.BILINGUAL ||
                            request.config.content == ExportContent.TRANSLATED
                        )
                ) {
                    layoutNotice = doc.warning
                    phase = ExportRangePhase.Failed(doc.warning)
                    return@launch
                }

                phase = ExportRangePhase.Loading
                val createdWebView: WebView? = withContext(Dispatchers.Main.immediate) {
                    currentCoroutineContext().ensureActive()
                    if (session.disposed || session.loadSeq != myLoadSeq) {
                        return@withContext null
                    }
                    // 先登记 session.view，再创建与挂载，保证中途抛异常也能被 session.clearWebView / dispose 清理。
                    val ctx = hostContextRef[0] ?: localContext
                    val wv = WebView(ctx)
                    try {
                        configureExportViewport(wv, doc)
                        // 明确复用导出器安全策略并额外锁死文件/内容/网络/跳转，绝不添加 JS 桥。
                        wv.settings.apply {
                            allowFileAccess = false
                            allowContentAccess = false
                            blockNetworkLoads = true
                            blockNetworkImage = true
                            javaScriptEnabled = true
                            domStorageEnabled = false
                            databaseEnabled = false
                        }
                        wv.isFocusable = true
                        wv.isFocusableInTouchMode = true
                        wv.webChromeClient = object : WebChromeClient() {
                            override fun onJsAlert(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                result: android.webkit.JsResult?,
                            ): Boolean {
                                result?.cancel()
                                return true
                            }

                            override fun onJsConfirm(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                result: android.webkit.JsResult?,
                            ): Boolean {
                                result?.cancel()
                                return true
                            }

                            override fun onJsPrompt(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                defaultValue: String?,
                                result: android.webkit.JsPromptResult?,
                            ): Boolean {
                                result?.cancel()
                                return true
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message?,
                            ): Boolean = false // 禁止 target=_blank / window.open 弹新窗口
                        }
                        wv.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String?) {
                                if (view !== wv || session.disposed || session.view !== wv) return
                                if (session.mainFrameError != null || session.loadSeq != myLoadSeq) return
                                session.pageFinishedSeq = myLoadSeq
                                session.pageFinished = true
                            }

                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse? {
                                if (view !== wv || session.disposed || session.view !== wv) {
                                    return null
                                }
                                // loadDataWithBaseURL 主文档本身不经网络；这里拦截一切额外 http/https/ws/wss 子资源，
                                // 确保即便内嵌 CSP 被覆盖也绝不联网（file/data/about 等本地 scheme 由 allowFileAccess=false 与 CSP 约束）。
                                val scheme = request.url?.scheme?.lowercase()
                                if (scheme == "http" || scheme == "https" || scheme == "ws" || scheme == "wss") {
                                    return WebResourceResponse(
                                        "text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)),
                                    )
                                }
                                return null
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: WebResourceError,
                            ) {
                                if (view !== wv || session.disposed || session.view !== wv) return
                                if (request.isForMainFrame) {
                                    session.mainFrameError = "邮件预览加载失败，请重试"
                                }
                            }

                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: RenderProcessGoneDetail,
                            ): Boolean {
                                if (view === wv && session.view === wv && !session.disposed) {
                                    finishFailed("邮件预览进程已退出，请点击重试", myLoadSeq)
                                }
                                return true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean = true // 禁止任何链接跳转、重定向与新窗口导航

                            override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean = true
                        }
                        wv.setOnScrollChangeListener { v, _, _, _, _ ->
                            val sv = v as? WebView ?: return@setOnScrollChangeListener
                            val readyLayout = (phase as? ExportRangePhase.Ready)?.layout
                            if (readyLayout != null && session.view === sv && !session.disposed) {
                                draft?.let { d -> updateBoundaryIndicators(sv, readyLayout, d) }
                                scrollTick++
                            }
                        }
                        val frame = webContainerRef[0]
                            ?: throw ExportRenderException("预览容器尚未就绪，请重试")
                        // 先登记再挂载；若 addView 抛异常，session.view === wv 仍可由外层统一销毁。
                        session.view = wv
                        attachedWebView = wv
                        if (wv.parent !== frame) {
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            frame.addView(
                                wv,
                                android.widget.FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                        wv.loadDataWithBaseURL(EXPORT_BASE_URL, doc.html, "text/html", "UTF-8", null)
                        wv
                    } catch (t: Throwable) {
                        // 异常路径立即摘除并销毁该实例（若已登记 session.view 也同步清理），不留半挂载 WebView。
                        session.handler.post {
                            val _ = runCatching { wv.stopLoading() }
                            val _ = runCatching { wv.setOnScrollChangeListener(null) }
                            val _ = runCatching { wv.webViewClient = WebViewClient() }
                            val _ = runCatching { wv.webChromeClient = WebChromeClient() }
                            val _ = runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
                            val _ = runCatching { wv.removeAllViews() }
                            val _ = runCatching { wv.destroy() }
                        }
                        if (session.view === wv) {
                            session.view = null
                            attachedWebView = null
                        }
                        throw t
                    }
                }

                val finishedOk: Boolean? = withTimeoutOrNull(20_000L) {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (session.disposed || session.loadSeq != myLoadSeq) {
                            return@withTimeoutOrNull false
                        }
                        if (session.view == null || session.view !== createdWebView) {
                            throw ExportRenderException("邮件预览已中断，请点击重试")
                        }
                        val err = session.mainFrameError
                        if (err != null) throw ExportRenderException(err)
                        if (session.pageFinishedSeq == myLoadSeq) break
                        delay(40L)
                    }
                    true
                }
                val loadingWv = createdWebView
                if (finishedOk == null) throw ExportRenderException("邮件预览加载超时，请点击重试")
                if (!finishedOk || session.disposed || session.loadSeq != myLoadSeq || loadingWv == null) {
                    throw CancellationException("预览加载已取消")
                }

                phase = ExportRangePhase.Measuring
                val wv: WebView = loadingWv
                val layout = withContext(Dispatchers.Main.immediate) {
                    var waited = 0
                    while (wv.width <= 0 || wv.height <= 0) {
                        currentCoroutineContext().ensureActive()
                        if (session.disposed || session.view !== wv) {
                            throw CancellationException("预览已关闭")
                        }
                        if (waited > 60) throw ExportRenderException("邮件预览尚未完成布局，请重试")
                        delay(32L)
                        waited++
                    }
                    withTimeoutOrNull(25_000L) {
                        measureExportRange(wv, doc)
                    } ?: throw ExportRenderException("邮件排版测量超时，请点击重试")
                }
                currentCoroutineContext().ensureActive()
                if (session.disposed || session.loadSeq != myLoadSeq || session.view !== wv) {
                    if (!session.disposed && session.loadSeq == myLoadSeq) {
                        throw ExportRenderException("预览视图已失效，请点击重试")
                    }
                    return@launch
                }

                val restore = rangeInitialDraft(layout, initial, bilingual)
                val restoredDraft = restore.draft
                draft = restoredDraft
                val evaluated = rangeEvaluateConfirm(
                    layout = layout,
                    draft = restoredDraft,
                    bilingual = bilingual,
                    maxSpanCss = maxExportRangeCssHeight(request.config),
                )
                confirmSelection = evaluated.first
                invalidReason = evaluated.second
                notice = restore.notice
                val nonBlockingWarnings = ArrayList<String>()
                doc.warning?.takeIf { it.isNotBlank() }?.let { nonBlockingWarnings += it }
                layout.warning?.takeIf { it.isNotBlank() }?.let { nonBlockingWarnings += it }
                layoutNotice = nonBlockingWarnings.distinct().joinToString("；").takeIf { it.isNotBlank() }
                phase = ExportRangePhase.Ready(layout)
                webWidthPx = wv.width
                webHeightPx = wv.height

                withContext(Dispatchers.Main.immediate) {
                    if (session.disposed || session.view !== wv) return@withContext
                    if (restore.restoredInitial) {
                        val target = rangeCenteredScrollYPx(
                            cssY = (restoredDraft.start + restoredDraft.end) / 2.0,
                            viewHeightPx = wv.height,
                            viewWidthPx = wv.width,
                            cssWidth = layout.cssWidth,
                            maxScrollYPx = maxScrollFor(wv, layout),
                            fallbackScale = layout.scale,
                        )
                        wv.scrollTo(0, target)
                    } else {
                        wv.scrollTo(0, 0)
                    }
                    updateBoundaryIndicators(wv, layout, restoredDraft)
                    scrollTick++
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (!session.disposed && session.loadSeq == myLoadSeq) {
                    finishFailed(
                        (e as? ExportRenderException)?.message
                            ?: e.message?.takeIf { it.isNotBlank() && it.length <= 80 }
                            ?: "邮件预览准备失败，请点击重试",
                        myLoadSeq,
                    )
                }
            }
        }
    }

    LaunchedEffect(session, request, retryNonce) {
        // 有超时上限地等待 AndroidView 容器就绪，超时后走 loadPreview 的失败分支给出可重试提示，绝不空转。
        val deadline = System.nanoTime() + 3_000_000_000L
        while (webContainerRef[0] == null && !session.disposed && System.nanoTime() < deadline) {
            delay(16L)
        }
        if (!session.disposed) loadPreview()
    }

    val density = LocalDensity.current
    val handleGrabRadiusPx = with(density) { 26.dp.toPx() }
    val handlePillSafeMarginPx = with(density) { 16.dp.toPx() }
    val edgeZonePx = with(density) { 56.dp.toPx() }
    val maxAutoSpeedPxPerSec = with(density) { 900.dp.toPx() }
    val accentColor = colors.accent
    val handleBgColor = colors.surface

    val currentPhase by rememberUpdatedState(phase)
    val currentDraft by rememberUpdatedState(draft)
    val currentSnap by rememberUpdatedState(snapEnabled)

    fun cssAtViewportCenter(): Double? {
        val ready = phase as? ExportRangePhase.Ready ?: return null
        val wv = session.view ?: return null
        if (wv.height <= 0 || wv.width <= 0) return null
        val raw = rangeTouchLocalPxToCssY(
            localYPx = wv.height / 2f,
            viewWidthPx = wv.width,
            cssWidth = ready.layout.cssWidth,
            scrollYPx = wv.scrollY,
            fallbackScale = ready.layout.scale,
        )
        if (!raw.isFinite()) return null
        return rangeClampCss(raw, ready.layout.height)
    }

    Dialog(
        onDismissRequest = { cancelWholePage() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler { cancelWholePage() }
        Box(Modifier.fillMaxSize().background(colors.background)) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                // 顶部：返回（取消，不写回）｜调整截取范围｜重置（仅恢复完整邮件范围草稿）
                Row(
                    modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StandaloneRoundBack { cancelWholePage() }
                    CouiText(
                        text = "调整截取范围",
                        kind = CouiTextKind.TopBar,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    val resetEnabled = phase is ExportRangePhase.Ready
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .width(64.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .semantics { contentDescription = "重置为完整邮件范围" }
                            .clickable(enabled = resetEnabled, role = Role.Button) {
                                val ready = phase as? ExportRangePhase.Ready ?: return@clickable
                                val wv = session.view
                                val full = RangeDraft(0.0, ready.layout.height).let { candidate ->
                                    if (ready.layout.isRangeValid(candidate.start, candidate.end)) candidate
                                    else rangeFullDraft(ready.layout, bilingual)
                                }
                                applyDraft(wv, ready.layout, full, snapped = false)
                                activeBoundary = null
                                notice = "已恢复完整邮件范围（仅修改草稿，点确认后才生效）"
                                if (wv != null) {
                                    wv.scrollTo(0, 0)
                                    updateBoundaryIndicators(wv, ready.layout, full)
                                    scrollTick++
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        CouiText(
                            text = "重置",
                            kind = CouiTextKind.ItemTitle,
                            color = if (resetEnabled) colors.accentOnSurface
                            else colors.accentOnSurface.copy(alpha = 0.38f),
                        )
                    }
                }

                // 中部公共父 Box 同时包住 AndroidView 和纯绘制层，并持有唯一的 pointerInput：
                // 手柄命中在 Initial pass（自外向内，先于 AndroidView）只拦截可见手柄区域；
                // 非手柄触摸不消费，正常交给子节点（WebView 原生滚动、浮动 chips 点击）。
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp))
                        .clipToBounds()
                        .background(Color.White)
                        .onSizeChanged { sz ->
                            webWidthPx = sz.width
                            webHeightPx = sz.height
                        }
                        .onGloballyPositioned { coords -> overlayCoordsRef[0] = coords }
                        .pointerInput(session, handleGrabRadiusPx, handlePillSafeMarginPx, edgeZonePx, maxAutoSpeedPxPerSec) {
                            val runtime = RangeDragRuntime()
                            val latestReadyLayout = { (currentPhase as? ExportRangePhase.Ready)?.layout }
                            val liveWebView: () -> WebView? = {
                                val l = latestReadyLayout()
                                val v = session.view
                                val w = attachedWebView
                                if (l != null && v != null && v === w && !session.disposed) v else null
                            }
                            awaitRangeHandleGestures(
                                grabRadiusPx = handleGrabRadiusPx,
                                pillSafeMarginPx = handlePillSafeMarginPx,
                                edgeZonePx = edgeZonePx,
                                maxAutoSpeedPxPerSec = maxAutoSpeedPxPerSec,
                                runtime = runtime,
                                parentCoordinatesProvider = { overlayCoordsRef[0] },
                                webViewProvider = liveWebView,
                                readyLayoutProvider = latestReadyLayout,
                                draftProvider = { currentDraft },
                                onBegin = { boundary ->
                                    activeBoundary = boundary
                                    notice = null
                                },
                                onMoveRawCss = { boundary, rawCss ->
                                    moveBoundaryTo(boundary, rawCss, keepActive = true)
                                },
                                onTickAfterAutoScroll = { boundary ->
                                    val wv = session.view
                                    val ready = currentPhase as? ExportRangePhase.Ready
                                    val d = currentDraft
                                    if (wv != null && ready != null && d != null) {
                                        updateBoundaryIndicators(wv, ready.layout, d)
                                    }
                                    scrollTick++
                                },
                                onEnd = {
                                    activeBoundary = null
                                },
                            )
                        },
                ) {
                    AndroidView(
                        factory = { ctx ->
                            hostContextRef[0] = ctx
                            android.widget.FrameLayout(ctx).apply {
                                setBackgroundColor(AndroidColor.WHITE)
                                webContainerRef[0] = this
                            }
                        },
                        update = { frame ->
                            val wv = attachedWebView
                            if (wv != null) {
                                if (wv.parent !== frame) {
                                    (wv.parent as? ViewGroup)?.removeView(wv)
                                    frame.addView(
                                        wv,
                                        android.widget.FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        ),
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // 纯绘制层：没有 clickable/pointerInput，不参与指针命中，触摸穿透给兄弟 AndroidView/WebView；
                    // drawWithContent 内显式读取 scrollTick（订阅滚动计数 State），WebView 每次滚动都会触发本层重绘。
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                drawContent()
                                val tick = scrollTick
                                val ready = currentPhase as? ExportRangePhase.Ready
                                val d = currentDraft
                                val wv = session.view
                                if (tick >= 0 && ready != null && d != null && wv != null && wv.width > 0) {
                                    val sw = size.width
                                    val sh = size.height
                                    // 绘制与命中共用 rangeHandleVisual：[-1px, sh+1px] 可见；
                                    // 遮罩与边界线画真实位置，仅 pill 中心向内夹取安全边距，pill 局部避开边缘浮动 chip 区域。
                                    val startRaw = rangeCssYToLocalPx(
                                        d.start, wv.width, ready.layout.cssWidth, wv.scrollY, ready.layout.scale,
                                    )
                                    val endRaw = rangeCssYToLocalPx(
                                        d.end, wv.width, ready.layout.cssWidth, wv.scrollY, ready.layout.scale,
                                    )
                                    val startVisual = rangeHandleVisual(startRaw, sh, handlePillSafeMarginPx)
                                    val endVisual = rangeHandleVisual(endRaw, sh, handlePillSafeMarginPx)
                                    val startScrimBottom = when {
                                        !startRaw.isFinite() || startRaw < 0f -> 0f
                                        startRaw > sh -> sh
                                        else -> startRaw
                                    }
                                    val endScrimTop = when {
                                        !endRaw.isFinite() -> sh
                                        endRaw < 0f -> 0f
                                        endRaw > sh -> sh
                                        else -> endRaw
                                    }
                                    if (startScrimBottom > 0f) {
                                        drawRect(
                                            RangeScrimColor,
                                            topLeft = Offset.Zero,
                                            size = Size(sw, startScrimBottom),
                                        )
                                    }
                                    if (endScrimTop < sh) {
                                        drawRect(
                                            RangeScrimColor,
                                            topLeft = Offset(0f, endScrimTop),
                                            size = Size(sw, sh - endScrimTop),
                                        )
                                    }
                                    val barHalf = 1.5.dp.toPx()
                                    if (startVisual.visible) {
                                        val barTop = (startVisual.boundaryLocalYPx - barHalf).coerceIn(0f, sh)
                                        val barBottom = (startVisual.boundaryLocalYPx + barHalf).coerceIn(0f, sh)
                                        drawRect(
                                            accentColor,
                                            topLeft = Offset(0f, barTop),
                                            size = Size(sw, (barBottom - barTop).coerceAtLeast(0f)),
                                        )
                                        drawRangeHandlePill(
                                            centerY = startVisual.pillCenterLocalYPx,
                                            canvasWidth = sw,
                                            color = handleBgColor,
                                            accent = accentColor,
                                            active = activeBoundary == RangeBoundary.START,
                                        )
                                    }
                                    if (endVisual.visible) {
                                        val barTop = (endVisual.boundaryLocalYPx - barHalf).coerceIn(0f, sh)
                                        val barBottom = (endVisual.boundaryLocalYPx + barHalf).coerceIn(0f, sh)
                                        drawRect(
                                            accentColor,
                                            topLeft = Offset(0f, barTop),
                                            size = Size(sw, (barBottom - barTop).coerceAtLeast(0f)),
                                        )
                                        drawRangeHandlePill(
                                            centerY = endVisual.pillCenterLocalYPx,
                                            canvasWidth = sw,
                                            color = handleBgColor,
                                            accent = accentColor,
                                            active = activeBoundary == RangeBoundary.END,
                                        )
                                    }
                                }
                            },
                    )

                    // 屏幕边缘浮动提示 chips：只在没有隐藏手柄绘制冲突时显示，位于独立子 Box 上可正常点击。
                    Box(modifier = Modifier.fillMaxSize()) {
                        val ready = phase as? ExportRangePhase.Ready
                        val d = draft
                        if (ready != null && d != null && startAbove) {
                            RangeFloatingChip(
                                text = "↑ 起点在上方（点按定位）",
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                                onClick = { jumpToCss(d.start) },
                            )
                        }
                        if (ready != null && d != null && endBelow) {
                            RangeFloatingChip(
                                text = "↓ 终点在下方（点按定位）",
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                                onClick = { jumpToCss(d.end) },
                            )
                        }
                        when (val p = phase) {
                            is ExportRangePhase.Ready -> Unit
                            is ExportRangePhase.Failed -> {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .fillMaxWidth()
                                        .padding(24.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(colors.surface)
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    CouiText(
                                        text = p.message,
                                        kind = CouiTextKind.ItemTitle,
                                        color = errorColor,
                                        textAlign = TextAlign.Center,
                                    )
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            retryNonce++
                                        },
                                        style = CouiButtonStyle.Primary,
                                    ) {
                                        CouiText(text = "重试", kind = CouiTextKind.Button)
                                    }
                                }
                            }
                            else -> {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        modifier = Modifier.size(30.dp),
                                        strokeWidth = 2.5.dp,
                                        color = colors.accent,
                                    )
                                    val stepText = when (p) {
                                        ExportRangePhase.Preparing -> "正在准备完整邮件…"
                                        ExportRangePhase.Loading -> "正在加载邮件预览…"
                                        ExportRangePhase.Measuring -> "正在测量段落与排版…"
                                        else -> "正在准备预览…"
                                    }
                                    CouiText(
                                        text = stepText,
                                        kind = CouiTextKind.ItemSummary,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // 底部操作区（窄屏/横屏可滚动，绝不遮挡确认按钮）。
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val ready = phase as? ExportRangePhase.Ready
                    val d = draft
                    if (ready != null && d != null) {
                        CouiText(
                            text = rangeBottomSummaryText(d, ready.layout, bilingual),
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurface,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    layoutNotice?.takeIf { it.isNotBlank() }?.let { warn ->
                        CouiText(
                            text = warn,
                            kind = CouiTextKind.ItemSummary,
                            color = colors.accentOnSurface,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val blockingReason = invalidReason
                    when {
                        phase is ExportRangePhase.Failed -> Unit
                        blockingReason != null -> CouiText(
                            text = blockingReason,
                            kind = CouiTextKind.ItemSummary,
                            color = errorColor,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        notice != null -> CouiText(
                            text = notice.orEmpty(),
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // 吸附开关（可关闭）：明确提示吸附到段落/边界。
                    val dark = CouiTheme.isDark
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .toggleable(
                                value = snapEnabled,
                                enabled = ready != null,
                                role = Role.Switch,
                                onValueChange = { snapEnabled = it },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            CouiText(
                                text = if (bilingual) "吸附到段落（双语整段匹配）" else "吸附到段落/内容边界",
                                kind = CouiTextKind.ItemTitle,
                                color = colors.onSurface,
                            )
                            CouiText(
                                text = if (bilingual) {
                                    "开启后只吸附完整段落边界；关闭后双语仍禁止切进段落内部"
                                } else {
                                    "关闭后可自由精细调整普通/译文边界"
                                },
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Switch(
                            modifier = Modifier.padding(start = 12.dp),
                            checked = snapEnabled,
                            onCheckedChange = null,
                            dark = dark,
                            onDragCheckedChange = { value -> snapEnabled = value },
                        )
                    }

                    if (ready != null && d != null) {
                        val fineTarget = activeBoundary ?: RangeBoundary.START
                        // 长文屏外定位 / 设为当前位置（任意位置可用，不限文档首尾）。
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            RangeSmallChip("定位起点", Modifier.weight(1f)) { jumpToCss(d.start) }
                            RangeSmallChip("定位终点", Modifier.weight(1f)) { jumpToCss(d.end) }
                            RangeSmallChip("此处设为起点", Modifier.weight(1f)) {
                                cssAtViewportCenter()?.let { css -> moveBoundaryTo(RangeBoundary.START, css, keepActive = false) }
                            }
                            RangeSmallChip("此处设为终点", Modifier.weight(1f)) {
                                cssAtViewportCenter()?.let { css -> moveBoundaryTo(RangeBoundary.END, css, keepActive = false) }
                            }
                        }

                        // 精细微调行：普通/译文 ±1/±10 自由微调；双语按整段边界上/下一段界移动。
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            RangeSmallChip(
                                text = if (fineTarget == RangeBoundary.START) "微调起点" else "微调终点",
                                modifier = Modifier.weight(1.25f),
                            ) {
                                activeBoundary = if (fineTarget == RangeBoundary.START) RangeBoundary.END else RangeBoundary.START
                            }
                            if (bilingual) {
                                RangeSmallChip("上一段界", Modifier.weight(1f), enabled = rangeCanNudge(ready.layout, d, fineTarget, -1.0, true)) {
                                    val res = rangeNudge(ready.layout, d, fineTarget, -1.0, true)
                                    applyDraft(session.view, ready.layout, res.draft, res.snapped, res.invalidReason)
                                }
                                RangeSmallChip("下一段界", Modifier.weight(1f), enabled = rangeCanNudge(ready.layout, d, fineTarget, 1.0, true)) {
                                    val res = rangeNudge(ready.layout, d, fineTarget, 1.0, true)
                                    applyDraft(session.view, ready.layout, res.draft, res.snapped, res.invalidReason)
                                }
                            } else {
                                for (step in listOf(-10.0, -1.0, 1.0, 10.0)) {
                                    val label = if (step > 0) "+${step.toInt()}" else "${step.toInt()}"
                                    val can = rangeCanNudge(ready.layout, d, fineTarget, step, false)
                                    RangeSmallChip(label, Modifier.weight(1f), enabled = can) {
                                        val res = rangeNudge(ready.layout, d, fineTarget, step, false)
                                        applyDraft(session.view, ready.layout, res.draft, res.snapped, res.invalidReason)
                                    }
                                }
                            }
                        }
                    } else {
                        CouiText(
                            text = if (bilingual) "双语模式将严格按完整配对段落选择，绝不按比例猜测段号。"
                            else "拖动上下手柄或双指/单指滚动浏览完整邮件，也可开启吸附精确定位边界。",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val canConfirm = ready != null && confirmSelection != null && phase is ExportRangePhase.Ready
                    var confirmDispatched by remember(session) { mutableStateOf(false) }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            modifier = Modifier.weight(1f),
                            onClick = { cancelWholePage() },
                            style = CouiButtonStyle.Secondary,
                        ) {
                            CouiText(text = "取消", kind = CouiTextKind.Button)
                        }
                        Button(
                            modifier = Modifier.weight(1f),
                            enabled = canConfirm && !confirmDispatched,
                            onClick = {
                                if (confirmDispatched) return@Button
                                val r = ready as? ExportRangePhase.Ready ?: return@Button
                                val cur = draft ?: return@Button
                                // 只有确认按钮才会写回：点击瞬间用当前实测 layout.selection 再复核一次。
                                val sel = r.layout.selection(cur.start, cur.end, bilingual) ?: return@Button
                                if (bilingual && (sel.firstPair == null || sel.lastPair == null)) return@Button
                                confirmDispatched = true
                                session.dispose()
                                latestOnConfirm.value(sel)
                            },
                            style = CouiButtonStyle.Primary,
                        ) {
                            CouiText(
                                text = if (bilingual) "确认段落范围" else "确认范围",
                                kind = CouiTextKind.Button,
                            )
                        }
                    }
                }
            }
        }
    }
}


private class RangeDragRuntime {
    val session = RangeDragSession()
    var pointerId: androidx.compose.ui.input.pointer.PointerId? = null
    var downOverlayY: Float = 0f
    var downOverlayX: Float = 0f
    var startCssAtDown: Double = 0.0
    var endCssAtDown: Double = 0.0
    var boundary: RangeBoundary? = null
    var latestFingerWebY: Float = 0f
    var grabOffsetWebPx: Float = 0f
}

private suspend fun PointerInputScope.awaitRangeHandleGestures(
    grabRadiusPx: Float,
    pillSafeMarginPx: Float,
    edgeZonePx: Float,
    maxAutoSpeedPxPerSec: Float,
    runtime: RangeDragRuntime,
    parentCoordinatesProvider: () -> LayoutCoordinates?,
    webViewProvider: () -> WebView?,
    readyLayoutProvider: () -> ExportRangeLayout?,
    draftProvider: () -> RangeDraft?,
    onBegin: (RangeBoundary) -> Unit,
    onMoveRawCss: (RangeBoundary, Double) -> Unit,
    onTickAfterAutoScroll: (RangeBoundary) -> Unit,
    onEnd: () -> Unit,
) {
    val maxGrabHalfWidthPx = 92.dp.toPx()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // 公共父 Box 可能含 1dp 边框，纯绘制层略内缩；用 parent 与 WebView 的窗口坐标求精确本地偏移，不按屏幕尺寸估算。
    fun parentLocalToWebYPx(parentLocalYPx: Float, wv: WebView): Float {
        val coords = parentCoordinatesProvider()
        if (coords == null || !coords.isAttached) return parentLocalYPx
        val parentWindowOrigin = coords.localToWindow(Offset.Zero)
        val loc = IntArray(2)
        wv.getLocationInWindow(loc)
        return rangeOverlayToWebLocalYPx(parentLocalYPx, parentWindowOrigin.y, loc[1])
    }

    fun dragTargetCss(parentLocalYPx: Float, wv: WebView, layout: ExportRangeLayout, grabOffsetWebPx: Float): Double {
        val webLocalY = parentLocalToWebYPx(parentLocalYPx, wv)
        return rangeDragTargetCssY(
            fingerWebLocalYPx = webLocalY,
            grabOffsetWebPx = grabOffsetWebPx,
            viewWidthPx = wv.width,
            cssWidth = layout.cssWidth,
            scrollYPx = wv.scrollY,
            fallbackScale = layout.scale,
        )
    }

    var autoScrollJob: Job? = null

    fun stopAutoScroll() {
        autoScrollJob?.cancel()
        autoScrollJob = null
    }

    try {
        awaitEachGesture {
            // 本函数挂在同时包住 AndroidView 与纯绘制层的公共父 Box 上（Initial 自外向内分发，先于子节点执行）：
            // 只拦截落在可见中央手柄 pill 上的按下，其余位置绝不消费，让 AndroidView 的 WebView 正常滚动，
            // 以及屏外定位 chips / 加载层按钮正常点击。
            val down = awaitPointerEvent(PointerEventPass.Initial)
            if (down.changes.size != 1) return@awaitEachGesture
            val change = down.changes.first()
            if (!change.pressed) return@awaitEachGesture
            val layout = readyLayoutProvider() ?: return@awaitEachGesture
            val d = draftProvider() ?: return@awaitEachGesture
            val wv = webViewProvider() ?: return@awaitEachGesture
            if (wv.width <= 0 || wv.height <= 0) return@awaitEachGesture

            val startLocalRaw = rangeCssYToLocalPx(d.start, wv.width, layout.cssWidth, wv.scrollY, layout.scale)
            val endLocalRaw = rangeCssYToLocalPx(d.end, wv.width, layout.cssWidth, wv.scrollY, layout.scale)
            // 纯绘制层与公共父 Box 同尺寸；手柄在 parent 坐标系中的中心与绘制一致（含边框内缩差一并计入偏移）。
            val parentToWebDelta = parentLocalToWebYPx(0f, wv)
            val hit = rangeHitTestHandle(
                localYPx = change.position.y,
                localXPx = change.position.x,
                canvasWidthPx = size.width.toFloat(),
                canvasHeightPx = size.height.toFloat(),
                startLocalYPx = startLocalRaw - parentToWebDelta,
                endLocalYPx = endLocalRaw - parentToWebDelta,
                grabRadiusYPx = grabRadiusPx,
                maxGrabHalfWidthPx = maxGrabHalfWidthPx,
                pillSafeMarginPx = pillSafeMarginPx,
            ) ?: return@awaitEachGesture

            val boundaryVisual = rangeHandleVisual(
                if (hit == RangeBoundary.START) startLocalRaw else endLocalRaw,
                wv.height.toFloat(),
                pillSafeMarginPx,
            )
            val fingerWebY = parentLocalToWebYPx(change.position.y, wv)
            // 记录按下处相对真实边界本地 y 的偏移：按在 pill 上部/下部或贴边内夹处，过 touchSlop 与自动滚动都不跳变。
            val grabOffsetWebPx = if (boundaryVisual.visible) fingerWebY - boundaryVisual.boundaryLocalYPx else 0f

            // 命中可见手柄：消费 Initial 事件。由于 Initial 先于 AndroidView 的 InteropFilter（子节点）执行，
            // 其 Initial pass 因 change.isConsumed()==true 跳过 dispatchToView，所以 WebView 根本收不到本次按下、
            // 不会进入滚动；随后移动事件也只发给本手势（hit path 不含 WebView）。绝不向 WebView 注入第二套合成触摸桥。
            change.consume()
            runtime.session.onDown()
            runtime.pointerId = change.id
            runtime.downOverlayX = change.position.x
            runtime.downOverlayY = change.position.y
            runtime.startCssAtDown = d.start
            runtime.endCssAtDown = d.end
            runtime.boundary = hit
            runtime.grabOffsetWebPx = grabOffsetWebPx
            runtime.latestFingerWebY = fingerWebY
            onBegin(hit)

            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val c = event.changes.firstOrNull { it.id == change.id }
                    if (c == null || !c.pressed) {
                        if (c != null) c.consume()
                        break
                    }
                    // 手势一旦锁定拖手柄，无论后续 dx/dy 方向如何都继续跟随主指（避免横向偏移被切回 WebView 滚动）。
                    val dx = c.position.x - runtime.downOverlayX
                    val dy = c.position.y - runtime.downOverlayY
                    val shouldDrag = runtime.session.isDraggingHandle ||
                        runtime.session.onMove(dx, dy, viewConfiguration.touchSlop)
                    if (shouldDrag) {
                        c.consume()
                        val curLayout = readyLayoutProvider() ?: break
                        val curWv = webViewProvider() ?: break
                        val rawCss = dragTargetCss(c.position.y, curWv, curLayout, runtime.grabOffsetWebPx)
                        runtime.latestFingerWebY = parentLocalToWebYPx(c.position.y, curWv)
                        if (rawCss.isFinite()) onMoveRawCss(hit, rawCss)

                        val velocity = rangeAutoScrollVelocityPxPerSec(
                            fingerLocalYPx = runtime.latestFingerWebY,
                            viewportHeightPx = curWv.height,
                            edgeZonePx = edgeZonePx,
                            maxSpeedPxPerSec = maxAutoSpeedPxPerSec,
                        )
                        if (velocity != 0f && autoScrollJob == null) {
                            autoScrollJob = scope.launch {
                                var lastNs = System.nanoTime()
                                try {
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        delay(16L)
                                        val now = System.nanoTime()
                                        val dtSec = ((now - lastNs) / 1_000_000_000.0).coerceIn(0.001, 0.064)
                                        lastNs = now
                                        val liveWv = webViewProvider() ?: break
                                        if (liveWv.width <= 0 || liveWv.height <= 0) break
                                        val speed = rangeAutoScrollVelocityPxPerSec(
                                            fingerLocalYPx = runtime.latestFingerWebY,
                                            viewportHeightPx = liveWv.height,
                                            edgeZonePx = edgeZonePx,
                                            maxSpeedPxPerSec = maxAutoSpeedPxPerSec,
                                        )
                                        if (speed == 0f) break
                                        val prevScroll = liveWv.scrollY
                                        val maxScroll = run {
                                            val l = readyLayoutProvider()
                                            if (l != null) {
                                                val sc = rangeEffectiveScale(liveWv.width, l.cssWidth, l.scale)
                                                ((l.height * sc).toInt() - liveWv.height).coerceAtLeast(0)
                                            } else {
                                                Int.MAX_VALUE / 4
                                            }
                                        }
                                        val nextScroll = rangeScrollTargetYPx(prevScroll, (speed * dtSec).toFloat(), maxScroll)
                                        if (nextScroll == prevScroll) break
                                        liveWv.scrollTo(0, nextScroll)
                                        // 自动滚动改变了 WebView 视口对应的 CSS 位置：保持按下偏移不变，用最新 scrollY 重算。
                                        val liveLayout = readyLayoutProvider() ?: break
                                        val cssNow = rangeDragTargetCssY(
                                            fingerWebLocalYPx = runtime.latestFingerWebY,
                                            grabOffsetWebPx = runtime.grabOffsetWebPx,
                                            viewWidthPx = liveWv.width,
                                            cssWidth = liveLayout.cssWidth,
                                            scrollYPx = liveWv.scrollY,
                                            fallbackScale = liveLayout.scale,
                                        )
                                        if (cssNow.isFinite()) onMoveRawCss(hit, cssNow)
                                        onTickAfterAutoScroll(hit)
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                }
                            }
                        } else if (velocity == 0f) {
                            stopAutoScroll()
                        }
                    }
                }
            } finally {
                stopAutoScroll()
                runtime.session.onDown()
                runtime.pointerId = null
                runtime.boundary = null
                runtime.grabOffsetWebPx = 0f
                onEnd()
            }
        }
    } finally {
        scope.cancel()
        stopAutoScroll()
        onEnd()
    }
}



private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRangeHandlePill(
    centerY: Float,
    canvasWidth: Float,
    color: Color,
    accent: Color,
    active: Boolean,
) {
    val pillW = 72.dp.toPx()
    val pillH = 22.dp.toPx()
    val left = (canvasWidth - pillW) / 2f
    val top = centerY - pillH / 2f
    val radius = androidx.compose.ui.geometry.CornerRadius(pillH / 2f, pillH / 2f)
    // 外描边保证在深浅背景上都清晰可见
    drawRoundRect(
        color = accent,
        topLeft = Offset(left - 1.5.dp.toPx(), top - 1.5.dp.toPx()),
        size = Size(pillW + 3.dp.toPx(), pillH + 3.dp.toPx()),
        cornerRadius = radius,
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(left, top),
        size = Size(pillW, pillH),
        cornerRadius = radius,
    )
    // 中央两道握持横线
    val gripHalf = 18.dp.toPx()
    val lineGap = 3.dp.toPx()
    for (sign in listOf(-1f, 1f)) {
        val y = centerY + sign * lineGap
        drawLine(
            color = accent,
            start = Offset(canvasWidth / 2f - gripHalf, y),
            end = Offset(canvasWidth / 2f + gripHalf, y),
            strokeWidth = 1.8.dp.toPx(),
        )
    }
    if (active) {
        drawRoundRect(
            color = accent.copy(alpha = 0.35f),
            topLeft = Offset(left - 5.dp.toPx(), top - 5.dp.toPx()),
            size = Size(pillW + 10.dp.toPx(), pillH + 10.dp.toPx()),
            cornerRadius = radius,
        )
    }
}

@Composable
private fun RangeFloatingChip(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(colors.onSurface.copy(alpha = 0.86f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        CouiText(text = text, kind = CouiTextKind.ItemSummary, color = colors.surface)
    }
}

@Composable
private fun RangeSmallChip(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.background)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        CouiText(
            text = text,
            kind = CouiTextKind.ItemSummary,
            color = if (enabled) colors.accentOnSurface else colors.onSurfaceVariant.copy(alpha = 0.45f),
            textAlign = TextAlign.Center,
        )
    }
}
