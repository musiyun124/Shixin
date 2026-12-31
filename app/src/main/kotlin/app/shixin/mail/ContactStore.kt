package app.shixin.mail

import android.icu.text.Transliterator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Observable wrapper around the pure ContactBook and NoticeOverrides logic.
// Writes are queued on Main, applied against the latest published state, and
// persisted on the IO dispatcher before the UI state or done() is advanced.
// Book and notice changes share the serial queue and saving counter but persist
// to independent LocalVault rows.
internal class ContactStore(
    private val vault: LocalVault,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    var book: ContactBook by mutableStateOf(ContactBook())
        private set
    var notices: NoticeOverrides by mutableStateOf(NoticeOverrides())
        private set
    var ready: Boolean by mutableStateOf(false)
        private set
    var saving: Boolean by mutableStateOf(false)
        private set
    var error: String? by mutableStateOf(null)
        private set

    private sealed interface ChangeRequest {
        val done: () -> Unit
    }

    private class BookChangeRequest(
        val transform: (ContactBook) -> ContactBook,
        override val done: () -> Unit
    ) : ChangeRequest

    private class NoticeChangeRequest(
        val key: String,
        val value: Boolean?,
        override val done: () -> Unit
    ) : ChangeRequest

    private val changes = Channel<ChangeRequest>(Channel.UNLIMITED)
    private var pendingChanges = 0
    private var loadJob: Job? = null
    private var loadFailed = false

    init {
        scope.launch(Dispatchers.Main.immediate) {
            for (request in changes) processChange(request)
        }
    }

    private fun load() {
        if (loadJob?.isActive == true || pendingChanges > 0 || saving) return
        ready = false
        loadFailed = false
        error = null
        loadJob = scope.launch(Dispatchers.Main.immediate) {
            try {
                val loaded = withContext(ioDispatcher) {
                    val loadedBook = loadContactBook(vault)
                    val loadedNotices = loadNoticeOverrides(vault)
                    loadedBook to loadedNotices
                }
                book = loaded.first
                notices = loaded.second
                ready = true
                loadFailed = false
                error = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: ContactStorageException) {
                ready = false
                loadFailed = true
                error = controlledMessage(e, "读取联系人失败")
            } catch (e: Exception) {
                ready = false
                loadFailed = true
                error = "读取联系人失败"
            }
        }
    }

    fun retry() = load()

    fun clearError() {
        error = null
    }

    fun change(transform: (ContactBook) -> ContactBook, done: () -> Unit = {}) {
        if (!ready) {
            error = if (loadFailed) (error ?: "联系人数据读取失败，请重试") else "联系人正在加载，请稍候"
            return
        }
        pendingChanges++
        saving = true
        val sent = changes.trySend(BookChangeRequest(transform, done))
        if (sent.isFailure) {
            pendingChanges--
            saving = pendingChanges > 0
            error = "联系人保存队列不可用"
        }
    }

    // true = manual notice, false = manual normal, null = restore automatic.
    // Invalid input reports a controlled error and never writes.
    fun setNotice(rawAddress: String, value: Boolean?) {
        setNotice(rawAddress, value) {}
    }

    internal fun setNotice(rawAddress: String, value: Boolean?, done: () -> Unit) {
        val key = noticeAddressKey(rawAddress)
        if (key == null) {
            error = "邮箱地址格式不正确"
            return
        }
        if (!ready) {
            error = if (loadFailed) (error ?: "联系人数据读取失败，请重试") else "联系人正在加载，请稍候"
            return
        }
        pendingChanges++
        saving = true
        val sent = changes.trySend(NoticeChangeRequest(key, value, done))
        if (sent.isFailure) {
            pendingChanges--
            saving = pendingChanges > 0
            error = "联系人保存队列不可用"
        }
    }

    private suspend fun processChange(request: ChangeRequest) {
        when (request) {
            is BookChangeRequest -> processBookChange(request)
            is NoticeChangeRequest -> processNoticeChange(request)
        }
    }

    private suspend fun processBookChange(request: BookChangeRequest) {
        try {
            if (!ready) {
                error = if (loadFailed) (error ?: "联系人数据读取失败，请重试") else "联系人正在加载，请稍候"
                return
            }
            error = null
            val current = book
            val next = try {
                withContext(ioDispatcher) {
                    val transformed = request.transform(current)
                    saveContactBook(vault, transformed)
                    transformed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ContactValidationException) {
                error = controlledMessage(e, "联系人信息无效")
                return
            } catch (e: ContactStorageException) {
                error = controlledMessage(e, "保存联系人失败")
                return
            } catch (e: IllegalArgumentException) {
                error = "联系人信息无效"
                return
            } catch (e: Exception) {
                error = "保存联系人失败"
                return
            }
            book = next
            error = null
            try {
                request.done()
            } catch (_: Exception) {
                // A UI completion callback must not turn a committed save into an error.
            }
        } finally {
            pendingChanges--
            saving = pendingChanges > 0
        }
    }

    private suspend fun processNoticeChange(request: NoticeChangeRequest) {
        try {
            if (!ready) {
                error = if (loadFailed) (error ?: "联系人数据读取失败，请重试") else "联系人正在加载，请稍候"
                return
            }
            error = null
            val current = notices
            val next = try {
                withContext(ioDispatcher) {
                    val updated = current.withNotice(request.key, request.value)
                    saveNoticeOverrides(vault, updated)
                    updated
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ContactValidationException) {
                error = controlledMessage(e, "通知设置无效")
                return
            } catch (e: ContactStorageException) {
                error = controlledMessage(e, "保存通知设置失败")
                return
            } catch (e: Exception) {
                error = "保存通知设置失败"
                return
            }
            notices = next
            error = null
            try {
                request.done()
            } catch (_: Exception) {
                // A UI completion callback must not turn a committed save into an error.
            }
        } finally {
            pendingChanges--
            saving = pendingChanges > 0
        }
    }

    private fun controlledMessage(e: Throwable, fallback: String): String =
        e.message?.takeIf { it.isNotBlank() } ?: fallback
}

@Composable
internal fun rememberContactStore(vault: LocalVault): ContactStore {
    val scope = rememberCoroutineScope()
    val store = remember(vault, scope) { ContactStore(vault, scope) }
    LaunchedEffect(store) { store.retry() }
    return store
}

// Lowercase ASCII pinyin tokens separated by single spaces. Transliterators are
// reused per thread so every contact name does not recreate ICU converters.
private val pinyinMarks = Regex("\\p{M}+")
private val hanTransliterator: ThreadLocal<Transliterator> =
    ThreadLocal.withInitial { Transliterator.getInstance("Han-Latin") }
private val latinAsciiTransliterator: ThreadLocal<Transliterator> =
    ThreadLocal.withInitial { Transliterator.getInstance("Latin-ASCII") }

private fun normalizedPinyinTokens(text: String): String {
    val out = StringBuilder(text.length)
    var separator = false
    for (c in text) {
        if (c in 'a'..'z' || c in '0'..'9') {
            if (separator && out.isNotEmpty()) out.append(' ')
            out.append(c)
            separator = false
        } else {
            separator = true
        }
    }
    return out.toString()
}

internal fun contactPinyin(name: String): String {
    val input = name.trim()
    if (input.isEmpty()) return ""
    if (input.all { it.code < 128 }) return normalizedPinyinTokens(input.lowercase())
    val transliterated = try {
        val han = checkNotNull(hanTransliterator.get())
        val ascii = checkNotNull(latinAsciiTransliterator.get())
        ascii.transliterate(han.transliterate(input))
    } catch (e: Exception) {
        try {
            checkNotNull(hanTransliterator.get()).transliterate(input)
        } catch (e2: Exception) {
            return input.lowercase()
        }
    }
    val ascii = Normalizer.normalize(transliterated, Normalizer.Form.NFD)
        .replace(pinyinMarks, "")
        .lowercase()
    return normalizedPinyinTokens(ascii)
}
