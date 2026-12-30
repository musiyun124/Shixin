package app.shixin.mail

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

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
}

@Composable internal fun AiReaderTranslation(
    vault: LocalVault, acc: Account, mail: Letter,
    active: Boolean, onOriginal: () -> Unit, state: AiReaderState, language: String
) {
    key(acc.owner, mail.identity, mail.messageId, mail.title, mail.body, mail.html, language) {
        AiTranslationContent(vault, acc, mail, active, onOriginal, state, language)
    }
}

private fun aiTranslationErrorText(e: Throwable): String = when (e) {
    is TranslationHttp -> "服务返回 HTTP ${e.status}，请检查地址、模型、Key 和额度"
    is java.net.ConnectException -> "连接失败，请检查网络或服务地址"
    is java.net.SocketTimeoutException -> "连接超时，请检查网络"
    is org.json.JSONException -> "服务返回格式不兼容，无法解析译文"
    is IllegalArgumentException -> e.message?.takeIf { it.isNotBlank() } ?: "翻译失败，请检查翻译设置"
    else -> "翻译失败，可能是网络、文本过长、占位符变化或模型未返回预期格式。"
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
        if (!active || !state.requested) return@LaunchedEffect
        val gen = generation.start()
        state.running = true
        state.localError = ""
        state.skipped = false
        state.complete = false
        state.freshSuccess = false
        var sawStreamingProgress = false
        var toastMessage: String? = null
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
            val selection = withContext(Dispatchers.IO) { loadCurrentSelection(vault) }
            if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
            if (selection == null) {
                state.localError = "在「设置 → AI 服务」中添加自己的 AI 服务。"
                return@LaunchedEffect
            }
            val stylePrompt = withContext(Dispatchers.IO) { loadStylePrompt(vault) }
            val engine = selection.first.withModel(selection.second)
            val mainContext = currentCoroutineContext()
            withContext(Dispatchers.IO) {
                translate(vault, acc.owner, engine, language, source, html, false, stylePrompt) { progress ->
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
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiTranslationFailure) {
            if (generation.isCurrent(gen)) {
                val progress = e.progress
                state.plan = progress.plan
                state.values = progress.values
                state.completed = progress.completed
                state.total = progress.total
                state.completedBatches = progress.completedBatches
                state.totalBatches = progress.totalBatches
                state.signature = progress.signature
                state.complete = false
                state.localError = aiTranslationErrorText(e.cause ?: e)
                toastMessage = state.localError
            }
        } catch (e: TranslationHttp) {
            if (generation.isCurrent(gen)) {
                state.localError = aiTranslationErrorText(e)
                toastMessage = state.localError
            }
        } catch (e: Exception) {
            if (generation.isCurrent(gen)) {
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
