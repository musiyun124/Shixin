package app.shixin.mail

import android.app.Activity
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface ExportState {
    data object Idle : ExportState
    data class Working(val step: String, val progress: Float?) : ExportState
    data class Done(
        val files: List<File>,
        val config: ExportConfig,
        val warning: String? = null,
    ) : ExportState
    data class Failed(val message: String) : ExportState
    data object Cancelled : ExportState
}

internal data class ExportRequest(
    val owner: String,
    val accountAddress: String,
    val mail: Letter,
    val header: ExportHeader,
    val config: ExportConfig,
    val language: String,
    val translation: ExportTranslationData?,
    val remoteImages: Boolean,
)

internal class ExportManager(private val activity: Activity) {
    var state: ExportState by mutableStateOf(ExportState.Idle)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val storage = ExportStorage(activity)

    private var cleanupJob: Job? = null
    private var job: Job? = null
    private var renderer: ExportWebViewRenderer? = null
    private var runSeq = 0L
    private var released = false
    private var lastRequest: ExportRequest? = null
    private var vault: LocalVault? = null

    /** 本 Manager 生命周期内实际写出的文件；清理与 release 只删这些文件，绝不清空整个目录误删他人文件。 */
    private val ownedFiles = LinkedHashSet<String>()
    private val ownedLock = Any()

    /** 最近 prepareRange 冻结的完整含头快照（按 fingerprint 索引，最多 3 份；reset 仅保留当前确认自定义选区对应项）。 */
    private val frozenDocs = LinkedHashMap<String, ExportRangeDocument>()

    suspend fun prepareRange(request: ExportRequest): ExportRangeDocument {
        if (released) throw CancellationException("导出已关闭")
        // 强制完整含头：忽略 request.config.scope 与 request.config.selection。
        val fullConfig = request.config.copy(scope = ExportScope.FULL, selection = null)
        val fullRequest = request.copy(config = fullConfig)
        val built = prepareBuiltHtml(fullRequest, fullConfig)
        val doc = withContext(Dispatchers.Default) {
            currentCoroutineContext().ensureActive()
            val fp = exportComputeDocumentFingerprint(built.html, built.content, request.language)
            ExportRangeDocument(
                html = exportStampHtml(built.html, fp, built.content, request.language),
                warning = built.warning,
                content = built.content,
                scope = ExportScope.FULL,
                language = request.language,
                fingerprint = fp,
            )
        }
        synchronized(ownedLock) {
            if (!released) {
                frozenDocs[doc.fingerprint] = doc
                while (frozenDocs.size > 3) {
                    val firstKey = frozenDocs.keys.firstOrNull() ?: break
                    frozenDocs.remove(firstKey)
                }
            }
        }
        return doc
    }

    fun start(request: ExportRequest) {
        if (released) return
        lastRequest = request
        val previousFiles = (state as? ExportState.Done)?.files.orEmpty()
        cancelRunning()
        scheduleDelete(previousFiles)
        val id = ++runSeq
        state = ExportState.Working("准备中", null)
        job = scope.launch {
            var localRenderer: ExportWebViewRenderer? = null
            var producedFiles: List<File> = emptyList()
            var succeeded = false
            try {
                currentCoroutineContext().ensureActive()
                val config = request.config
                val effectiveScope = when (config.scope) {
                    ExportScope.CUSTOM -> {
                        if (config.selection == null) {
                            throw ExportRenderException("尚未选择导出范围，请先选择范围")
                        }
                        ExportScope.CUSTOM
                    }
                    else -> config.scope
                }

                state = ExportState.Working("准备内容", null)
                val prepared = prepareFrozenDocument(request, config, effectiveScope)

                currentCoroutineContext().ensureActive()
                if (id != runSeq || released) throw CancellationException("导出已取消")

                // 译文/配对失败产生的提示绝不可作为成功长图导出。
                if (prepared.warning != null) {
                    throw ExportRenderException(prepared.warning)
                }

                val htmlDoc: ExportRangeDocument
                val customSelection: ExportSelection?
                if (effectiveScope == ExportScope.CUSTOM) {
                    val sel = config.selection!!
                    customSelection = sel
                    htmlDoc = withContext(Dispatchers.Default) {
                        currentCoroutineContext().ensureActive()
                        buildCustomRangeDocument(prepared, sel, config, request.language)
                    }
                } else {
                    htmlDoc = prepared
                    customSelection = null
                }

                state = ExportState.Working("正在排版", 0.05f)
                val outputWidthPx = ExportMetrics.outputWidth(config)
                val contentWidthPx = ExportMetrics.contentWidthPx(outputWidthPx)
                if (contentWidthPx <= 0) throw ExportRenderException("邮件排版失败，请重试")

                val r = ExportWebViewRenderer(activity)
                localRenderer = r
                renderer = r
                val measuredLayout = renderAndMeasure(r, htmlDoc, contentWidthPx, customSelection != null)

                if (measuredLayout.content != null && measuredLayout.content != config.content) {
                    throw ExportRenderException("导出内容模式与请求不一致，请重新生成")
                }
                if (request.language.isNotBlank() && measuredLayout.language.isNotBlank() &&
                    !bilingualLanguageMatches(request.language, measuredLayout.language)
                ) {
                    throw ExportRenderException("导出翻译语言与请求不一致，请重新生成")
                }
                val scale = (contentWidthPx.toDouble() / measuredLayout.cssWidth.coerceAtLeast(1.0))
                    .takeIf { it.isFinite() && it > 0.0 }
                    ?: throw ExportRenderException("邮件排版缩放异常，请重试")

                // verify 与 planSnappedSlices 属于 CPU 密集扫描，移出主线程执行。
                // 绘制前一次性确定 backing 高度：若 backing 不足以覆盖目标像素高度，先精确改尺寸并复测，绝不在测量校验后盲目扩高。
                var layout: ExportRangeLayout = measuredLayout
                var plan: ExportPlan
                var pass = 0
                while (true) {
                    pass++
                    val neededPx: Int
                    if (customSelection != null) {
                        val spanHeightCss = customSelection.end - customSelection.start
                        val maxRangeCss = maxExportRangeCssHeight(config)
                        if (spanHeightCss > maxRangeCss + 0.01) {
                            if (id == runSeq && !released) state = ExportState.Failed("所选范围过长，超出导出上限，请缩小范围")
                            return@launch
                        }
                        neededPx = exportCustomHeightPx(spanHeightCss, scale)
                    } else {
                        neededPx = exportFullHeightPx(layout.height.coerceAtLeast(1.0), scale)
                    }
                    val backingNow = r.backingHeightPx()
                    if (backingNow < neededPx) {
                        if (pass >= 3) throw ExportRenderException("排版高度持续变化，请稍后重试")
                        r.resizeBackingExact(neededPx)
                        layout = renderAndMeasure(r, htmlDoc, contentWidthPx, isCustom = customSelection != null, alreadySized = true)
                        continue
                    }
                    if (customSelection != null && layout.pendingImages > 0) {
                        throw ExportRenderException("部分图片仍在加载，无法精确导出所选范围，请稍后重试")
                    }
                    val layoutForVerify = layout
                    val candidate = withContext(Dispatchers.Default) {
                        currentCoroutineContext().ensureActive()
                        if (customSelection != null) {
                            verifyCustomRangeLayout(
                                layout = layoutForVerify,
                                selection = customSelection,
                                config = config,
                                language = request.language,
                                referenceCssWidth = ExportMetrics.CSS_WIDTH.toDouble(),
                            )
                            currentCoroutineContext().ensureActive()
                            planSnappedSlices(
                                contentHeightPx = neededPx,
                                config = config,
                                occupiedCss = layoutForVerify.occupied,
                                scale = scale,
                            )
                        } else {
                            planSnappedSlices(neededPx, config, layoutForVerify.occupied, scale)
                        }
                    }
                    if (candidate == null || candidate.slices.isEmpty()) {
                        val msg = if (customSelection != null) "所选范围过长，超出导出上限，请缩小范围" else "邮件过长，超出导出上限"
                        if (id == runSeq && !released) state = ExportState.Failed(msg)
                        return@launch
                    }
                    plan = candidate
                    if (!isSlicePlanSeamless(plan, config)) {
                        throw ExportRenderException("导出分片计算异常，请重试")
                    }
                    val maxSliceBottom = plan.slices.maxOf { it.contentYPx.toLong() + it.contentHeightPx.toLong() }.toInt()
                    if (r.backingHeightPx() < maxSliceBottom) {
                        if (pass >= 3) throw ExportRenderException("排版高度持续变化，请稍后重试")
                        r.resizeBackingExact(maxSliceBottom)
                        layout = renderAndMeasure(r, htmlDoc, contentWidthPx, isCustom = customSelection != null, alreadySized = true)
                        continue
                    }
                    break
                }

                currentCoroutineContext().ensureActive()
                if (id != runSeq || released) throw CancellationException("导出已取消")
                state = ExportState.Working("正在生成图片", 0f)

                // 等先前清理任务结束（清理仅针对旧文件名，本任务文件名含唯一 runId，不会互相覆盖）。
                cleanupJob?.join()
                currentCoroutineContext().ensureActive()
                if (id != runSeq || released) throw CancellationException("导出已取消")

                val stamp = exportRunStamp(System.currentTimeMillis(), (id shl 16) xor EXPORT_INSTANCE_SALT.getAndIncrement())
                val names = exportFileNames(stamp, plan.slices.size)
                val logo = if (config.showLogo) {
                    runCatching { activity.getDrawable(R.drawable.shixin_logo) }.getOrNull()
                } else null

                val files = BitmapComposer.compose(r, plan, config, logo, storage.exportsDir(), names) { p ->
                    if (id == runSeq && !released) {
                        state = ExportState.Working("正在生成图片", p.coerceIn(0f, 1f))
                    }
                }
                producedFiles = files
                synchronized(ownedLock) { ownedFiles.addAll(files.map { it.absolutePath }) }

                currentCoroutineContext().ensureActive()
                if (id != runSeq || released) throw CancellationException("导出已取消")
                succeeded = true
                val warnings = ArrayList<String>()
                if (layout.missingImages > 0) warnings += "${layout.missingImages} 张图片未能加载"
                if (layout.pendingImages > 0) warnings += "部分图片未加载完成"
                layout.warning?.let { w -> if (w != prepared.warning) warnings += w }
                state = ExportState.Done(files, config, warnings.distinct().joinToString("；").takeIf { it.isNotBlank() })
            } catch (ce: CancellationException) {
                withContext(NonCancellable) { deleteQuietly(producedFiles) }
                if (id == runSeq && !released && state !is ExportState.Cancelled) {
                    state = ExportState.Cancelled
                }
                throw ce
            } catch (oom: OutOfMemoryError) {
                withContext(NonCancellable) { deleteQuietly(producedFiles) }
                if (id == runSeq && !released) state = ExportState.Failed("图片生成失败，可能内存不足")
            } catch (e: ExportRenderException) {
                withContext(NonCancellable) { deleteQuietly(producedFiles) }
                if (id == runSeq && !released) {
                    state = ExportState.Failed(e.message?.takeIf { it.isNotBlank() } ?: "邮件排版失败，请重试")
                }
            } catch (e: IOException) {
                withContext(NonCancellable) { deleteQuietly(producedFiles) }
                if (id == runSeq && !released) {
                    state = ExportState.Failed("图片生成失败，请检查存储空间后重试")
                }
            } catch (e: Exception) {
                withContext(NonCancellable) { deleteQuietly(producedFiles) }
                if (id == runSeq && !released) state = ExportState.Failed("图片生成失败，请重试")
            } finally {
                runCatching { localRenderer?.destroy() }
                if (renderer === localRenderer) renderer = null
                if (!succeeded) withContext(NonCancellable) { deleteQuietly(producedFiles) }
            }
        }
    }

    fun cancel() {
        if (released) return
        cancelRunning()
        state = ExportState.Cancelled
    }

    fun retry() {
        if (released) return
        val req = lastRequest ?: return
        start(req)
    }

    fun regenerate(config: ExportConfig) {
        if (released) return
        val req = lastRequest ?: return
        val selection = config.selection ?: if (config.scope == ExportScope.CUSTOM) req.config.selection else null
        val effective = if (config.scope == ExportScope.CUSTOM) {
            if (selection == null) {
                if (!released) state = ExportState.Failed("尚未选择导出范围，请重新选择范围")
                return
            }
            // 模式或语言变更时，原 selection 的指纹/段号必须重新经 prepareRange 获取，绝不带旧选区硬跑。
            if (config.content != req.config.content) {
                state = ExportState.Failed("导出内容模式已改变，请重新选择范围")
                return
            }
            config.copy(selection = selection)
        } else config.copy(selection = null)
        start(req.copy(config = effective))
    }

    suspend fun saveToGallery(): List<Uri> {
        val current = state
        if (current !is ExportState.Done) throw IOException("没有可保存的图片")
        val files = current.files.filter { it.isFile && it.length() > 0L }
        if (files.isEmpty()) throw IOException("导出图片已失效，请重新生成")
        return withContext(Dispatchers.IO) { storage.saveToGallery(files) }
    }

    fun share() {
        if (released) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            kotlinx.coroutines.runBlocking {
                withContext(Dispatchers.Main.immediate) { doShare() }
            }
            return
        }
        doShare()
    }

    private fun doShare() {
        val current = state
        if (current !is ExportState.Done) return
        val files = current.files.filter { it.isFile && it.length() > 0L }
        if (files.isEmpty()) throw IOException("导出图片已失效，请重新生成")
        val uris = storage.shareUris(files)
        ExportShareManager.share(activity, uris)
    }

    fun reset() {
        if (released) return
        val previous = (state as? ExportState.Done)?.files.orEmpty()
        // 仅保留仍确认的自定义选区（lastRequest 携带的 CUSTOM selection 及其指纹对应的冻结快照）；
        // 其余草稿/旧模式残留的大 HTML 快照与非自定义 lastRequest 立即释放，避免重置后仍占内存。
        val req = lastRequest
        val activeSelection = req?.config
            ?.takeIf { it.scope == ExportScope.CUSTOM }
            ?.selection
            ?.takeIf { sel ->
                sel.start.isFinite() && sel.end.isFinite() && sel.end > sel.start &&
                    (sel.content == null || sel.content == req.config.content) &&
                    (sel.language.isNullOrBlank() || bilingualLanguageMatches(sel.language, req.language))
            }
        if (activeSelection == null) {
            lastRequest = null
        }
        synchronized(ownedLock) {
            val keepFp = activeSelection?.fingerprint?.takeIf { it.isNotBlank() }
            val it = frozenDocs.entries.iterator()
            while (it.hasNext()) {
                if (it.next().key != keepFp) it.remove()
            }
        }
        cancelRunning()
        state = ExportState.Idle
        // 只清理 reset 前已完成且不再展示的 Done 文件；在写/在用的其它文件不动，由所属任务或 release 负责清理。
        scheduleDelete(previous)
    }

    fun release() {
        if (released) return
        released = true
        runSeq++
        val activeJob = job
        job?.cancel()
        job = null
        val r = renderer
        renderer = null
        runCatching { r?.destroy() }
        lastRequest = null
        state = ExportState.Idle
        val pendingCleanup = cleanupJob
        cleanupJob = null
        synchronized(ownedLock) { frozenDocs.clear() }
        scope.cancel()
        CoroutineScope(Dispatchers.IO).launch {
            // 先等旧任务自身 NonCancellable 清理结束，再收集剩余 ownedFiles，避免漏删刚写出的文件或误删在写文件。
            activeJob?.join()
            pendingCleanup?.join()
            val toDelete: List<File> = synchronized(ownedLock) {
                val list = ownedFiles.map { File(it) }
                ownedFiles.clear()
                list
            }
            storage.deleteOwnedFiles(toDelete)
        }
    }

    private fun scheduleDelete(files: List<File>) {
        val prev = cleanupJob
        cleanupJob = cleanupScope.launch {
            prev?.join()
            withContext(NonCancellable) {
                if (files.isNotEmpty()) storage.deleteOwnedFiles(files)
            }
        }
    }

    private fun cancelRunning() {
        runSeq++
        val oldJob = job
        job = null
        oldJob?.cancel()
        val oldRenderer = renderer
        renderer = null
        oldRenderer?.destroy()
    }

    /** 构建翻译数据（只读复用 request.translation 快照，绝不发起翻译请求）。 */
    private suspend fun buildTranslationSnapshot(request: ExportRequest, baseContent: String?): ExportTranslationContent? {
        if (request.translation == null) return null
        val mail = request.mail
        return withContext(Dispatchers.Default) {
            currentCoroutineContext().ensureActive()
            try {
                buildExportTranslation(
                    request.translation, baseContent, mail.body, mail.title, request.language
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                throw ExportRenderException("无法准备邮件内容：译文处理失败")
            }
        }
    }

    private suspend fun prepareBuiltHtml(request: ExportRequest, config: ExportConfig): ExportBuiltHtml {
        val baseContent = withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            prepareBaseContent(request)
        }
        currentCoroutineContext().ensureActive()
        val translated = buildTranslationSnapshot(request, baseContent)
        return withContext(Dispatchers.Default) {
            currentCoroutineContext().ensureActive()
            try {
                buildExportHtmlWithWarning(config, request.header, baseContent, request.mail.body, translated)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: ExportRenderException) {
                throw e
            } catch (e: Exception) {
                throw ExportRenderException("邮件排版失败，请重试")
            }
        }
    }

    /** 导出时确定冻结源文档（CUSTOM 优先使用 prepareRange 冻结快照；若无则现场冻结 FULL 快照，仍严格校验）。 */
    private suspend fun prepareFrozenDocument(
        request: ExportRequest,
        config: ExportConfig,
        scope: ExportScope,
    ): ExportRangeDocument {
        if (scope != ExportScope.CUSTOM) {
            val built = prepareBuiltHtml(request, config)
            return withContext(Dispatchers.Default) {
                val fp = exportComputeDocumentFingerprint(built.html, built.content, request.language)
                ExportRangeDocument(
                    html = exportStampHtml(built.html, fp, built.content, request.language),
                    warning = built.warning,
                    content = built.content,
                    scope = scope,
                    language = request.language,
                    fingerprint = fp,
                )
            }
        }
        val sel = config.selection ?: throw ExportRenderException("尚未选择导出范围，请先选择范围")
        return withContext(Dispatchers.Default) {
            currentCoroutineContext().ensureActive()
            // CUSTOM：与 prepareRange 一致用 scope=FULL 生成原始未 stamp HTML 计算指纹比对；
            // 交给离屏装载的 HTML 使用同一个 stamp helper，保证 data-sx-content 一致。
            val fullBuilt = prepareBuiltHtml(request, config.copy(scope = ExportScope.FULL, selection = null))
            if (fullBuilt.warning != null) throw ExportRenderException(fullBuilt.warning)
            currentCoroutineContext().ensureActive()
            val rawFullHtml = fullBuilt.html
            val fullFp = exportComputeDocumentFingerprint(rawFullHtml, config.content, request.language)
            if (sel.fingerprint != fullFp) {
                throw ExportRenderException("邮件或译文已变化，请重新选择导出范围")
            }
            val cached = synchronized(ownedLock) { frozenDocs[fullFp] }
            if (cached != null) {
                val expectedStamped = exportStampHtml(rawFullHtml, fullFp, config.content, request.language)
                if (cached.html != expectedStamped) {
                    throw ExportRenderException("邮件排版快照不一致，请重新选择导出范围")
                }
            }
            ExportRangeDocument(
                html = exportStampHtml(rawFullHtml, fullFp, config.content, request.language),
                warning = null,
                content = config.content,
                scope = ExportScope.FULL,
                language = request.language,
                fingerprint = fullFp,
            )
        }
    }

    /**
     * 离屏装载目标文档并测量（CUSTOM 装载的是按 body top 平移后的独立窗口文档，不再额外测量未平移完整文档）；
     * 随后由 verifyCustomRangeLayout 将窗口内局部坐标与冻结预览 expectedOccupied（减去 selection.start）逐项比对。
     */
    private suspend fun renderAndMeasure(
        r: ExportWebViewRenderer,
        document: ExportRangeDocument,
        contentWidthPx: Int,
        isCustom: Boolean,
        alreadySized: Boolean = false,
    ): ExportRangeLayout {
        try {
            if (!alreadySized) {
                // 提前提供足够初始高度并锁定，避免后续反复扩高触发 vh 重排。
                val estimatedCssHeight = (document.expectedWindowHeight ?: 1000.0).coerceAtLeast(1.0)
                val initialHeightPx = (estimatedCssHeight * contentWidthPx / ExportMetrics.CSS_WIDTH.toDouble() + 8.0)
                    .toInt().coerceIn(400, 1_600_000)
                r.load(document.html, contentWidthPx, initialHeightPx, lockInitialHeight = isCustom)
            } else {
                r.awaitLayoutFrames(2)
            }
            val layout = withTimeoutOrNull(20_000L) { r.measure(document) }
                ?: throw ExportRenderException("邮件排版测量超时，请重试")
            return layout
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: ExportRenderException) {
            throw e
        } catch (e: Exception) {
            throw ExportRenderException("邮件排版失败，请重试")
        }
    }

    private suspend fun prepareBaseContent(request: ExportRequest): String? {
        val html = request.mail.html
        if (html.isNullOrBlank()) return null
        val plainFallback = request.mail.body?.takeIf { it.isNotBlank() }
        val oldLayout = needsMailLayout(html)
        if (oldLayout && !hasRenderableMailHtml(html)) {
            // 不可安全渲染的 style-only/复杂 HTML 不能直出成空白卡片；有纯文本则交给 exportOriginalBody 渲染纯文本。
            if (plainFallback != null) return null
            throw ExportRenderException("邮件正文无法显示，请重新下载正文后重试")
        }
        val key = renderCacheKey(html, request.remoteImages)
        val memHit = RenderMemoryCache.shared.get(request.owner, key)
        if (memHit != null) {
            return pickBodyContent(memHit.content, html, plainFallback)
        }
        val v = vault ?: LocalVault.get(activity).also { vault = it }
        val diskHit = runCatching { v.read(request.owner, LocalVault.RENDER, key) }.getOrNull()
            ?.let { runCatching { decodeRender(it) }.getOrNull() }
        if (diskHit != null) {
            RenderMemoryCache.shared.put(request.owner, key, diskHit)
            return pickBodyContent(diskHit.content, html, plainFallback)
        }
        val fresh = try {
            pictures(html, request.remoteImages)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (oldLayout) return pickBodyContent(html, html, plainFallback)
            throw ExportRenderException("无法准备邮件内容：${e.message?.takeIf { it.length <= 60 } ?: "请稍后重试"}")
        }
        RenderMemoryCache.shared.put(request.owner, key, fresh)
        if (fresh.content.length <= 3_500_000) {
            runCatching {
                val encoded = encodeRender(fresh)
                if (encoded.toByteArray(Charsets.UTF_8).size < 3_800_000) {
                    v.write(request.owner, LocalVault.RENDER, key, encoded, 4_000_000)
                    runCatching { v.trimKind(request.owner, LocalVault.RENDER, 32, 32_000_000L) }
                }
            }
        }
        return pickBodyContent(fresh.content, html, plainFallback)
    }

    private fun pickBodyContent(rendered: String, rawHtml: String, plainFallback: String?): String? {
        return when {
            hasRenderableMailHtml(rendered) -> rendered
            plainFallback != null -> null
            rendered.isNotBlank() -> rendered
            hasRenderableMailHtml(rawHtml) -> rawHtml
            else -> null
        }
    }

    private suspend fun deleteQuietly(files: List<File>) {
        if (files.isEmpty()) return
        withContext(NonCancellable + Dispatchers.IO) {
            storage.deleteOwnedFiles(files)
        }
    }

    private companion object {
        val EXPORT_INSTANCE_SALT = AtomicLong(System.nanoTime())
    }
}
