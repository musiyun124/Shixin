package app.shixin.mail

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 离屏 WebView 渲染器：挂载到 decorView 下并平移出屏幕（不遮挡阅读器、不拦截触摸），
 * 固定 CSS 宽度 [ExportMetrics.CSS_WIDTH] 按物理像素 [contentWidthPx] 等比放大渲染。
 * 所有 WebView 创建、布局、绘制、销毁均在主线程执行。
 */
internal class ExportWebViewRenderer(private val activity: Activity) {
    private var host: FrameLayout? = null
    private var webView: WebView? = null
    private var destroyed = false
    private var contentWidthPx: Int = 0
    private var layoutHeightPx: Int = 0

    private var pageFinished = false
    private var mainFrameError: String? = null
    private var fatalError: String? = null
    private var generation = 0L
    private var pageFinishedCont: CancellableContinuation<Unit>? = null
    private val lifecycleEpoch = AtomicLong(0L)

    /**
     * 装载离屏 HTML。当 [lockInitialHeight] 为 true 时（自定义范围独立窗口文档），WebView 高度锁定为 [initialHeightPx]，
     * 不随窗口外未选中的尾部 DOM 高度膨胀；后续由排版规划阶段调用 resizeBackingExact 精确扩高到分片底部，drawInto 本身不再改高度。
     */
    suspend fun load(html: String, contentWidthPx: Int, initialHeightPx: Int = 1, lockInitialHeight: Boolean = false): Int = withContext(Dispatchers.Main.immediate) {
        currentCoroutineContext().ensureActive()
        if (contentWidthPx <= 0) throw ExportRenderException("邮件排版失败，请重试")
        val startHeightPx = initialHeightPx.coerceIn(1, 1_600_000)
        val loadEpoch = lifecycleEpoch.incrementAndGet()
        try {
            clearViewsOnMain()
            currentCoroutineContext().ensureActive()
            if (lifecycleEpoch.get() != loadEpoch) throw ExportRenderException("邮件排版已中断，请重试")
            destroyed = false
            this@ExportWebViewRenderer.contentWidthPx = contentWidthPx
            pageFinished = false
            mainFrameError = null
            fatalError = null
            generation++

            val root = activity.window?.decorView as? ViewGroup
                ?: throw ExportRenderException("邮件排版失败，请重试")
            val h = FrameLayout(activity).apply {
                isClickable = false
                isFocusable = false
                isFocusableInTouchMode = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                translationX = -20000f
                translationY = 0f
            }
            val docStub = ExportRangeDocument(
                html = html,
                content = ExportContent.ORIGINAL,
                language = "",
            )
            val wv = WebView(activity)
            // 创建后立刻记录引用：后续 configureExportViewport 等配置抛错时 clearViewsOnMain 仍能销毁并释放。
            webView = wv
            host = h
            val wvGeneration = generation
            // 不用 LAYER_TYPE_SOFTWARE：超高离屏 View 会为整个 View 分配全尺寸软件层 Bitmap 导致 OOM。
            // drawInto 直接在目标分片小 Bitmap 的 Canvas 上软件绘制并按 clipRect 光栅化。
            wv.setLayerType(View.LAYER_TYPE_NONE, null)
            wv.setBackgroundColor(Color.TRANSPARENT)
            wv.isClickable = false
            wv.isFocusable = false
            wv.isFocusableInTouchMode = false
            configureExportViewport(wv, docStub)
            wv.webChromeClient = WebChromeClient()
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    if (destroyed || view !== wv || webView !== view || generation != wvGeneration || fatalError != null) return
                    notifyPageFinished()
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (!destroyed && view === wv && webView === view && generation == wvGeneration && request.isForMainFrame) {
                        notifyLoadError("邮件排版失败，请重试")
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (!destroyed && view === wv && webView === view && generation == wvGeneration && fatalError == null) {
                        val message = "邮件渲染进程已退出，请重新生成"
                        fatalError = message
                        mainFrameError = mainFrameError ?: message
                        generation++
                        val c = pageFinishedCont
                        pageFinishedCont = null
                        // 先同步摘除字段并捕获原实例，移除视图并安排销毁后再 resume，避免 catch 重入时二次清理。
                        val h = host
                        webView = null
                        host = null
                        val _ = runCatching { (h?.parent as? ViewGroup)?.removeView(h) }
                        val _ = runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                        // 渲染进程已死：不再 stopLoading 等 IPC 调用，仅分开 runCatching 销毁并保证宿主清理。
                        // 用主线程 Handler 而非 view.post，避免 View 已 detach 后 post 永不执行。
                        Handler(Looper.getMainLooper()).post {
                            cleanupViews(view, h, allowStopLoading = false)
                        }
                        if (c != null && c.isActive) c.resumeWithException(ExportRenderException(message))
                    }
                    return true
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url?.toString()
                    return !(u == "about:blank" || u == "https://mail.invalid/")
                }
            }

            h.addView(wv, FrameLayout.LayoutParams(contentWidthPx, startHeightPx))
            root.addView(h, FrameLayout.LayoutParams(contentWidthPx, startHeightPx))
            applySize(h, wv, contentWidthPx, startHeightPx)

            wv.loadDataWithBaseURL(EXPORT_BASE_URL, html, "text/html", "UTF-8", null)

            // 1. 等待主文档加载完成（最长 20s，超时抛 ExportRenderException 而非取消协程）。
            val finished = withTimeoutOrNull(20_000L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    pageFinishedCont = cont
                    cont.invokeOnCancellation {
                        onMain {
                            if (pageFinishedCont === cont) pageFinishedCont = null
                        }
                    }
                    val err = mainFrameError
                    if (err != null) {
                        if (cont.isActive) cont.resumeWithException(ExportRenderException(err))
                    } else if (pageFinished) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
            if (mainFrameError != null) throw ExportRenderException(mainFrameError ?: "邮件排版失败，请重试")
            if (finished == null) throw ExportRenderException("邮件排版超时")
            ensureActiveWebView(wv)

            // 2. 等待图片和字体就绪（最多 15s，超时/检测失败降级继续）。
            val readyDeadline = System.nanoTime() + 15_000_000_000L
            var failures = 0
            while (true) {
                ensureActiveWebView(wv)
                val state = evalJs(wv, READY_JS, 2_000L)
                if (state == "ok") break
                if (state == null) {
                    failures++
                    if (failures >= 5) break
                } else {
                    failures = 0
                }
                if (System.nanoTime() >= readyDeadline) break
                delay(100L)
            }

            // 3. 初次按 CSS 高度换算物理像素高度并扩高 WebView，再等待两帧与高度稳定。
            if (lockInitialHeight) {
                applySize(h, wv, contentWidthPx, startHeightPx)
                awaitFrames(wv, 2)
                return@withContext startHeightPx
            }
            val firstCss = readCssHeight(wv) ?: 1.0
            var targetPx = cssToPx(firstCss, contentWidthPx)
            applySize(h, wv, contentWidthPx, targetPx)
            awaitFrames(wv, 2)

            val stability = ReaderHeightStability(3)
            val startNs = System.nanoTime()
            while (true) {
                ensureActiveWebView(wv)
                val cssH = readCssHeight(wv)
                if (cssH != null && cssH > 0) targetPx = cssToPx(cssH, contentWidthPx)
                if (layoutHeightPx != targetPx || wv.height != targetPx) {
                    applySize(h, wv, contentWidthPx, targetPx)
                    awaitFrames(wv, 2)
                } else {
                    awaitFrames(wv, 1)
                }
                val observed = maxOf(targetPx, wv.height.takeIf { it > 0 } ?: 0)
                if (stability.observe(observed)) break
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                if (readerHeightWaitExpired(elapsedMs, 2_000L)) break
                delay(60L)
            }

            // 最终读一次基于 DOMRect 的内容底边高度并同步布局（无 clientHeight 回授）。
            ensureActiveWebView(wv)
            val finalCss = readCssHeight(wv)
            val finalPx = (if (finalCss != null && finalCss > 0) cssToPx(finalCss, contentWidthPx) else targetPx)
                .coerceAtLeast(1)
            if (layoutHeightPx < finalPx || wv.height < finalPx) {
                applySize(h, wv, contentWidthPx, finalPx)
                awaitFrames(wv, 2)
            }
            maxOf(finalPx, layoutHeightPx, wv.height)
        } catch (t: Throwable) {
            if (lifecycleEpoch.get() == loadEpoch) clearViewsOnMain()
            throw t
        }
    }

    /**
     * 绘制 [contentYPx, contentYPx + heightPx) 到 target 的 (left, top)。
     * 绘制严格零滚动、不滚动页面、不做滚动截图；仅 WebView.draw 在主线程执行，前后滚动与存活校验失败一律中止。
     */
    suspend fun drawInto(target: Bitmap, left: Int, top: Int, contentYPx: Int, heightPx: Int) {
        if (target.isRecycled) throw ExportRenderException("邮件排版已失效，请重试")
        drawInto(Canvas(target), left, top, contentYPx, heightPx, target.width, target.height)
    }

    /**
     * 将 WebView 绘制到调用方传入的 [canvas]（保留调用方已有的 clipPath/clipRect，例如圆角内容裁剪），
     * 保证圆角裁剪与 WebView 绘制作用在同一个 Canvas 上。WebView 的读取与 [WebView.draw] 切到主线程执行，
     * 调用方对 [canvas] 的前后处理可在 IO 线程串行进行。仅在 [left, top, left+contentWidthPx, top+heightPx) 内落笔。
     * 全程不滚动页面、不做滚动截图，任何滚动或非零偏移都直接报错中止。
     */
    suspend fun drawInto(
        canvas: Canvas,
        left: Int,
        top: Int,
        contentYPx: Int,
        heightPx: Int,
        maxRight: Int = left + contentWidthPx,
        maxBottom: Int = top + heightPx,
    ) {
        withContext(Dispatchers.Main.immediate) {
            currentCoroutineContext().ensureActive()
            val wv = webView
            val h = host
            if (destroyed || wv == null || h == null || heightPx <= 0) {
                throw ExportRenderException("邮件排版已失效，请重试")
            }
            fatalError?.let { throw ExportRenderException(it) }
            val genBefore = generation
            assertZeroScroll(wv, contextLabel = "绘制前")
            val neededBottom = (contentYPx.toLong() + heightPx.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val maxWebViewPx = 1_600_000
            if (neededBottom > maxWebViewPx) {
                throw ExportRenderException("所选内容超出可排版长度，请缩小范围后重试")
            }
            // 布局高度必须在测量/plan 阶段一次性确定；若绘制时仍需改布局（会触发 vh 重排），明确报错而非静默重排。
            if (wv.height < neededBottom) {
                throw ExportRenderException("渲染视图高度未在排版阶段就绪，请重新生成")
            }
            currentCoroutineContext().ensureActive()
            if (webView !== wv || destroyed || generation != genBefore || fatalError != null) {
                throw ExportRenderException(fatalError ?: "邮件排版已失效，请重试")
            }
            val right = minOf(left + contentWidthPx, maxRight).coerceAtLeast(left)
            val bottom = minOf(top + heightPx, maxBottom).coerceAtLeast(top)
            val save = canvas.save()
            try {
                canvas.clipRect(left, top, right, bottom)
                canvas.translate(left.toFloat(), (top - contentYPx).toFloat())
                wv.draw(canvas)
            } finally {
                canvas.restoreToCount(save)
            }
            if (webView !== wv || destroyed || generation != genBefore || fatalError != null) {
                throw ExportRenderException(fatalError ?: "邮件渲染过程中失效，请重试")
            }
            assertZeroScroll(wv, contextLabel = "绘制后")
        }
    }

    private suspend fun assertZeroScroll(wv: WebView, contextLabel: String) {
        ensureActiveWebView(wv)
        if (wv.scrollX != 0 || wv.scrollY != 0) {
            throw ExportRenderException("${contextLabel}检测到页面滚动（scrollX=${wv.scrollX}, scrollY=${wv.scrollY}），导出中止")
        }
        val domRaw = evalJs(wv, "window.pageXOffset + ':' + window.pageYOffset", 2_000L)
        val parts = domRaw?.trim()?.split(':')
        val dx = parts?.getOrNull(0)?.trim()?.toDoubleOrNull()
        val dy = parts?.getOrNull(1)?.trim()?.toDoubleOrNull()
        if (parts?.size != 2 || dx == null || dy == null || !dx.isFinite() || !dy.isFinite()) {
            ensureActiveWebView(wv)
            throw ExportRenderException("${contextLabel}无法确认页面零滚动（返回=${domRaw ?: "null"}），导出中止")
        }
        if (dx != 0.0 || dy != 0.0) {
            throw ExportRenderException("${contextLabel}检测到文档滚动偏移（scrollX=$dx, scrollY=$dy），导出中止")
        }
        ensureActiveWebView(wv)
    }

    fun backingHeightPx(): Int = webView?.height ?: 0

    suspend fun resizeBackingExact(neededPx: Int) = withContext(Dispatchers.Main.immediate) {
        currentCoroutineContext().ensureActive()
        val wv = webView
        val h = host
        if (destroyed || wv == null || h == null) throw ExportRenderException("邮件排版已失效，请重试")
        assertZeroScroll(wv, "调整视图高度前")
        val target = neededPx.coerceIn(1, 1_600_000)
        if (wv.height != target) {
            applySize(h, wv, contentWidthPx, target)
            awaitFrames(wv, 2)
        }
        if (webView !== wv || destroyed) throw ExportRenderException("邮件排版已失效，请重试")
        assertZeroScroll(wv, "调整视图高度后")
    }

    suspend fun awaitLayoutFrames(count: Int) = withContext(Dispatchers.Main.immediate) {
        val wv = webView ?: throw ExportRenderException("邮件排版已失效，请重试")
        if (destroyed) throw ExportRenderException("邮件排版已失效，请重试")
        awaitFrames(wv, count)
    }

    fun currentContentWidthPx(): Int = contentWidthPx

    /** 离屏视图同样复用 measureExportRange（必须在主线程、load 成功后调用）。 */
    suspend fun measure(document: ExportRangeDocument): ExportRangeLayout {
        val wv = webView
        if (wv == null || destroyed) throw ExportRenderException("邮件排版已失效，请重试")
        return measureExportRange(wv, document)
    }

    /** 自定义窗口文档需要让窗口底部像素进入 WebView 可视 backing，防止超视口区域未光栅化。 */
    suspend fun ensureContentHeightPx(neededPx: Int) = withContext(Dispatchers.Main.immediate) {
        currentCoroutineContext().ensureActive()
        val wv = webView
        val h = host
        if (destroyed || wv == null || h == null) throw ExportRenderException("邮件排版已失效，请重试")
        val safeNeeded = neededPx.coerceIn(1, 1_600_000)
        if (wv.height < safeNeeded) {
            applySize(h, wv, contentWidthPx, safeNeeded)
            awaitFrames(wv, 2)
        }
        if (webView !== wv || destroyed) throw ExportRenderException("邮件排版已失效，请重试")
    }

    fun destroy() {
        val epoch = lifecycleEpoch.get()
        onMain {
            // 过期销毁（等待期间已有新的 load）不得影响新实例；重复销毁安全。
            if (lifecycleEpoch.get() == epoch) destroyOnMain()
        }
    }

    private fun destroyOnMain() {
        destroyed = true
        generation++
        val wv = webView
        val h = host
        webView = null
        host = null
        val cont = pageFinishedCont
        pageFinishedCont = null
        if (cont != null && cont.isActive) cont.cancel()
        cleanupViews(wv, h, allowStopLoading = true)
    }

    private fun clearViewsOnMain() {
        val wv = webView
        val h = host
        webView = null
        host = null
        val cont = pageFinishedCont
        pageFinishedCont = null
        if (cont != null && cont.isActive) cont.cancel()
        cleanupViews(wv, h, allowStopLoading = fatalError == null)
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else Handler(Looper.getMainLooper()).post(block)
    }

    /** 各步骤独立 runCatching：任何一步抛错都不会跳过后续 detach/destroy 或宿主清理。仅在主线程执行。 */
    private fun cleanupViews(wv: WebView?, h: FrameLayout?, allowStopLoading: Boolean) {
        if (wv != null) {
            if (allowStopLoading) {
                val _ = runCatching { wv.stopLoading() }
            }
            val _ = runCatching { wv.webViewClient = WebViewClient() }
            val _ = runCatching { wv.webChromeClient = WebChromeClient() }
            val _ = runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
            val _ = runCatching { wv.removeAllViews() }
            val _ = runCatching { wv.destroy() }
        }
        if (h != null) {
            val _ = runCatching { (h.parent as? ViewGroup)?.removeView(h) }
            val _ = runCatching { h.removeAllViews() }
        }
    }

    private fun applySize(h: FrameLayout, wv: WebView, width: Int, height: Int) {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        layoutHeightPx = safeH
        h.layoutParams?.let { lp ->
            if (lp.width != safeW || lp.height != safeH) {
                lp.width = safeW
                lp.height = safeH
                h.layoutParams = lp
            }
        }
        wv.layoutParams?.let { lp ->
            if (lp.width != safeW || lp.height != safeH) {
                lp.width = safeW
                lp.height = safeH
                wv.layoutParams = lp
            }
        }
        val ws = View.MeasureSpec.makeMeasureSpec(safeW, View.MeasureSpec.EXACTLY)
        val hs = View.MeasureSpec.makeMeasureSpec(safeH, View.MeasureSpec.EXACTLY)
        h.measure(ws, hs)
        h.layout(0, 0, safeW, safeH)
        if (wv.measuredWidth != safeW || wv.measuredHeight != safeH || wv.width != safeW || wv.height != safeH) {
            wv.measure(ws, hs)
            wv.layout(0, 0, safeW, safeH)
        }
        wv.requestLayout()
    }

    private suspend fun ensureActiveWebView(wv: WebView) {
        currentCoroutineContext().ensureActive()
        if (destroyed || webView !== wv || fatalError != null || mainFrameError != null) {
            throw ExportRenderException(fatalError ?: mainFrameError ?: "邮件排版已中断，请重试")
        }
        if (!wv.isAttachedToWindow || host?.parent == null) {
            throw ExportRenderException("邮件渲染视图未挂载或已移除，导出中止")
        }
    }

    private fun cssToPx(cssPx: Double, widthPx: Int): Int {
        if (!cssPx.isFinite() || cssPx <= 0) return 1
        val px = ceil(cssPx * widthPx / ExportMetrics.CSS_WIDTH.toDouble())
        return when {
            px <= 1.0 -> 1
            px >= Int.MAX_VALUE.toDouble() -> Int.MAX_VALUE
            else -> px.toInt()
        }
    }

    private suspend fun readCssHeight(wv: WebView): Double? {
        val raw = evalJs(wv, HEIGHT_JS, 2_000L) ?: return null
        return raw.toDoubleOrNull()
    }

    private suspend fun evalJs(wv: WebView, script: String, timeoutMs: Long): String? {
        val raw = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<String?> { cont ->
                try {
                    wv.evaluateJavascript(script) { value -> if (cont.isActive) cont.resume(value) }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } ?: return null
        val trimmed = raw.trim()
        if (trimmed == "null" || trimmed.isEmpty()) return null
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length >= 2) {
            return trimmed.substring(1, trimmed.length - 1)
        }
        return trimmed
    }

    /**
     * 等待 [count] 帧动画回调；视图未 attach、进程死亡、脱离窗口或超时都会立即失败而非无限挂起。
     * 只 postOnAnimation，绝不滚动 WebView 或使用滚动截图。
     */
    private suspend fun awaitFrames(wv: WebView, count: Int) = withContext(Dispatchers.Main.immediate) {
        ensureActiveWebView(wv)
        val done = withTimeoutOrNull(5_000L) {
            var remaining = count.coerceAtLeast(1)
            val gate = AtomicBoolean(true)
            suspendCancellableCoroutine<Unit> { cont ->
                lateinit var r: Runnable
                val listener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = Unit
                    override fun onViewDetachedFromWindow(v: View) {
                        finishFrameOnMain(cont, gate, wv, this, r, ExportRenderException("邮件渲染视图已脱离窗口，导出中止"))
                    }
                }
                r = object : Runnable {
                    override fun run() {
                        if (!gate.get() || !cont.isActive) return
                        if (destroyed || webView !== wv || fatalError != null || !wv.isAttachedToWindow) {
                            finishFrameOnMain(cont, gate, wv, listener, this, ExportRenderException(fatalError ?: "邮件渲染视图已失效或未挂载，导出中止"))
                            return
                        }
                        remaining--
                        if (remaining <= 0) {
                            finishFrameOnMain(cont, gate, wv, listener, this, null)
                        } else {
                            wv.postOnAnimation(this)
                        }
                    }
                }
                wv.addOnAttachStateChangeListener(listener)
                cont.invokeOnCancellation {
                    gate.set(false)
                    // invokeOnCancellation 可在任意线程触发；View/listener 清理统一切回 Main。
                    val cancelCleanup: () -> Unit = {
                        val _ = runCatching { wv.removeOnAttachStateChangeListener(listener) }
                        val _ = runCatching { wv.removeCallbacks(r) }
                    }
                    if (Looper.myLooper() == Looper.getMainLooper()) cancelCleanup()
                    else Handler(Looper.getMainLooper()).post { cancelCleanup() }
                }
                if (!wv.isAttachedToWindow || destroyed || webView !== wv || fatalError != null) {
                    finishFrameOnMain(cont, gate, wv, listener, r, ExportRenderException(fatalError ?: "邮件渲染视图未挂载，导出中止"))
                } else {
                    wv.postOnAnimation(r)
                }
            }
            true
        }
        if (done == null) {
            ensureActiveWebView(wv)
            throw ExportRenderException("等待邮件渲染帧超时，请重试")
        }
        ensureActiveWebView(wv)
    }

    /** 必须在主线程调用：先原子关闭 gate 并清理 listener/callbacks，确认 cont 仍 active 再 resume，杜绝双 resume。 */
    private fun finishFrameOnMain(
        cont: CancellableContinuation<Unit>,
        gate: AtomicBoolean,
        wv: WebView,
        listener: View.OnAttachStateChangeListener,
        r: Runnable,
        cause: Throwable?,
    ) {
        if (!gate.compareAndSet(true, false)) return
        val _ = runCatching { wv.removeOnAttachStateChangeListener(listener) }
        val _ = runCatching { wv.removeCallbacks(r) }
        if (!cont.isActive) return
        if (cause != null) cont.resumeWithException(cause) else cont.resume(Unit)
    }

    private fun notifyPageFinished() {
        if (pageFinished) return
        pageFinished = true
        val c = pageFinishedCont
        pageFinishedCont = null
        if (c != null && c.isActive) c.resume(Unit)
    }

    private fun notifyLoadError(message: String) {
        if (pageFinished || mainFrameError != null) return
        mainFrameError = message
        pageFinished = true
        val c = pageFinishedCont
        pageFinishedCont = null
        if (c != null && c.isActive) c.resumeWithException(ExportRenderException(message))
    }

    private companion object {
        const val READY_JS =
            "(function(){try{var im=document.images;for(var i=0;i<im.length;i++){if(!im[i].complete)return 'wait';}" +
                "if(document.fonts&&document.fonts.status!=='loaded')return 'wait';return 'ok';}catch(e){return 'ok';}})()"
        const val HEIGHT_JS =
            "(function(){try{var sy=window.pageYOffset||window.scrollY||0;" +
                "var b=document.body;if(!b)return 1;var h=1;" +
                "var kids=b.querySelectorAll('*');" +
                "for(var i=0;i<kids.length&&i<8000;i++){var t=kids[i].tagName;" +
                "if(t==='SCRIPT'||t==='STYLE'||t==='HEAD')continue;" +
                "var kr=kids[i].getBoundingClientRect();" +
                "if(kr.width>0&&kr.height>0&&kr.bottom+sy>h&&kr.bottom+sy<1e8)h=kr.bottom+sy;}" +
                "return Math.max(1,Math.ceil(h));}catch(e){return 1;}})()"
    }
}
