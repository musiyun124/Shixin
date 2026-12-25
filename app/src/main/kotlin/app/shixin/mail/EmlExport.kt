package app.shixin.mail

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

internal data class EmlSaved(val uri: android.net.Uri, val name: String, val bytes: Long)

private const val EML_RELATIVE_DIR = "Download/拾信"

private class MediaStorePendingOps(
    private val resolver: android.content.ContentResolver,
    private val collection: Uri,
    private val relativePath: String
) : EmlPendingOps<Uri> {
    override fun insertPending(initialName: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, initialName)
            put(MediaStore.Downloads.MIME_TYPE, EML_MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return resolver.insert(collection, values) ?: throw EmlStorageException()
    }

    override fun openForWrite(handle: Uri): OutputStream =
        resolver.openOutputStream(handle, "w") ?: throw EmlStorageException()

    override fun openForRead(handle: Uri): InputStream =
        resolver.openInputStream(handle) ?: throw EmlStorageException()

    override fun publish(handle: Uri, finalName: String): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, finalName)
            put(MediaStore.Downloads.MIME_TYPE, EML_MIME_TYPE)
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        return resolver.update(handle, values, null, null) >= 1
    }

    override fun delete(handle: Uri) {
        resolver.delete(handle, null, null)
    }

    override fun displayNameOf(handle: Uri): String? {
        return resolver.query(handle, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    }
}

/**
 * Exports the server-side original RFC822 message of an inbox reader mail into
 * MediaStore.Downloads (`Download/拾信`) and returns its published content URI.
 *
 * Safe to call from the main thread: all blocking work runs in Dispatchers.IO and
 * cooperatively joins the caller's coroutine Job for cancellation.
 */
internal suspend fun exportOriginalEml(
    context: Context,
    stores: Accounts,
    account: Account,
    mail: Letter
): EmlSaved = withContext(Dispatchers.IO) {
    ensureActive()
    val app = context.applicationContext
    val ops = MediaStorePendingOps(
        app.contentResolver,
        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        Environment.DIRECTORY_DOWNLOADS + "/拾信"
    )
    val callerJob = currentCoroutineContext().job
    var decodedSubject: String? = null
    val result = runEmlPendingTransaction(
        ops = ops,
        initialTitle = mail.title,
        isCancelled = { !callerJob.isActive || Thread.currentThread().isInterrupted },
        writeSource = { out ->
            fetchOriginalEmlTo(app, stores, account, mail, out) { subject ->
                decodedSubject = subject
            }
            decodedSubject
        }
    )
    EmlSaved(result.handle, result.name, result.bytes)
}

/** Shares only the returned content URI, granting read permission to that single message. */
internal fun shareOriginalEml(context: Context, saved: EmlSaved) {
    if (saved.uri.scheme != "content") throw EmlStorageException()
    val send = Intent(Intent.ACTION_SEND).apply {
        type = EML_MIME_TYPE
        putExtra(Intent.EXTRA_STREAM, saved.uri)
        clipData = ClipData.newRawUri(saved.name, saved.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, null).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}

/** Sanitized failure message grouped by cause: auth/network, invalid source, corrupt data, too large, storage. */
internal fun emlFailureMessage(error: Throwable): String {
    if (error is CancellationException) return "已取消下载"
    return emlFailureText(error)
}
