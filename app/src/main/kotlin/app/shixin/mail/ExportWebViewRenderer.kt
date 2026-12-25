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

internal class ExportRenderException(message: String) : Exception(message)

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
    private var pageFinishedCont: CancellableContinuation<Unit>? = null

    suspend fun load(html: String, contentWidthPx: Int): Int = withContext(Dispatchers.Main.immediate) {
        try {
            currentCoroutineContext().ensureActive()
            if (contentWidthPx <= 0) throw ExportRenderException("邮件排版失败，请重试")
            clearViews()
            destroyed = false
            this@ExportWebViewRenderer.contentWidthPx = contentWidthPx
            pageFinished = false
            mainFrameError = null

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
            val wv = WebView(activity).apply {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                setBackgroundColor(Color.TRANSPARENT)
                isClickable = false
                isFocusable = false
                isFocusableInTouchMode = false
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    databaseEnabled = false
                    blockNetworkLoads = true
                    blockNetworkImage = true
                    loadsImagesAutomatically = true
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                    mediaPlaybackRequiresUserGesture = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    useWideViewPort = true
                    loadWithOverviewMode = false
                }
                setInitialScale(100)
            }
            wv.webChromeClient = WebChromeClient()
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    if (view !== wv || mainFrameError != null) return
                    notifyPageFinished()
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (view === wv && request.isForMainFrame) {
                        notifyLoadError("邮件排版失败，请重试")
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (view === wv) {
                        notifyLoadError("邮件排版失败，请重试")
                        view.post { if (webView === view) clearViews() }
                    }
                    return true
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url?.toString()
                    return !(u == "about:blank" || u == "https://mail.invalid/")
                }
            }

            host = h
            webView = wv
            h.addView(wv, FrameLayout.LayoutParams(contentWidthPx, 1))
            root.addView(h, FrameLayout.LayoutParams(contentWidthPx, 1))
            applySize(h, wv, contentWidthPx, 1)

            wv.loadDataWithBaseURL("https://mail.invalid/", html, "text/html", "UTF-8", null)

            // 1. 等待主文档加载完成（最长 20s，超时抛 ExportRenderException 而非取消协程）。
            val finished = withTimeoutOrNull(20_000L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    pageFinishedCont = cont
                    cont.invokeOnCancellation { if (pageFinishedCont === cont) pageFinishedCont = null }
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

            // 最终再读一次高度并同步布局，保证返回值与实际排版高度一致。
            ensureActiveWebView(wv)
            val finalCss = readCssHeight(wv)
            val finalPx = (if (finalCss != null && finalCss > 0) cssToPx(finalCss, contentWidthPx) else targetPx)
                .coerceAtLeast(1)
            if (layoutHeightPx < finalPx || wv.height < finalPx) {
                applySize(h, wv, contentWidthPx, finalPx)
                awaitFrames(wv, 2)
            }
            maxOf(finalPx, layoutHeightPx, wv.height).coerceAtLeast(1)
        } catch (t: Throwable) {
            clearViews()
            throw t
        }
    }

    /** 主线程绘制 [contentYPx, contentYPx + heightPx) 到 target 的 (left, top)。 */
    suspend fun drawInto(target: Bitmap, left: Int, top: Int, contentYPx: Int, heightPx: Int) {
        withContext(Dispatchers.Main.immediate) {
            currentCoroutineContext().ensureActive()
            val wv = webView
            val h = host
            if (destroyed || wv == null || h == null || target.isRecycled || heightPx <= 0) {
                throw ExportRenderException("邮件排版已失效，请重试")
            }
            val neededBottom = (contentYPx.toLong() + heightPx.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (wv.height < neededBottom) {
                applySize(h, wv, contentWidthPx, neededBottom)
                awaitFrames(wv, 2)
            }
            currentCoroutineContext().ensureActive()
            if (webView !== wv || destroyed || target.isRecycled) {
                throw ExportRenderException("邮件排版已失效，请重试")
            }
            val clipW = minOf(contentWidthPx, target.width - left).coerceAtLeast(0)
            val clipH = minOf(heightPx, target.height - top).coerceAtLeast(0)
            val canvas = Canvas(target)
            val save = canvas.save()
            try {
                canvas.clipRect(left, top, left + clipW, top + clipH)
                canvas.translate(left.toFloat(), (top - contentYPx).toFloat())
                wv.draw(canvas)
            } finally {
                canvas.restoreToCount(save)
            }
        }
    }

    fun destroy() {
        destroyed = true
        val wv = webView
        val h = host
        webView = null
        host = null
        pageFinishedCont?.let { if (it.isActive) it.cancel() }
        pageFinishedCont = null
        val cleanup: () -> Unit = {
            runCatching {
                pageFinishedCont = null
                if (wv != null) {
                    wv.stopLoading()
                    wv.webViewClient = WebViewClient()
                    wv.webChromeClient = WebChromeClient()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.removeAllViews()
                    wv.destroy()
                }
                if (h != null) {
                    (h.parent as? ViewGroup)?.removeView(h)
                    h.removeAllViews()
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup()
        else Handler(Looper.getMainLooper()).post(cleanup)
    }

    private fun clearViews() {
        val wv = webView
        val h = host
        webView = null
        host = null
        pageFinishedCont?.let { if (it.isActive) it.cancel() }
        pageFinishedCont = null
        val cleanup: () -> Unit = {
            runCatching {
                if (wv != null) {
                    wv.stopLoading()
                    wv.webViewClient = WebViewClient()
                    wv.webChromeClient = WebChromeClient()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.removeAllViews()
                    wv.destroy()
                }
                if (h != null) {
                    (h.parent as? ViewGroup)?.removeView(h)
                    h.removeAllViews()
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup()
        else Handler(Looper.getMainLooper()).post(cleanup)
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
        if (destroyed || webView !== wv) {
            throw ExportRenderException(mainFrameError ?: "邮件排版已中断，请重试")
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

    private suspend fun awaitFrames(wv: WebView, count: Int) {
        var remaining = count.coerceAtLeast(1)
        val gate = AtomicBoolean(true)
        suspendCancellableCoroutine<Unit> { cont ->
            val r = object : Runnable {
                override fun run() {
                    if (!cont.isActive) return
                    remaining--
                    if (remaining <= 0) {
                        if (gate.compareAndSet(true, false)) cont.resume(Unit)
                    } else {
                        wv.postOnAnimation(this)
                    }
                }
            }
            cont.invokeOnCancellation { wv.removeCallbacks(r) }
            wv.postOnAnimation(r)
        }
    }

    private fun notifyPageFinished() {
        if (pageFinished) return
        pageFinished = true
        val c = pageFinishedCont
        pageFinishedCont = null
        if (c != null && c.isActive) c.resume(Unit)
    }

    private fun notifyLoadError(message: String) {
        if (pageFinished) return
        pageFinished = true
        mainFrameError = message
        val c = pageFinishedCont
        pageFinishedCont = null
        if (c != null && c.isActive) c.resumeWithException(ExportRenderException(message))
    }

    private companion object {
        const val READY_JS =
            "(function(){try{var im=document.images;for(var i=0;i<im.length;i++){if(!im[i].complete)return 'wait';}" +
                "if(document.fonts&&document.fonts.status!=='loaded')return 'wait';return 'ok';}catch(e){return 'ok';}})()"
        const val HEIGHT_JS =
            "(function(){try{var b=document.body,e=document.documentElement;" +
                "return Math.max(b?b.scrollHeight:0,b?b.offsetHeight:0,e?e.scrollHeight:0,e?e.offsetHeight:0,e?e.clientHeight:0,1);}" +
                "catch(e){return 0;}})()"
    }
}
