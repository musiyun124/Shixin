package app.shixin.mail

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.itos.coui.icon.Icon
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.*

private fun statusIcon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    pathData = PathParser().parsePathString(path).toNodes(),
    stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
).build()

private val googleCheckIcon by lazy {
    statusIcon("GoogleCheck", "M12 2A10 10 0 1 1 12 22A10 10 0 1 1 12 2Z M7.4 12.2L10.5 15.3L16.6 9.2")
}
private val googleErrorIcon by lazy {
    statusIcon("GoogleError", "M12 2A10 10 0 1 1 12 22A10 10 0 1 1 12 2Z M12 7.2V13 M12 16.3V16.6")
}
private val googlePauseIcon by lazy {
    statusIcon("GooglePause", "M12 2A10 10 0 1 1 12 22A10 10 0 1 1 12 2Z M9.5 8.5V15.5 M14.5 8.5V15.5")
}

internal const val READER_TRANSLATION_ENGINE_KEY = "reader_translation_engine"
internal const val GOOGLE_TRANSLATION_CONSENT_KEY = "google_" + "online_translation_" + "consent_v1"
internal fun readReaderTranslationEngine(vault: LocalVault): String =
    vault.read("app", LocalVault.SETTINGS, READER_TRANSLATION_ENGINE_KEY)?.takeIf { it == "ai" } ?: "google"

/** Display state hoisted so the reader header/body can show Google translations in place. */
internal class GoogleReaderState {
    var plan by mutableStateOf<GooglePlan?>(null)
    var result by mutableStateOf<GoogleResult?>(null)
    var running by mutableStateOf(false)
    var freshSuccess by mutableStateOf(false)
    var localError by mutableStateOf("")
    var consent by mutableStateOf<Boolean?>(null)
    var requested by mutableStateOf(true)
    var attempt by mutableIntStateOf(0)
    var onCancel: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onOriginal: (() -> Unit)? = null
}

/** Only a user-opened, settled reader page may enter the request effect. */
@Composable internal fun GoogleReaderTranslation(
    vault: LocalVault, cache: Cache, account: Account, mail: Letter,
    active: Boolean, onOriginal: () -> Unit, state: GoogleReaderState,
    languageCode: String
) {
    // Full source identity, not a pager index: no state can migrate to another message or language.
    key(account.owner, mail.identity, mail.messageId, mail.title, mail.body, mail.html, languageCode) {
        GoogleTranslationContent(vault, cache, account, mail, active, onOriginal, state, languageCode)
    }
}

/** Compact single-row status bar above the reader body; only one phase is shown at a time. */
@Composable internal fun GoogleTranslationStatusBar(state: GoogleReaderState, active: Boolean) {
    if (!active) return
    GoogleTranslationStatusBar(
        googleStatusModel(state.running, state.result, state.localError, state.requested, state.consent)
    ) { phase ->
        when (phase) {
            GoogleStatusPhase.TRANSLATING -> state.onCancel?.invoke()
            GoogleStatusPhase.COMPLETE -> Unit
            GoogleStatusPhase.SKIPPED -> state.onOriginal?.invoke()
            GoogleStatusPhase.FAILED, GoogleStatusPhase.PAUSED -> state.onRetry?.invoke()
        }
    }
}

@Composable internal fun GoogleTranslationStatusBar(model: GoogleStatusModel, onAction: (GoogleStatusPhase) -> Unit) {
    val dark = CouiTheme.isDark
    val bg: Color
    val fg: Color
    val actionColor: Color
    when (model.phase) {
        GoogleStatusPhase.TRANSLATING -> {
            bg = if (dark) Color(0xFF1E3348) else Color(0xFFE8F2FC)
            fg = if (dark) Color(0xFFCFE3FA) else Color(0xFF1B4F8A)
            actionColor = if (dark) Color(0xFFFF8A80) else Color(0xFFC62828)
        }
        GoogleStatusPhase.COMPLETE -> {
            bg = if (dark) Color(0xFF1D3A2A) else Color(0xFFE8F5EC)
            fg = if (dark) Color(0xFFBFE6CB) else Color(0xFF1E6B3A)
            actionColor = if (dark) Color(0xFF9AD3B0) else Color(0xFF2E7D4F)
        }
        GoogleStatusPhase.FAILED -> {
            bg = if (dark) Color(0xFF442222) else Color(0xFFFDECEA)
            fg = if (dark) Color(0xFFFFC2BC) else Color(0xFFB3261E)
            actionColor = if (dark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
        }
        GoogleStatusPhase.PAUSED, GoogleStatusPhase.SKIPPED -> {
            bg = if (dark) Color(0xFF33363A) else Color(0xFFF1F3F4)
            fg = if (dark) Color(0xFFDADCE0) else Color(0xFF5F6368)
            actionColor = if (dark) Color(0xFF8AB4F8) else Color(0xFF1A73E8)
        }
    }
    Row(
        Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(12.dp)).background(bg)
            .padding(start = 12.dp, end = if (model.action.isNotEmpty()) 4.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (model.phase) {
                GoogleStatusPhase.TRANSLATING -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp), color = fg,
                    strokeWidth = 2.dp, trackColor = Color.Transparent
                )
                GoogleStatusPhase.COMPLETE -> Icon(
                    Modifier.size(16.dp), googleCheckIcon, contentDescription = null, tint = fg
                )
                GoogleStatusPhase.FAILED -> Icon(
                    Modifier.size(16.dp), googleErrorIcon, contentDescription = null, tint = fg
                )
                GoogleStatusPhase.PAUSED, GoogleStatusPhase.SKIPPED -> Icon(
                    Modifier.size(16.dp), googlePauseIcon, contentDescription = null, tint = fg
                )
            }
            T(model.label, 13, true, fg, lines = 1)
            if (model.progress.isNotEmpty()) {
                T(model.progress, 12, false, fg.copy(alpha = 0.75f), Modifier.weight(1f, fill = false), lines = 1)
            }
        }
        if (model.action.isNotEmpty()) {
            Box(
                Modifier.height(40.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = model.actionEnabled) { onAction(model.phase) }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                T(
                    model.action, 13, true,
                    if (model.actionEnabled) actionColor else actionColor.copy(alpha = 0.4f),
                    lines = 1
                )
            }
        }
    }
}

@Composable private fun GoogleTranslationContent(
    vault: LocalVault, cache: Cache, account: Account, mail: Letter,
    active: Boolean, onOriginal: () -> Unit, state: GoogleReaderState, languageCode: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val generation = remember { GoogleRequestGeneration() }
    val latestOriginal by rememberUpdatedState(onOriginal)
    fun clearTranslation() {
        generation.invalidate()
        state.requested = false
        state.plan = null
        state.result = null
        state.running = false
        state.freshSuccess = false
        state.localError = ""
    }
    SideEffect {
        state.onCancel = { clearTranslation() }
        state.onRetry = {
            if (state.consent != null) {
                state.requested = true
                state.attempt++
            }
        }
        state.onOriginal = { clearTranslation(); latestOriginal() }
    }
    DisposableEffect(Unit) {
        onDispose {
            // Leaving the Google branch (cancel/view original/page turn/route exit) releases the
            // shared state; normal recomposition or chunk updates keep this content composed.
            generation.invalidate()
            state.plan = null
            state.result = null
            state.running = false
            state.freshSuccess = false
            state.localError = ""
            state.consent = null
            state.requested = true
            state.attempt = 0
            state.onCancel = null
            state.onRetry = null
            state.onOriginal = null
        }
    }
    LaunchedEffect(vault) {
        state.consent = withContext(Dispatchers.IO) {
            runCatching { vault.read("app", LocalVault.SETTINGS, GOOGLE_TRANSLATION_CONSENT_KEY) == "agreed" }.getOrDefault(false)
        }
    }
    LaunchedEffect(active, state.requested, state.consent, state.attempt, languageCode) {
        if (!active || !state.requested || state.consent != true) return@LaunchedEffect
        val gen = generation.start()
        state.running = true
        state.freshSuccess = false
        state.localError = ""
        var toastMessage: String? = null
        try {
            val existing = state.result
            var initialComplete = false
            val outcome = withContext(Dispatchers.IO) {
                val cacheGeneration = synchronized(GoogleCacheLock) { GoogleCacheLock.generation }
                val plan = googleTextPlan(mail.title, mail.body.orEmpty(), mail.html, languageCode)
                if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
                withContext(Dispatchers.Main.immediate) {
                    if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
                    state.plan = plan
                }
                ensureActive()
                val ref = googleCacheRef(account.owner, mail, languageCode)
                val previous = existing ?: runCatching {
                    decodeGoogleResult(plan, vault.read(account.owner, LocalVault.TRANSLATION, ref))
                }.getOrNull()
                initialComplete = previous?.complete == true
                val context = currentCoroutineContext()
                googleTranslate(plan, previous, onProgress = { progress ->
                    if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
                    context.ensureActive()
                    withContext(Dispatchers.Main.immediate) {
                        if (!generation.isCurrent(gen)) throw CancellationException("stale translation")
                        state.result = progress
                    }
                    if (progress.completed > 0) {
                        // Called synchronously on IO after each completed chunk. The cache layer
                        // must validate the account/message still exists before committing.
                        val ok = runCatching {
                            vault.writeGoogleTranslation(account, mail, cache, ref, progress.encode(), cacheGeneration, languageCode)
                        }.getOrDefault(false)
                        if (!ok) android.util.Log.w("GoogleGTX", "cache write skipped for chunk")
                    }
                })
            }
            if (generation.isCurrent(gen)) {
                state.result = outcome
                state.freshSuccess = !initialComplete && outcome.complete && outcome.total > 0 && outcome.failure == null
                if (outcome.failure == GoogleFailure.MALFORMED) {
                    android.util.Log.w("GoogleGTX", "malformed response, total chunks=" + outcome.total)
                }
                if (outcome.failure != null) toastMessage = outcome.failure.message
            }
        } catch (e: CancellationException) { throw e }
        catch (e: GoogleUnsafeHtmlException) {
            if (generation.isCurrent(gen)) {
                state.localError = e.message.orEmpty()
                toastMessage = state.localError
            }
        }
        catch (e: GoogleTranslationException) {
            if (generation.isCurrent(gen)) {
                state.localError = e.failure.message
                toastMessage = state.localError
            }
        }
        catch (_: Exception) {
            if (generation.isCurrent(gen)) {
                state.localError = "无法准备或保存译文，请检查本机存储后重试"
                toastMessage = state.localError
            }
        }
        finally {
            // Never clear a successful result on cancellation/active jitter; only a newer
            // generation or an explicit user action (cancel/view original/leave) clears state.
            if (generation.isCurrent(gen)) state.running = false
        }
        if (toastMessage != null && generation.isCurrent(gen)) {
            Toast.makeText(context, toastMessage, Toast.LENGTH_LONG).show()
        }
    }
    if (active && state.requested && state.consent == false) {
        Confirm("Google 在线翻译",
            "在线翻译会将选中的邮件内容发送给 Google。请勿翻译不愿向第三方提供的敏感信息。",
            "同意并翻译", { clearTranslation(); latestOriginal() }) {
            state.consent = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { vault.write("app", LocalVault.SETTINGS, GOOGLE_TRANSLATION_CONSENT_KEY, "agreed") }
                    state.consent = true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { state.consent = false; state.requested = false; state.localError = "无法保存同意设置，请重试" }
            }
        }
    }
}
