package app.shixin.mail

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

/** In-memory retry token: never persisted, holds no credentials, isolated by reader state key. */
internal data class AiReaderResume(
    val revision: Long,
    val summaryGeneration: Long,
    val progress: TranslationProgress,
)

/** Display state hoisted so the reader header/body can show AI translations in place. */
internal class AiReaderState {
    var plan by mutableStateOf<TextPlan?>(null)
    var values by mutableStateOf<List<String>>(emptyList())
    var completed by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var completedBatches by mutableIntStateOf(0)
    var totalBatches by mutableIntStateOf(0)
    var signature by mutableStateOf("")
    var running by mutableStateOf(false)
    var complete by mutableStateOf(false)
    var freshSuccess by mutableStateOf(false)
    var localError by mutableStateOf("")
    var requested by mutableStateOf(true)
    var attempt by mutableIntStateOf(0)
    var skipped by mutableStateOf(false)
    var onCancel: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onOriginal: (() -> Unit)? = null
    var resume: AiReaderResume? = null
    var manualRetry: Boolean = false
}

private data class AiLoadedTranslationConfig(
    val engine: Engine,
    val stylePrompt: String,
    val revision: Long,
    val summaryGeneration: Long,
    val resume: TranslationProgress?,
)

@Composable internal fun AiReaderTranslation(
    vault: LocalVault, acc: Account, mail: Letter,
    active: Boolean, onOriginal: () -> Unit, state: AiReaderState, language: String
) {
    key(acc.owner, mail.identity, mail.messageId, mail.title, mail.body, mail.html, language) {
        AiTranslationContent(vault, acc, mail, active, onOriginal, state, language)
    }
}

private fun aiTranslationErrorText(e: Throwable): String = when (e) {
    is AiMissingTranslations -> "模型未返回完整译文，请重试"
    is TranslationHttp -> "服务返回 HTTP ${e.status}，请检查地址、模型、Key 和额度"
    is java.net.ConnectException -> "连接失败，请检查网络或服务地址"
    is java.net.SocketTimeoutException -> "连接超时，请检查网络"
    is java.net.UnknownHostException -> "无法解析服务地址"
    is org.json.JSONException -> "服务返回格式不兼容，无法解析译文"
    is IllegalArgumentException -> "翻译失败，请检查翻译设置"
    is IllegalStateException -> "翻译失败，请重试"
    else -> "翻译失败，可能是网络、文本过长、占位符变化或模型未返回预期格式。"
}

private fun isPartialTranslation(progress: TranslationProgress): Boolean =
    !progress.done &&
        progress.completedNodes.isNotEmpty() &&
        progress.completed in 1 until progress.total

/** Shows a fixed, safe reason while distinguishing missing model replies. */
private fun aiPartialFailureText(cause: Throwable): String {
    val reason = when (cause) {
        is AiMissingTranslations -> "模型未返回完整译文，请重试"
        is TranslationHttp -> "服务返回 HTTP ${cause.status}"
        is java.net.ConnectException -> "连接失败，请检查网络或服务地址"
        is java.net.SocketTimeoutException -> "连接超时，请检查网络"
        is java.net.UnknownHostException -> "无法解析服务地址"
        is org.json.JSONException -> "服务返回格式不兼容"
        is IllegalArgumentException, is IllegalStateException -> "翻译失败，请重试"
        else -> "请求未完成，请稍后重试"
    }
    return "部分内容翻译失败，未翻译部分已保留原文（$reason）"
}

@Composable private fun AiTranslationContent(
    vault: LocalVault, acc: Account, mail: Letter,
    active: Boolean, onOriginal: () -> Unit, state: AiReaderState, language: String
) {
    val context = LocalContext.current
    val generation = remember { GoogleRequestGeneration() }
    val latestOriginal by rememberUpdatedState(onOriginal)
    fun clearTranslation() {
        generation.invalidate()
        state.resume = null
        state.manualRetry = false
        state.requested = false
        state.plan = null
        state.values = emptyList()
        state.completed = 0
        state.total = 0
        state.completedBatches = 0
        state.totalBatches = 0
        state.signature = ""
        state.complete = false
        state.skipped = false
        state.running = false
        state.freshSuccess = false
        state.localError = ""
    }
    SideEffect {
        state.onCancel = { clearTranslation() }
        state.onRetry = {
            state.manualRetry = true
            state.requested = true
            state.attempt++
        }
        state.onOriginal = { clearTranslation(); latestOriginal() }
    }
    DisposableEffect(Unit) {
        onDispose {
            // Leaving the AI branch (cancel/view original/page turn/route exit) releases the
            // shared state; normal recomposition or progress updates keep this content composed.
            generation.invalidate()
            state.resume = null
            state.manualRetry = false
            state.plan = null
            state.values = emptyList()
            state.completed = 0
            state.total = 0
            state.completedBatches = 0
            state.totalBatches = 0
            state.signature = ""
            state.running = false
            state.complete = false
            state.freshSuccess = false
            state.localError = ""
            state.requested = true
            state.attempt = 0
            state.skipped = false
            state.onCancel = null
            state.onRetry = null
            state.onOriginal = null
        }
    }
    LaunchedEffect(active, state.requested, state.attempt, language) {
        if (!active || !state.requested) {
            state.resume = null
            state.manualRetry = false
            return@LaunchedEffect
        }
        val manualRetry = state.manualRetry
        state.manualRetry = false
        val retryCandidate = if (manualRetry) state.resume else null
        state.resume = null
        val gen = generation.start()
        state.running = true
        state.localError = ""
        state.skipped = false
        state.complete = false
        state.freshSuccess = false
        var sawStreamingProgress = false
        var toastMessage: String? = null
        var activeConfig: AiLoadedTranslationConfig? = null
        try {
            val source = mail.body.orEmpty()
            val html = mail.html
            val sample = source.takeIf { it.isNotBlank() }
                ?: html.orEmpty().replace(Regex("<[^>]*>"), " ")
            val detected = withContext(Dispatchers.Default) { detectLanguage(sample) }
            if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
            if (detected == language) {
                withContext(Dispatchers.Main.immediate) {
                    if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
                    state.plan = null
                    state.values = emptyList()
                    state.completed = 0
                    state.total = 0
                    state.completedBatches = 0
                    state.totalBatches = 0
                    state.complete = false
                    state.skipped = true
                }
                return@LaunchedEffect
            }
            val loaded = withContext(Dispatchers.IO) {
                vault.configurationMemory.locked {
                    val selection = loadCurrentSelection(vault)
                    if (selection == null) null
                    else {
                        val engine = selection.first.withModel(selection.second)
                        val stylePrompt = loadStylePrompt(vault)
                        val revision = vault.configurationMemory.revision
                        val summaryGeneration = aiSummaryGeneration()
                        val resume = retryCandidate?.takeIf { saved ->
                            saved.revision == revision && saved.summaryGeneration == summaryGeneration
                        }?.progress
                        AiLoadedTranslationConfig(
                            engine, stylePrompt, revision, summaryGeneration, resume
                        )
                    }
                }
            }
            if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
            if (loaded == null) {
                state.resume = null
                state.localError = "在「设置 → AI 服务」中添加自己的 AI 服务。"
                return@LaunchedEffect
            }
            activeConfig = loaded
            val engine = loaded.engine
            val stylePrompt = loaded.stylePrompt
            val mainContext = currentCoroutineContext()
            withContext(Dispatchers.IO) {
                translate(
                    vault, acc.owner, engine, language, source, html, false, stylePrompt,
                    verifyConfiguration = {
                        check(vault.configurationMemory.revision == loaded.revision &&
                            aiSummaryGeneration() == loaded.summaryGeneration) {
                            "AI 服务配置已变化，请重新翻译"
                        }
                    },
                    resume = loaded.resume
                ) { progress ->
                    if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
                    mainContext.ensureActive()
                    if (!progress.done) sawStreamingProgress = true
                    withContext(Dispatchers.Main.immediate) {
                        if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
                        state.plan = progress.plan
                        state.values = progress.values
                        state.completed = progress.completed
                        state.total = progress.total
                        state.completedBatches = progress.completedBatches
                        state.totalBatches = progress.totalBatches
                        state.signature = progress.signature
                        if (progress.done) state.complete = true
                    }
                }
            }
            if (generation.isCurrent(gen)) {
                state.complete = true
                state.freshSuccess = sawStreamingProgress
                state.resume = null
            }
        } catch (e: CancellationException) {
            if (generation.isCurrent(gen)) {
                state.resume = null
                state.manualRetry = false
            }
            throw e
        } catch (e: AiTranslationFailure) {
            if (generation.isCurrent(gen) && isActive) {
                val progress = e.progress
                state.plan = progress.plan
                state.values = progress.values
                state.completed = progress.completed
                state.total = progress.total
                state.completedBatches = progress.completedBatches
                state.totalBatches = progress.totalBatches
                state.signature = progress.signature
                state.complete = false
                val partial = isPartialTranslation(progress)
                val cause = e.cause ?: e
                state.localError = if (partial) aiPartialFailureText(cause) else aiTranslationErrorText(cause)
                val config = activeConfig
                state.resume = if (partial && config != null &&
                    config.revision == vault.configurationMemory.revision &&
                    config.summaryGeneration == aiSummaryGeneration()) {
                    AiReaderResume(
                        revision = config.revision,
                        summaryGeneration = config.summaryGeneration,
                        progress = progress
                    )
                } else null
                toastMessage = state.localError
            }
        } catch (e: TranslationHttp) {
            if (generation.isCurrent(gen) && isActive) {
                state.resume = null
                state.localError = aiTranslationErrorText(e)
                toastMessage = state.localError
            }
        } catch (e: Exception) {
            if (generation.isCurrent(gen) && isActive) {
                state.resume = null
                state.localError = aiTranslationErrorText(e)
                toastMessage = state.localError
            }
        } finally {
            if (generation.isCurrent(gen)) state.running = false
        }
        if (toastMessage != null && generation.isCurrent(gen)) {
            Toast.makeText(context, toastMessage, Toast.LENGTH_LONG).show()
        }
    }
}
