package app.shixin.mail

import android.app.Activity
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

internal sealed interface ExportState {
    data object Idle : ExportState
    data class Working(val step: String, val progress: Float?) : ExportState
    data class Done(val files: List<File>, val config: ExportConfig) : ExportState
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

    fun start(request: ExportRequest) {
        if (released) return
        lastRequest = request
        val previousFiles = (state as? ExportState.Done)?.files.orEmpty()
        cancelRunning()
        scheduleClear(previousFiles)
        val id = runSeq
        state = ExportState.Working("准备中", null)
        job = scope.launch {
            var localRenderer: ExportWebViewRenderer? = null
            var producedFiles: List<File> = emptyList()
            var succeeded = false
            try {
                currentCoroutineContext().ensureActive()
                state = ExportState.Working("准备内容", null)

                val mail = request.mail
                val config = request.config
                val baseContent = withContext(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    prepareBaseContent(request)
                }

                currentCoroutineContext().ensureActive()
                val translated = if (request.translation != null) {
                    withContext(Dispatchers.Default) {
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
                } else null

                val html = withContext(Dispatchers.Default) {
                    currentCoroutineContext().ensureActive()
                    try {
                        buildExportHtml(config, request.header, baseContent, mail.body, translated)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        throw ExportRenderException("邮件排版失败，请重试")
                    }
                }

                currentCoroutineContext().ensureActive()
                if (id != runSeq || released) throw CancellationException("导出已取消")
                state = ExportState.Working("正在排版", 0.05f)

                val outputWidthPx = ExportMetrics.outputWidth(config)
                val contentWidthPx = ExportMetrics.contentWidthPx(outputWidthPx)
                val r = ExportWebViewRenderer(activity)
                localRenderer = r
                renderer = r
                val heightPx = try {
                    r.load(html, contentWidthPx)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: ExportRenderException) {
                    throw e
                } catch (e: Exception) {
                    throw ExportRenderException("邮件排版失败，请重试")
                }

                val plan = planExport(heightPx, config)
                if (plan == null || plan.slices.isEmpty()) {
                    if (id == runSeq && !released) state = ExportState.Failed("邮件过长，超出导出上限")
                    return@launch
                }

                currentCoroutineContext().ensureActive()
                if (id != runSeq || released) throw CancellationException("导出已取消")
                state = ExportState.Working("正在生成图片", 0f)

                // 等待先前的缓存清理任务完成，避免误删本次正在写入的图片。
                cleanupJob?.join()

                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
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

                currentCoroutineContext().ensureActive()
                if (id != runSeq || released) throw CancellationException("导出已取消")
                succeeded = true
                state = ExportState.Done(files, config)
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
        start(req.copy(config = config))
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
        cancelRunning()
        state = ExportState.Idle
        scheduleClear(emptyList())
    }

    fun release() {
        if (released) return
        released = true
        runSeq++
        job?.cancel()
        job = null
        val r = renderer
        renderer = null
        r?.destroy()
        state = ExportState.Idle
        // 独立 IO 协程保证 Manager 释放后仍能执行完最终缓存清理。
        val pendingCleanup = cleanupJob
        cleanupJob = null
        scope.cancel()
        CoroutineScope(Dispatchers.IO).launch {
            pendingCleanup?.join()
            storage.clearExports()
        }
    }

    private fun scheduleClear(files: List<File>) {
        val prev = cleanupJob
        cleanupJob = cleanupScope.launch {
            prev?.join()
            withContext(NonCancellable) {
                for (f in files) runCatching { f.delete() }
                if (files.isEmpty()) storage.clearExports()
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

    private suspend fun prepareBaseContent(request: ExportRequest): String? {
        val html = request.mail.html
        if (html.isNullOrBlank()) return null
        val plainFallback = request.mail.body?.takeIf { it.isNotBlank() }
        val oldLayout = needsMailLayout(html)
        // 旧缓存若本身没有可见 HTML 内容，直接回退纯文本，不触发图片重排或下载。
        if (oldLayout && !hasRenderableMailHtml(html)) {
            return null.takeIf { plainFallback != null } ?: html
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
            for (f in files) runCatching { f.delete() }
        }
    }
}
