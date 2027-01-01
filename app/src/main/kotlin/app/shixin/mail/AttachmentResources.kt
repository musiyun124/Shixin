package app.shixin.mail

import java.io.Closeable
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.CancellationException

// Cancellation owns registered handles until their normal use block has finished. A handle
// acquired after cancellation is closed immediately; it must never escape into a stale task.
internal class AttachmentHandles {
    private class Handle(val value:Closeable):Closeable {
        private val closed=java.util.concurrent.atomic.AtomicBoolean(false)
        override fun close() { if (closed.compareAndSet(false,true)) value.close() }
    }
    private val handles = mutableSetOf<Handle>()
    private var cancelled = false

    fun checkActive() {
        synchronized(this) { if (cancelled) throw CancellationException("Attachment operation cancelled") }
        if (Thread.currentThread().isInterrupted) throw CancellationException("Attachment operation interrupted")
    }

    private fun acquire(handle:Closeable):Handle {
        val owned=Handle(handle)
        val accepted=synchronized(this) {
            if (cancelled) false else { handles.add(owned); true }
        }
        if (!accepted) {
            try { owned.close() } catch (_:Exception) { }
            throw CancellationException("Attachment operation cancelled")
        }
        return owned
    }

    fun <T : Closeable, R> use(handle: T, action: (T) -> R): R {
        val owned=acquire(handle)
        return try { owned.use { action(handle) } }
        finally { synchronized(this) { handles.remove(owned) } }
    }

    suspend fun <T : Closeable, R> useSuspending(handle: T, action: suspend (T) -> R): R {
        val owned=acquire(handle)
        return try { owned.use { action(handle) } }
        finally { synchronized(this) { handles.remove(owned) } }
    }

    fun cancel() {
        val owned = synchronized(this) {
            cancelled = true
            handles.toList().also { handles.clear() }
        }
        // A broken provider close must not stop cancellation of the remaining resources.
        owned.asReversed().forEach { try { it.close() } catch (_: Exception) { } }
    }
}

internal fun <T> optionalAttachmentMetadata(checkActive: () -> Unit, read: () -> T?): T? {
    checkActive()
    val value = try { read() }
    catch (e: CancellationException) { throw e }
    catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw CancellationException("Metadata interrupted").apply { initCause(e) } }
    catch (_: Exception) { checkActive(); null }
    checkActive()
    return value
}

// The Android adapter supplies only query/type/open. Tests exercise this same import path,
// including stream failures and closure, instead of reimplementing its policy.
internal fun <D> importAttachmentDocuments(
    current: List<FileSpec>, documents: List<D>,
    name: (D) -> String?, type: (D) -> String?, open: (D) -> InputStream?,
    checkActive: () -> Unit, handles: AttachmentHandles = AttachmentHandles()
): List<MailFile> {
    val check = { handles.checkActive(); checkActive() }
    validateFiles(current)
    var left = AttachmentPolicy.remaining(current.sumOf { it.size.toLong() }, current.size, documents.size)
    if (left < 0) throw FileLimit()
    return documents.map { document ->
        check()
        val label = optionalAttachmentMetadata(check) { name(document) }
        val mime = optionalAttachmentMetadata(check) { type(document) }
        check()
        val input = open(document) ?: throw FileUnavailable()
        val data = handles.use(input) { stream ->
            val checked = object : FilterInputStream(stream) {
                override fun read(): Int { check(); return `in`.read().also { check() } }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    check()
                    return `in`.read(b, off, len).also { check() }
                }
            }
            checked.readCapped(left)
        }
        check()
        left -= data.size
        MailFile(FileSpec(fileLabel(label), fileType(mime), data.size), data)
    }.also { check() }
}

// Two owners: the producing job and (only while committed) the preview composition.
// Disposing either alone cannot recycle a bitmap still used by the other.
internal class AttachmentLease<T>(val value: T, private val dispose: (T) -> Unit) : Closeable {
    private var references = 1
    private var ownerClosed = false
    fun tryRetain(): Closeable? {
        synchronized(this) {
            if (references == 0) return null
            references++
        }
        var released = false
        return Closeable {
            val last = synchronized(this) {
                if (released) false else { released = true; --references == 0 }
            }
            if (last) dispose(value)
        }
    }
    override fun close() {
        val last = synchronized(this) {
            if (ownerClosed) false else { ownerClosed = true; --references == 0 }
        }
        if (last) dispose(value)
    }
}
