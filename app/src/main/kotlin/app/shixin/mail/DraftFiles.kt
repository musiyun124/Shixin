package app.shixin.mail

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.util.Base64

// Imported documents become immutable, encrypted draft snapshots. Never keep a grant or
// read an original URI when sending: the user may have changed or removed the original.
internal fun importFiles(resolver: ContentResolver, current: List<FileSpec>, uris: List<Uri>): List<MailFile> {
    var left = AttachmentPolicy.remaining(current.sumOf { it.size.toLong() }, current.size, uris.size)
    if (left < 0) throw FileLimit()
    return uris.map { uri ->
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw FileUnavailable()
        val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && it.columnCount > 0) it.getString(0) else null
        }
        val type = fileType(resolver.getType(uri))
        val data = resolver.openInputStream(uri)?.use { it.readCapped(left) } ?: throw FileUnavailable()
        left -= data.size
        MailFile(FileSpec(fileLabel(label), type, data.size), data)
    }
}

// Bound each encrypted SQLite value well below CursorWindow and LocalVault limits.
private const val BLOCK = 192 * 1024
internal val Draft.fileKind get() = "draft-files-$id"
private fun FileSpec.ref(i: Int) = "$id.$i"
private val FileSpec.blocks get() = (size + BLOCK - 1) / BLOCK

internal fun LocalVault.changeDraftFiles(acc: Account, before: Draft, after: Draft, added: List<MailFile>) {
    require(after.id == before.id)
    validateFiles(after.files)
    val old = before.files.associateBy { it.id }
    val keep = after.files.map { it.id }.toSet()
    require(after.files.filterNot { old[it.id] == it } == added.map { it.spec })
    atomic {
        for (file in added) {
            val spec = file.spec
            for (i in 0 until spec.blocks) {
                val data = file.bytes.copyOfRange(i * BLOCK, minOf((i+1)*BLOCK,spec.size))
                write(acc.owner,after.fileKind,spec.ref(i),Base64.getEncoder().encodeToString(data))
            }
        }
        for (spec in before.files) if (spec.id !in keep) {
            for (i in 0 until spec.blocks) delete(acc.owner,after.fileKind,spec.ref(i))
        }
        if (after.blank) delete(acc.owner,LocalVault.DRAFT,after.id) else storeDraft(acc,after)
    }
}

internal fun LocalVault.commitDraft(acc:Account, storedFiles:List<FileSpec>, after:Draft, added:List<MailFile>) {
    validateFiles(after.files)
    val keep=after.files.map{it.id}.toSet()
    atomic {
        for(file in added) if(file.spec.id in keep) {
            val spec=file.spec
            for(i in 0 until spec.blocks) {
                val data=file.bytes.copyOfRange(i*BLOCK,minOf((i+1)*BLOCK,spec.size))
                write(acc.owner,after.fileKind,spec.ref(i),Base64.getEncoder().encodeToString(data))
            }
        }
        for(spec in storedFiles) if(spec.id !in keep) {
            for(i in 0 until spec.blocks) delete(acc.owner,after.fileKind,spec.ref(i))
        }
        if(after.blank) delete(acc.owner,LocalVault.DRAFT,after.id) else storeDraft(acc,after)
    }
}

internal fun LocalVault.loadDraftFiles(acc: Account, draft: Draft): List<MailFile> {
    if (draft.files.isEmpty()) return emptyList()
    validateFiles(draft.files)
    return draft.files.map { spec ->
        val bytes = ByteArray(spec.size)
        for (i in 0 until spec.blocks) {
            val encoded = read(acc.owner,draft.fileKind,spec.ref(i)) ?: throw FileUnavailable()
            val part = Base64.getDecoder().decode(encoded)
            if (part.size != minOf(BLOCK, spec.size - i*BLOCK)) throw FileUnavailable()
            part.copyInto(bytes,i*BLOCK)
        }
        MailFile(spec,bytes)
    }
}

// Move a stored draft and every attachment block to another account owner in a
// single transaction. Pending in-memory files are written directly to the target
// while stored blocks are copied from the source owner. Any failure rolls back
// the whole transaction, leaving the original draft intact and the target clean.
internal fun LocalVault.moveDraft(
    from: Account,
    to: Account,
    draft: Draft,
    pending: List<MailFile> = emptyList()
) {
    if (from.owner == to.owner) return
    validateFiles(draft.files)
    val pendingById = pending.associateBy { it.spec.id }
    atomic {
        removeKind(to.owner, draft.fileKind)
        delete(to.owner, LocalVault.DRAFT, draft.id)
        for (spec in draft.files) {
            val pendingFile = pendingById[spec.id]?.takeIf { it.spec == spec }
            if (pendingFile != null) {
                for (i in 0 until spec.blocks) {
                    val data = pendingFile.bytes.copyOfRange(i * BLOCK, minOf((i + 1) * BLOCK, spec.size))
                    write(to.owner, draft.fileKind, spec.ref(i), Base64.getEncoder().encodeToString(data))
                }
            } else {
                for (i in 0 until spec.blocks) {
                    val encoded = read(from.owner, draft.fileKind, spec.ref(i)) ?: throw FileUnavailable()
                    val part = Base64.getDecoder().decode(encoded)
                    if (part.size != minOf(BLOCK, spec.size - i * BLOCK)) throw FileUnavailable()
                    write(to.owner, draft.fileKind, spec.ref(i), encoded)
                }
            }
        }
        if (!draft.blank) storeDraft(to, draft)
        removeKind(from.owner, draft.fileKind)
        delete(from.owner, LocalVault.DRAFT, draft.id)
    }
}
