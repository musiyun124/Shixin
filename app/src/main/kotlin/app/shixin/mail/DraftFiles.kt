package app.shixin.mail

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.util.Base64
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

// Imported documents become immutable, encrypted draft snapshots. Never keep a grant or
// read an original URI when sending: the user may have changed or removed the original.
internal fun importFiles(
    resolver: ContentResolver, current: List<FileSpec>, uris: List<Uri>,
    checkActive: () -> Unit = {}, handles: AttachmentHandles = AttachmentHandles()
): List<MailFile> {
    if (uris.any { it.scheme != ContentResolver.SCHEME_CONTENT }) throw FileUnavailable()
    val signal = android.os.CancellationSignal()
    val check = { handles.checkActive(); checkActive() }
    return handles.use(java.io.Closeable { signal.cancel() }) {
        importAttachmentDocuments(current, uris,
            name = { uri ->
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)?.use {
                    val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0 && it.moveToFirst() && !it.isNull(column)) it.getString(column) else null
                }
            },
            type = resolver::getType,
            open = { uri ->
                val descriptor=resolver.openAssetFileDescriptor(uri,"r",signal)
                if (descriptor==null) null else try { descriptor.createInputStream() }
                catch (t:Throwable) {
                    try { descriptor.close() } catch (close:Throwable) { t.addSuppressed(close) }
                    throw t
                }
            },
            checkActive = check, handles = handles)
    }
}

// Compose callers must also compare the captured account/editor revision before publishing.
// Interrupting a thread is not sufficient for providers blocked inside read/query: close the
// acquired stream and cancel the query as soon as the parent coroutine is cancelled.
internal suspend fun importFilesCancellable(
    resolver: ContentResolver, current: List<FileSpec>, uris: List<Uri>
): List<MailFile> = kotlinx.coroutines.coroutineScope {
    val handles = AttachmentHandles()
    val operation = coroutineContext
    val closer = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        try { kotlinx.coroutines.awaitCancellation() }
        finally { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.NonCancellable) { handles.cancel() } }
    }
    try {
        kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
            importFiles(resolver, current, uris, { operation.ensureActive() }, handles)
        }.also { operation.ensureActive() }
    } finally {
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { closer.cancelAndJoin() }
    }
}

// Bound each encrypted SQLite value well below CursorWindow and LocalVault limits.
private const val BLOCK = 192 * 1024
internal val Draft.fileKind get() = "draft-files-$id"
private fun FileSpec.ref(i: Int) = "$id.$i"
private val FileSpec.blocks get() = (size + BLOCK - 1) / BLOCK

// Only row IO is platform-specific. The editor and offline tests share the transaction,
// source comparison, file selection, chunk validation and cleanup below.
internal interface DraftRows {
    fun <T> atomic(action: () -> T): T
    fun read(owner: String, kind: String, ref: String): String?
    fun write(owner: String, kind: String, ref: String, value: String)
    fun delete(owner: String, kind: String, ref: String)
    fun removeKind(owner: String, kind: String)
    fun hasRows(owner: String, kind: String): Boolean
}

internal class VaultDraftRows(private val vault: LocalVault) : DraftRows {
    override fun <T> atomic(action: () -> T) = vault.atomic(action)
    override fun read(owner: String, kind: String, ref: String) = vault.read(owner, kind, ref)
    override fun write(owner: String, kind: String, ref: String, value: String) = vault.write(owner, kind, ref, value)
    override fun delete(owner: String, kind: String, ref: String) { val _ = vault.delete(owner, kind, ref) }
    override fun removeKind(owner: String, kind: String) { val _ = vault.removeKind(owner, kind) }
    override fun hasRows(owner: String, kind: String) = vault.refs(owner, kind).isNotEmpty()
}

private fun FileSpec.decodeBlock(encoded: String, index: Int): ByteArray {
    val part = Base64.getDecoder().decode(encoded)
    if (part.size != minOf(BLOCK, size - index * BLOCK)) throw FileUnavailable()
    return part
}

internal fun DraftRows.loadDraftFiles(acc: Account, draft: Draft): List<MailFile> {
    if (draft.files.isEmpty()) return emptyList()
    validateFiles(draft.files)
    return draft.files.map { spec ->
        val bytes = ByteArray(spec.size)
        for (i in 0 until spec.blocks) {
            val encoded = read(acc.owner, draft.fileKind, spec.ref(i)) ?: throw FileUnavailable()
            val _ = spec.decodeBlock(encoded, i).copyInto(bytes, i * BLOCK)
        }
        MailFile(spec, bytes)
    }
}

internal fun LocalVault.loadDraftFiles(acc: Account, draft: Draft) = VaultDraftRows(this).loadDraftFiles(acc, draft)

// Caller owns one transaction. Never copy removed files or replace a retained block
// with a pending one. A cross-owner copy re-encrypts one verified block at a time.
private fun DraftRows.writeDraft(
    source: String, target: String, storedFiles: List<FileSpec>, after: Draft, added: List<MailFile>
) {
    validateFiles(storedFiles)
    validateFiles(after.files)
    val old = storedFiles.associateBy { it.id }
    val pending = added.associateBy { it.spec.id }
    for (spec in after.files) {
        val retained = old[spec.id]
        if (retained != null) {
            require(retained == spec)
            if (source == target) continue
            for (i in 0 until spec.blocks) {
                val encoded = read(source, after.fileKind, spec.ref(i)) ?: throw FileUnavailable()
                val _ = spec.decodeBlock(encoded, i)
                write(target, after.fileKind, spec.ref(i), encoded)
            }
        } else {
            val file = pending[spec.id]?.takeIf { it.spec == spec } ?: throw FileUnavailable()
            for (i in 0 until spec.blocks) {
                val data = file.bytes.copyOfRange(i * BLOCK, minOf((i + 1) * BLOCK, spec.size))
                write(target, after.fileKind, spec.ref(i), Base64.getEncoder().encodeToString(data))
            }
        }
    }
    if (after.blank) delete(target, LocalVault.DRAFT, after.id)
    else write(target, LocalVault.DRAFT, after.id, after.serialize())
    if (source != target) {
        removeKind(source, after.fileKind)
        delete(source, LocalVault.DRAFT, after.id)
    } else {
        val keep = after.files.map { it.id }.toSet()
        for (spec in storedFiles) if (spec.id !in keep) {
            for (i in 0 until spec.blocks) delete(source, after.fileKind, spec.ref(i))
        }
    }
}

// A missing/stale source is not a new draft. Check both namespaces before changing
// either; even an orphaned target block must not be overwritten by a migration.
internal fun DraftRows.commitDraft(
    from: Account?, expected: Draft?, to: Account, after: Draft, added: List<MailFile>,
    checkCurrent: () -> Unit
) {
    val source = from?.owner
    val target = to.owner
    atomic {
        checkCurrent()
        val before = source?.let {
            parseDraft(after.id, checkNotNull(read(it, LocalVault.DRAFT, after.id)))
        }
        if (expected != null) check(before == expected)
        if (source != target) {
            check(read(target, LocalVault.DRAFT, after.id) == null && !hasRows(target, after.fileKind))
        }
        writeDraft(source ?: target, target, before?.files.orEmpty(), after, added)
        checkCurrent()
    }
}

internal fun LocalVault.changeDraftFiles(acc: Account, before: Draft, after: Draft, added: List<MailFile>) {
    require(after.id == before.id)
    val old = before.files.associateBy { it.id }
    require(after.files.filterNot { old[it.id] == it } == added.map { it.spec })
    commitDraft(acc, before.files, after, added)
}

internal fun LocalVault.commitDraft(acc: Account, storedFiles: List<FileSpec>, after: Draft, added: List<MailFile>) {
    val rows = VaultDraftRows(this)
    rows.atomic { rows.writeDraft(acc.owner, acc.owner, storedFiles, after, added) }
}

internal fun LocalVault.moveDraft(from: Account, to: Account, draft: Draft, pending: List<MailFile> = emptyList()) {
    if (from.owner == to.owner) return
    VaultDraftRows(this).commitDraft(from, null, to, draft, pending) {}
}
