package app.shixin.mail

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal const val READER_TRANSLATION_ENGINE_KEY = "reader_translation_engine"
internal const val GOOGLE_TRANSLATION_CONSENT_KEY = "google_" + "online_translation_" + "consent_v1"
internal fun readReaderTranslationEngine(vault: LocalVault): String =
    vault.read("app", LocalVault.SETTINGS, READER_TRANSLATION_ENGINE_KEY)?.takeIf { it == "ai" } ?: "google"

/** Only a user-opened, currently visible reader may enter the request effect. */
@Composable internal fun GoogleReaderTranslation(
    vault: LocalVault, cache: Cache, account: Account, mail: Letter, size: Int,
    active: Boolean, onOriginal: () -> Unit
) {
    // Full source identity, not a pager index: no state can migrate to another message.
    key(account.owner, mail.identity, mail.messageId, mail.title, mail.body, mail.html) {
        GoogleTranslationContent(vault, cache, account, mail, size, active, onOriginal)
    }
}

@Composable private fun GoogleTranslationContent(
    vault: LocalVault, cache: Cache, account: Account, mail: Letter, size: Int,
    active: Boolean, onOriginal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var consent by remember { mutableStateOf<Boolean?>(null) }
    var requested by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<GoogleResult?>(null) }
    var localError by remember { mutableStateOf("") }
    val latestOriginal by rememberUpdatedState(onOriginal)
    LaunchedEffect(vault) {
        consent = withContext(Dispatchers.IO) {
            runCatching { vault.read("app", LocalVault.SETTINGS, GOOGLE_TRANSLATION_CONSENT_KEY) == "agreed" }.getOrDefault(false)
        }
    }
    // A swipe or a covered/closing NavEntry cancels work and needs a fresh explicit resume.
    LaunchedEffect(active) { if (!active) requested = false }
    LaunchedEffect(active, requested, consent, attempt) {
        if (!active || !requested || consent != true) return@LaunchedEffect
        running = true
        localError = ""
        var toastMessage: String? = null
        try {
            val outcome = withContext(Dispatchers.IO) {
                val generation = synchronized(GoogleCacheLock) { GoogleCacheLock.generation }
                val plan = googleTextPlan(mail.title, mail.body.orEmpty(), mail.html)
                ensureActive()
                val ref = googleCacheRef(account.owner, mail)
                val previous = result ?: runCatching {
                    decodeGoogleResult(plan, vault.read(account.owner, LocalVault.TRANSLATION, ref))
                }.getOrNull()
                val context = currentCoroutineContext()
                val finished = googleTranslate(plan, previous, onProgress = { progress ->
                    context.ensureActive()
                    result = progress
                    if (progress.completed > 0) {
                        // Called synchronously on IO after each completed chunk. The cache layer
                        // must validate the account/message still exists before committing.
                        val ok = runCatching {
                            vault.writeGoogleTranslation(account, mail, cache, ref, progress.encode(), generation)
                        }.getOrDefault(false)
                        if (!ok) android.util.Log.w("GoogleGTX", "cache write skipped for chunk")
                    }
                })
                finished
            }
            if (outcome.failure == GoogleFailure.MALFORMED) {
                android.util.Log.w("GoogleGTX", "malformed response, total chunks=" + outcome.total)
            }
            if (outcome.failure != null) toastMessage = outcome.failure.message
        } catch (e: CancellationException) { throw e }
        catch (e: GoogleUnsafeHtmlException) { localError = e.message.orEmpty(); toastMessage = localError }
        catch (e: GoogleTranslationException) { localError = e.failure.message; toastMessage = localError }
        catch (_: Exception) { localError = "无法准备或保存译文，请检查本机存储后重试"; toastMessage = localError }
        finally { running = false }
        if (toastMessage != null) {
            Toast.makeText(context, toastMessage, Toast.LENGTH_LONG).show()
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val current = result
        if (current != null) {
            if (current.subject.isNotBlank() && current.subject != mail.title) {
                SelectionContainer { T(current.subject, 22, true, lines = Int.MAX_VALUE) }
            }
            if (current.body.isNotBlank()) {
                SelectionContainer { T(current.body, size, lines = Int.MAX_VALUE) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) Action("取消", true) { requested = false }
            else if (active && (result?.complete != true)) Action(if (result?.failure != null || localError.isNotEmpty()) "重试" else "继续翻译", consent != null) {
                requested = true; attempt++
            }
            Action("查看原文", true) { requested = false; latestOriginal() }
        }
    }
    if (active && requested && consent == false) {
        Confirm("Google 在线翻译",
            "在线翻译会将选中的邮件内容发送给 Google。请勿翻译不愿向第三方提供的敏感信息。",
            "同意并翻译", { requested = false; latestOriginal() }) {
            consent = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { vault.write("app", LocalVault.SETTINGS, GOOGLE_TRANSLATION_CONSENT_KEY, "agreed") }
                    consent = true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { consent = false; requested = false; localError = "无法保存同意设置，请重试" }
            }
        }
    }
}
