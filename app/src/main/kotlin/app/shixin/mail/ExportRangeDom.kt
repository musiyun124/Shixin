package app.shixin.mail

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * 预览与离屏导出共用的 WebView 视口/缩放/安全配置（不触碰 WebViewClient / WebChromeClient）。
 * 约定（预览与离屏导出完全一致）：
 * 1) 装载 document.html 前调用本方法配置 WebView；
 * 2) document.html 自带 `<meta name="viewport" content="width=400">`（不带 initial-scale），配合
 *    `useWideViewPort=true + loadWithOverviewMode=true + setSupportZoom(false)`，布局视口 CSS 宽固定 400px，
 *    由 WebView 按自身物理像素宽自动适配缩放（不调用 setInitialScale，不假设 100 或 density）；
 * 3) 装载使用 [EXPORT_BASE_URL]（`loadDataWithBaseURL(EXPORT_BASE_URL, document.html, "text/html", "UTF-8", null)`），
 *    由装载方自行管理 WebViewClient / WebChromeClient（本方法绝不覆盖）；
 * 4) onPageFinished 后主线程调用 [measureExportRange]：测量返回的 `cssWidth` 为实测布局视口 CSS 宽（须≈400），
 *    `scale = view.width / cssWidth` 为 CSS px 到物理像素的实测比例。预览容器宽度大于 400dp 时同样按此缩放，换行一致。
 * 本方法不调用 scrollTo、不改动 WebView 当前滚动位置（测量统一基于文档原点 DOMRect + scrollY）。
 */
internal fun configureExportViewport(view: WebView, document: ExportRangeDocument) {
    view.isVerticalScrollBarEnabled = false
    view.isHorizontalScrollBarEnabled = false
    view.overScrollMode = View.OVER_SCROLL_NEVER
    view.setBackgroundColor(Color.WHITE)
    view.settings.apply {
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
        loadWithOverviewMode = true
        textZoom = 100
    }
}

/** 主线程由 UI 在 onPageFinished 后调用；预览和导出共用，测量 DOM 与实测缩放，失败抛 ExportRenderException。 */
internal suspend fun measureExportRange(
    view: WebView,
    document: ExportRangeDocument,
): ExportRangeLayout = withContext(Dispatchers.Main.immediate) {
    currentCoroutineContext().ensureActive()
    if (view.width <= 0) {
        throw ExportRenderException("邮件预览尚未完成布局，请稍后重试")
    }
    // 所有坐标均为 DOMRect + window.scrollY 的文档原点 CSS 坐标，用户滚动预览不影响结果。
    awaitExportFrames(view, 1)

    val readyDeadline = System.nanoTime() + 12_000_000_000L
    var stableFrames = 0
    var lastSignature: String? = null
    var lastLayout: ExportRangeLayout? = null
    val startNs = System.nanoTime()
    while (true) {
        currentCoroutineContext().ensureActive()
        val raw = try {
            evalExportJs(view, EXPORT_MEASURE_JS, 4_000L)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            throw ExportRenderException("无法测量邮件排版，请重新选择范围")
        } ?: throw ExportRenderException("无法测量邮件排版，请重新选择范围")

        val viewWidthPxSnapshot = view.width.toDouble()
        val layout = try {
            val jsonText = withContext(Dispatchers.Default) { decodeJavascriptResult(raw) }
                ?: throw ExportRenderException("无法解析邮件排版测量结果")
            withContext(Dispatchers.Default) { parseExportLayoutJson(jsonText, viewWidthPxSnapshot, document) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: ExportRenderException) {
            throw e
        } catch (e: Exception) {
            throw ExportRenderException("邮件排版测量结果无效，请重新选择范围")
        }
        // FULL/BODY 允许模板自身宽度适配；CUSTOM 在 verifyCustomRangeLayout 中严格要求 400 CSS 宽一致。
        lastLayout = layout

        val sig = "${layout.height}|${layout.cssWidth}|${layout.visualViewportWidth}|${layout.pairs.size}|${layout.occupied.size}|${layout.missingImages}"
        val isCustomDoc = document.scope == ExportScope.CUSTOM
        // CUSTOM 必须 pendingImages==0 才累计稳定帧，绝不带在载图片放行；
        // FULL/BODY 只按排版几何稳定性累计，慢图片在宽限期内完成则照常等其稳定，超时但几何已稳则带 warning 返回。
        val canSettle = layout.height > 0.0 && (!isCustomDoc || layout.pendingImages == 0)
        if (canSettle && sig == lastSignature) {
            stableFrames++
        } else {
            stableFrames = if (canSettle) 1 else 0
        }
        lastSignature = sig
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        if (stableFrames >= 3 && (isCustomDoc || layout.pendingImages == 0 || elapsedMs >= 2_500L)) break
        if (elapsedMs >= 12_000L) {
            if (layout.pendingImages > 0) {
                throw ExportRenderException("部分图片仍在加载，无法精确测量所选范围，请稍后重试")
            }
            throw ExportRenderException("邮件排版尚未稳定，请稍后重试")
        }
        delay(80L)
        awaitExportFrames(view, 1)
    }

    val result = lastLayout ?: throw ExportRenderException("无法测量邮件排版，请重新选择范围")
    if (!result.height.isFinite() || result.height <= 0.0 || !result.cssWidth.isFinite() || result.cssWidth <= 0.0) {
        throw ExportRenderException("邮件排版高度无效，请重新选择范围")
    }
    val warnings = ArrayList<String>()
    document.warning?.takeIf { it.isNotBlank() }?.let { warnings += it }
    result.warning?.takeIf { it.isNotBlank() }?.let { warnings += it }
    if (result.pendingImages > 0) warnings += "部分图片仍在加载，长图中可能缺失"
    else if (result.missingImages > 0) warnings += "有 ${result.missingImages} 张图片未能加载，长图中将留空或缺失"
    if (result.fixedCount > 0 || result.unsafePositioning) warnings += "邮件含固定定位元素，不支持自定义选区，请使用完整或仅正文导出"
    else if (result.absoluteCount > 0) warnings += "邮件含绝对定位元素，自定义选区可能错位，请谨慎核对预览"
    if (result.contentOverflowX || result.horizontalOverflow) warnings += "邮件存在横向溢出内容，长图右侧可能被裁切"
    if (result.viewportMismatch) warnings += "页面视觉缩放与布局视口不一致，自定义范围坐标可能偏移"
    if (document.scope == ExportScope.CUSTOM) {
        if (result.pendingImages > 0) {
            throw ExportRenderException("部分图片仍在加载，无法精确测量所选范围，请稍后重试")
        }
        if (result.horizontalOverflow || result.contentOverflowX) {
            throw ExportRenderException("邮件内容横向超出视口，无法保证自定义选区完整，请使用完整或仅正文导出")
        }
        if (result.viewportMismatch) {
            throw ExportRenderException("当前视觉缩放与布局视口不一致，不支持精确自定义选区")
        }
    }
    result.copy(warning = warnings.distinct().joinToString("；").takeIf { it.isNotBlank() })
}

internal fun parseExportLayoutJson(
    jsonText: String,
    view: WebView,
    document: ExportRangeDocument,
): ExportRangeLayout = parseExportLayoutJson(jsonText, view.width.toDouble(), document)

internal fun parseExportLayoutJson(
    jsonText: String,
    viewWidthPxRaw: Double,
    document: ExportRangeDocument,
): ExportRangeLayout {
    val root = JSONObject(jsonText)
    val height = (root.opt("height") as? Number)?.toDouble()
        ?: throw ExportRenderException("缺少排版高度")
    val cssWidth = (root.opt("cssWidth") as? Number)?.toDouble() ?: ExportMetrics.CSS_WIDTH.toDouble()
    val viewWidthPx = viewWidthPxRaw.coerceAtLeast(1.0)
    val scale = viewWidthPx / cssWidth.coerceAtLeast(1.0)

    val anchors = ArrayList<Double>()
    root.optJSONArray("anchors")?.let { arr ->
        for (i in 0 until arr.length()) {
            (arr.opt(i) as? Number)?.toDouble()?.let { if (it.isFinite()) anchors += it }
        }
    }
    val pairs = ArrayList<ExportPairBounds>()
    root.optJSONArray("pairs")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.opt(i) as? JSONObject ?: continue
            val id = (o.opt("id") as? Number)?.toInt() ?: continue
            val t = (o.opt("top") as? Number)?.toDouble() ?: continue
            val b = (o.opt("bottom") as? Number)?.toDouble() ?: continue
            pairs += ExportPairBounds(id, t, b)
        }
    }
    val occupied = ArrayList<ExportOccupiedRange>()
    root.optJSONArray("occupied")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.opt(i) as? JSONObject ?: continue
            val t = (o.opt("top") as? Number)?.toDouble() ?: continue
            val b = (o.opt("bottom") as? Number)?.toDouble() ?: continue
            occupied += ExportOccupiedRange(t, b)
        }
    }
    val rootOpt = root
    val fpFromDom = rootOpt.optString("fingerprint", "")
    val expectedFp = document.fingerprint
    if (expectedFp.isNotBlank() && fpFromDom.isNotEmpty() && fpFromDom != expectedFp) {
        throw ExportRenderException("预览内容与冻结文档不一致，请重新选择范围")
    }
    val domContent = exportParseContentMode(rootOpt.optString("content", ""))
    val domLang = rootOpt.optString("lang", "")
    val windowTop = (root.opt("windowTop") as? Number)?.toDouble()
    val windowHeight = (root.opt("windowHeight") as? Number)?.toDouble()
    val scrollX = (root.opt("scrollX") as? Number)?.toDouble() ?: 0.0
    if (scrollX != 0.0) {
        throw ExportRenderException("页面存在横向滚动偏移（scrollX=$scrollX），无法保证坐标一致")
    }
    val innerWidthCss = (root.opt("innerWidthCss") as? Number)?.toDouble()
        ?: (root.opt("layoutWidthCss") as? Number)?.toDouble() ?: cssWidth
    val layoutWidthCss = (root.opt("layoutWidthCss") as? Number)?.toDouble() ?: cssWidth
    val visualWidthCss = (root.opt("visualViewportWidth") as? Number)?.toDouble() ?: innerWidthCss
    val scrollWidthCss = (root.opt("scrollWidthCss") as? Number)?.toDouble() ?: layoutWidthCss
    val maxRightCss = (root.opt("maxRightCss") as? Number)?.toDouble() ?: layoutWidthCss
    return ExportRangeLayout(
        height = height,
        width = layoutWidthCss,
        fingerprint = if (expectedFp.isNotBlank()) expectedFp else fpFromDom,
        anchors = anchors,
        pairs = pairs,
        occupied = occupied,
        bodyTop = (root.opt("bodyTop") as? Number)?.toDouble() ?: 0.0,
        bodyBottom = (root.opt("bodyBottom") as? Number)?.toDouble() ?: height,
        cssWidth = layoutWidthCss,
        scale = scale,
        content = domContent ?: document.content,
        language = domLang.ifEmpty { document.language },
        missingImages = (root.opt("missingImages") as? Number)?.toInt() ?: 0,
        pendingImages = (root.opt("pendingImages") as? Number)?.toInt() ?: 0,
        fixedCount = (root.opt("fixedCount") as? Number)?.toInt() ?: 0,
        absoluteCount = (root.opt("absoluteCount") as? Number)?.toInt() ?: 0,
        pairInvalid = (root.opt("pairInvalid") as? Boolean) ?: false,
        unsafePositioning = (root.opt("unsafePositioning") as? Boolean) ?: false,
        warning = root.optString("warning", "").takeIf { it.isNotBlank() },
        windowTop = windowTop,
        windowHeight = windowHeight,
        visualViewportWidth = visualWidthCss,
        innerWidthCss = innerWidthCss,
        scrollWidthCss = scrollWidthCss,
        maxRightCss = maxRightCss,
        horizontalOverflow = (root.opt("horizontalOverflow") as? Boolean) ?: false,
        contentOverflowX = (root.opt("contentOverflowX") as? Boolean) ?: false,
        viewportMismatch = (root.opt("viewportMismatch") as? Boolean) ?: false,
    )
}

/** 解码 WebView evaluateJavascript 对字符串返回值加的外层 JSON 引号与转义（纯 Kotlin，无 org.json 字符串解析依赖）。 */
internal fun decodeJavascriptResult(raw: String?): String? {
    if (raw == null) return null
    val t = raw.trim()
    if (t.isEmpty() || t == "null") return null
    if (t.length < 2 || t.first() != '"' || t.last() != '"') return t
    val sb = StringBuilder(t.length)
    var i = 1
    while (i < t.length - 1) {
        val c = t[i++]
        if (c != '\\') {
            sb.append(c)
            continue
        }
        if (i >= t.length - 1) break
        when (val e = t[i++]) {
            '"' -> sb.append('"')
            '\\' -> sb.append('\\')
            '/' -> sb.append('/')
            'b' -> sb.append('\b')
            'f' -> sb.append(12.toChar())
            'n' -> sb.append('\n')
            'r' -> sb.append('\r')
            't' -> sb.append('\t')
            'u' -> {
                if (i + 4 > t.length - 1) return null
                val code = t.substring(i, i + 4).toIntOrNull(16) ?: return null
                sb.append(code.toChar())
                i += 4
            }
            else -> sb.append(e)
        }
    }
    return sb.toString()
}

/**
 * 供范围预览 UI 将手指相对 WebView 的本地像素坐标转换为文档 CSS y：
 * cssY = (localYPx + scrollYPx) / scale，其中 scale = viewWidthPx / layout.cssWidth（实测缩放）。
 */
internal fun exportCssYForTouch(
    localYPx: Float,
    viewWidthPx: Int,
    cssWidth: Double,
    scrollYPx: Float,
): Double {
    if (viewWidthPx <= 0 || !cssWidth.isFinite() || cssWidth <= 0.0) return 0.0
    val scale = viewWidthPx.toDouble() / cssWidth
    return (localYPx.toDouble() + scrollYPx.toDouble()) / scale
}

/** 供范围预览 UI 将文档 CSS y 映射为相对 WebView 本地像素 y（画选区遮罩/手柄时加上 WebView 在屏幕中的位置）。 */
internal fun exportCssToLocalYPx(
    cssY: Double,
    viewWidthPx: Int,
    cssWidth: Double,
    scrollYPx: Float,
): Float {
    if (viewWidthPx <= 0 || !cssWidth.isFinite() || cssWidth <= 0.0) return 0f
    val scale = viewWidthPx.toDouble() / cssWidth
    return ((cssY * scale) - scrollYPx.toDouble()).toFloat()
}

internal suspend fun evalExportJs(wv: WebView, script: String, timeoutMs: Long): String? {
    val raw = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine<String?> { cont ->
            try {
                wv.evaluateJavascript(script) { value -> if (cont.isActive) cont.resume(value) }
            } catch (e: Exception) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        }
    } ?: return null
    return raw
}

internal suspend fun awaitExportFrames(wv: WebView, count: Int) {
    var remaining = count.coerceAtLeast(1)
    val gate = AtomicBoolean(true)
    withContext(Dispatchers.Main.immediate) {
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
            cont.invokeOnCancellation {
                Handler(Looper.getMainLooper()).post { wv.removeCallbacks(r) }
            }
            wv.postOnAnimation(r)
        }
    }
}

private const val EXPORT_MEASURE_JS = """
(function(){
  try {
    var de = document.documentElement, body = document.body;
    if (!body || !de) return JSON.stringify({height:0, cssWidth:0, pairInvalid:true});
    var sx = window.pageXOffset || window.scrollX || 0;
    var sy = window.pageYOffset || window.scrollY || 0;
    // 视觉视口换算出的真实 CSS 宽：visualViewport.width 已经是 CSS px；innerWidth 在无缩放时即布局视口 CSS 宽。
    var innerWCss = window.innerWidth || 400;
    var visualWCss = (window.visualViewport && window.visualViewport.width) ? window.visualViewport.width : innerWCss;
    var visualScale = (window.visualViewport && window.visualViewport.scale) ? window.visualViewport.scale : 1;
    var layoutCssW = de.clientWidth || Math.round(innerWCss) || 400;
    var cssW = layoutCssW;
    var rawAttr = de.getAttribute('data-sx-start');
    var winTop = rawAttr !== null && rawAttr !== '' ? parseFloat(rawAttr) : null;
    var rawWH = de.getAttribute('data-sx-window-height');
    var winH = rawWH !== null && rawWH !== '' ? parseFloat(rawWH) : null;

    function vis(el, cs) {
      cs = cs || window.getComputedStyle(el);
      if (cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse') return false;
      if (cs.opacity === '0') return false;
      return true;
    }
    function isSkipTag(t) {
      return t==='script'||t==='style'||t==='noscript'||t==='template'||t==='link'||t==='meta'||t==='head'||t==='title';
    }

    var occ = [];
    var anchors = [];
    function pushOcc(t, b) {
      t = t + sy; b = b + sy;
      if (!isFinite(t) || !isFinite(b) || b <= t) return;
      occ.push({top: t, bottom: b});
    }

    // 1. 文本 Range 行盒（不把包裹全文的 div 当内容）
    var walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT, {
      acceptNode: function(n) {
        if (!n.nodeValue || !n.nodeValue.trim()) return NodeFilter.FILTER_REJECT;
        var p = n.parentElement;
        if (!p || isSkipTag(p.tagName.toLowerCase())) return NodeFilter.FILTER_REJECT;
        return NodeFilter.FILTER_ACCEPT;
      }
    });
    var textNodes = [];
    var tn;
    while ((tn = walker.nextNode()) && textNodes.length < 24000) textNodes.push(tn);
    for (var ti = 0; ti < textNodes.length; ti++) {
      var node = textNodes[ti];
      var pe = node.parentElement;
      if (!pe) continue;
      var pcs = window.getComputedStyle(pe);
      if (!vis(pe, pcs)) continue;
      try {
        var rg = document.createRange();
        rg.selectNodeContents(node);
        var rects = rg.getClientRects();
        for (var ri = 0; ri < rects.length; ri++) {
          var rr = rects[ri];
          if (rr.width > 0.4 && rr.height > 0.4) pushOcc(rr.top, rr.bottom);
        }
        rg.detach && rg.detach();
      } catch (ignoreRange) {}
    }

    // 2. 图片、表格、媒体、水平线、pre 与背景图块
    var all = body.querySelectorAll('*');
    var fixedCount = 0, absoluteCount = 0, missingImages = 0, pendingImages = 0, unsafe = false;
    var pairInvalid = false;
    for (var ei = 0; ei < all.length && ei < 40000; ei++) {
      var el = all[ei];
      var tag = el.tagName.toLowerCase();
      if (isSkipTag(tag)) continue;
      var cs = window.getComputedStyle(el);
      if (cs.position === 'fixed' || cs.position === 'sticky') { fixedCount++; unsafe = true; }
      else if (cs.position === 'absolute') {
        var isBoxMediaAbs = tag==='img'||tag==='svg'||tag==='canvas'||tag==='video'||tag==='table';
        absoluteCount++;
        if (!isBoxMediaAbs) unsafe = true;
      }
      if (cs.position === 'fixed' || cs.position === 'sticky') {
        var frect = el.getBoundingClientRect();
        if (frect.width > 0 && frect.height > 0) pushOcc(frect.top, frect.bottom);
        continue;
      }
      // 图片完成/失败计数必须先于可见性与几何尺寸过滤：0 尺寸或 visibility:hidden 的在载图片不能被漏计。
      // getClientRects() 为空表示自身或祖先 display:none（不参与渲染盒树），不计入加载状态。
      if (tag === 'img') {
        var src = el.getAttribute('src') || '';
        if (src && el.getClientRects().length > 0) {
          if (!el.complete) pendingImages++;
          else if (el.naturalWidth === 0) missingImages++;
        }
      }
      if (!vis(el, cs)) continue;
      var r = el.getBoundingClientRect();
      if (r.width <= 0 || r.height <= 0) continue;
      var isBoxMedia = tag==='img'||tag==='svg'||tag==='canvas'||tag==='video'||tag==='table'||tag==='hr'||tag==='pre';
      var hasBg = cs.backgroundImage && cs.backgroundImage !== 'none';
      var isLink = tag === 'a';
      if (isBoxMedia || hasBg || isLink) {
        pushOcc(r.top, r.bottom);
      }
    }

    // 合并 occupied 区间，限制规模
    occ.sort(function(a, b){ return a.top - b.top; });
    var merged = [];
    for (var oi = 0; oi < occ.length; oi++) {
      var cur = occ[oi];
      if (merged.length === 0) { merged.push({top: cur.top, bottom: cur.bottom}); }
      else {
        var last = merged[merged.length - 1];
        if (cur.top <= last.bottom + 0.5) { if (cur.bottom > last.bottom) last.bottom = cur.bottom; }
        else merged.push({top: cur.top, bottom: cur.bottom});
      }
    }
    if (merged.length > 8000) merged.length = 8000;

    // 3. pair 边界与严格校验（只在双语模式下读取 data-sx-pair）
    var contentMode = de.getAttribute('data-sx-content') || '';
    var pairEls = contentMode === 'bilingual' ? document.querySelectorAll('[data-sx-pair]') : [];
    var rowGroups = {};
    var rowKeyMap = typeof WeakMap !== 'undefined' ? new WeakMap() : null;
    var rowSeq = 1;
    var pairs = [];
    var seenIds = {};
    var lastDomId = 0;
    for (var pi = 0; pi < pairEls.length; pi++) {
      var pel = pairEls[pi];
      var idStr = pel.getAttribute('data-sx-pair') || '';
      if (!/^[1-9][0-9]*$/.test(idStr)) { pairInvalid = true; continue; }
      var id = parseInt(idStr, 10);
      if (id > 10000000 || seenIds[id]) { pairInvalid = true; continue; }
      seenIds[id] = true;
      if (id <= lastDomId) pairInvalid = true;
      lastDomId = id;
      if (pel.querySelector('[data-sx-pair]')) pairInvalid = true;
      var pp = pel.parentElement;
      if (pp && pp.closest && pp.closest('[data-sx-pair]')) pairInvalid = true;
      var pr = pel.getBoundingClientRect();
      // pair 顶部/底部取容器盒与内部文字行盒并集，避免行内对容器盒外溢
      var topLocal = pr.top + sy, botLocal = pr.bottom + sy;
      try {
        var prg = document.createRange();
        prg.selectNodeContents(pel);
        var prRects = prg.getClientRects();
        for (var pri = 0; pri < prRects.length; pri++) {
          var prr = prRects[pri];
          if (prr.width > 0.4 && prr.height > 0.4) {
            if (prr.top + sy < topLocal) topLocal = prr.top + sy;
            if (prr.bottom + sy > botLocal) botLocal = prr.bottom + sy;
          }
        }
      } catch (ignorePr) {}
      if (botLocal > topLocal) {
        var cell = pel.tagName.toLowerCase() === 'td' || pel.tagName.toLowerCase() === 'th' ? pel : (pel.closest ? pel.closest('td,th') : null);
        var tr = cell && cell.parentElement ? cell.parentElement : (pel.closest ? pel.closest('tr') : null);
        if (tr && tr.tagName && tr.tagName.toLowerCase() === 'tr') {
          if (!rowKeyMap) rowKeyMap = typeof WeakMap !== 'undefined' ? new WeakMap() : null;
          var key = rowKeyMap ? rowKeyMap.get(tr) : null;
          if (!key) {
            key = 'trk_' + rowSeq++;
            if (rowKeyMap) rowKeyMap.set(tr, key); else key = null;
          }
          var bucket = key ? rowGroups[key] : null;
          if (!bucket) {
            bucket = {id: id, top: topLocal, bottom: botLocal};
            if (key) rowGroups[key] = bucket; else pairs.push(bucket);
          } else {
            bucket.id = Math.min(bucket.id, id);
            bucket.top = Math.min(bucket.top, topLocal);
            bucket.bottom = Math.max(bucket.bottom, botLocal);
          }
        } else {
          pairs.push({id: id, top: topLocal, bottom: botLocal});
        }
      } else {
        pairInvalid = true;
      }
    }
    Object.keys(rowGroups).forEach(function(k){ pairs.push(rowGroups[k]); });
    pairs.sort(function(a, b){ return a.top - b.top || a.id - b.id; });
    // 为保持纵向顺序编码且标识真实存在的最小段号，行组合并后的 id 在后续按纵向顺序重编为 1..M（单调且连续唯一）
    for (var rp = 0; rp < pairs.length; rp++) pairs[rp].id = rp + 1;
    for (var ovi = 1; ovi < pairs.length; ovi++) {
      if (pairs[ovi].top < pairs[ovi - 1].bottom - 0.5) pairInvalid = true;
    }
    if (contentMode === 'bilingual' && pairs.length === 0) pairInvalid = true;

    var br = body.getBoundingClientRect();
    var bodyTop = br.top + sy;
    var bodyBottom = br.bottom + sy;
    var maxBottom = bodyBottom;
    for (var mi = 0; mi < merged.length; mi++) {
      if (merged[mi].bottom > maxBottom) maxBottom = merged[mi].bottom;
    }
    for (var pi2 = 0; pi2 < pairs.length; pi2++) {
      if (pairs[pi2].bottom > maxBottom) maxBottom = pairs[pi2].bottom;
      anchors.push(pairs[pi2].top, pairs[pi2].bottom);
    }
    for (var ai = 0; ai < merged.length; ai++) anchors.push(merged[ai].top, merged[ai].bottom);

    var contentBottom = Math.max(bodyTop, maxBottom);
    if (pairs.length > 0 || merged.length > 0) {
      // 有真实内容时以实际内容最大底边为准（避免 body/视口最小高度把空白尾部垫入 height）
      contentBottom = Math.max(1, contentBottom);
    }
    var height;
    if (winH !== null && isFinite(winH) && winH > 0) {
      height = winH;
    } else {
      height = contentBottom;
    }
    anchors.push(0, bodyTop, height);
    anchors = anchors.filter(function(v){ return isFinite(v) && v >= 0 && v <= height; });
    anchors.sort(function(a, b){ return a - b; });
    var uniqAnchors = [];
    for (var ui = 0; ui < anchors.length && uniqAnchors.length < 12000; ui++) {
      var av = anchors[ui];
      if (uniqAnchors.length === 0 || av > uniqAnchors[uniqAnchors.length - 1]) uniqAnchors.push(av);
    }

    // 水平溢出检测：超过有效视觉视口 CSS 宽（并考虑最大文档右边界）
    var docScrollW = Math.max(de.scrollWidth || 0, body.scrollWidth || 0);
    var maxRight = 0;

    // 用可见块/表格/图片的最大 right 判定横向溢出（比 scrollWidth 更精确排除纯空白右留白）
    for (var ri2 = 0; ri2 < all.length && ri2 < 20000; ri2++) {
      var hel = all[ri2];
      var htag = hel.tagName.toLowerCase();
      if (htag==='script'||htag==='style'||htag==='br') continue;
      var hcs = window.getComputedStyle(hel);
      if (!vis(hel, hcs)) continue;
      if (hcs.position === 'fixed' || hcs.position === 'sticky') continue;
      var hr = hel.getBoundingClientRect();
      if (hr.width > 0 && hr.height > 0 && hr.right + sx > maxRight && hr.right + sx < 1e7) maxRight = hr.right + sx;
    }
    var viewportTol = Math.max(2.0, layoutCssW * 0.02);
    // 视口失配按实测可见 CSS 宽（visualViewport.width 本身已是 CSS px）与布局视口/窗口 CSS 宽对照判断，
    // 不再以 visualScale != 1 判失配：meta width=400 + fit-to-width/overview 的正常 page scale 本就可为 0.85/1.1 等。
    // 真实捏合缩放/异常缩放导致可见 CSS 宽偏离布局宽（或 clientWidth/innerWidth 宽度偏离）时仍阻断。
    var viewportMismatch = !isFinite(visualScale) || visualScale <= 0 ||
      !isFinite(visualWCss) || visualWCss <= 0 ||
      Math.abs(visualWCss - layoutCssW) > viewportTol ||
      Math.abs(visualWCss - innerWCss) > viewportTol ||
      Math.abs(layoutCssW - innerWCss) > viewportTol;
    var contentOverflowX = maxRight > layoutCssW + viewportTol || docScrollW > layoutCssW + viewportTol + 32;
    var horizontalOverflow = contentOverflowX || sx !== 0;

    var fp = de.getAttribute('data-sx-fp') || '';
    var lang = de.getAttribute('data-sx-lang') || '';
    return JSON.stringify({
      height: height,
      cssWidth: cssW,
      innerWidthCss: innerWCss,
      layoutWidthCss: layoutCssW,
      visualViewportWidth: visualWCss,
      visualScale: visualScale,
      scrollX: sx,
      scrollY: sy,
      maxRightCss: maxRight,
      scrollWidthCss: docScrollW,
      contentOverflowX: contentOverflowX,
      horizontalOverflow: horizontalOverflow,
      viewportMismatch: viewportMismatch,
      bodyTop: bodyTop,
      bodyBottom: bodyBottom,
      windowTop: winTop,
      windowHeight: winH,
      fingerprint: fp,
      lang: lang,
      content: contentMode,
      anchors: uniqAnchors,
      pairs: pairs,
      occupied: merged,
      missingImages: missingImages,
      pendingImages: pendingImages,
      fixedCount: fixedCount,
      absoluteCount: absoluteCount,
      pairInvalid: pairInvalid,
      unsafePositioning: unsafe
    });
  } catch (e) {
    return JSON.stringify({height: 0, cssWidth: 0, pairInvalid: true, warning: 'measure-error'});
  }
})()
"""
