package app.shixin.mail

import java.io.InputStream
import java.io.OutputStream

// Fixed-size buffer for every attachment stream copy; never sized from provider metadata.
internal const val ATTACHMENT_BUFFER_SIZE = 32 * 1024

// Counts bytes actually accepted by the destination, enforces the byte cap on writes,
// checks cancellation at every chunk and reports cumulative progress.
internal class AttachmentOutput(
    private val out: OutputStream,
    val max: Int,
    private val checkActive: () -> Unit,
    private val progress: (Long) -> Unit
) : OutputStream() {
    init {
        if (max < 0) throw FileLimit()
    }

    private var total = 0L
    val written: Long get() = total

    internal fun ensureActive() = checkActive()

    private fun reserve(n: Int) {
        checkActive()
        if (n < 0) throw FileUnavailable()
        if (n.toLong() > max.toLong() - total) throw FileLimit()
    }

    override fun write(b: Int) {
        reserve(1)
        out.write(b)
        total += 1
        progress(total)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || off > b.size - len) throw IndexOutOfBoundsException()
        if (len == 0) {
            checkActive()
            return
        }
        reserve(len)
        out.write(b, off, len)
        total += len
        progress(total)
    }

    override fun flush() {
        checkActive()
        out.flush()
    }

    // The caller owns the destination stream; closing this wrapper must not close it.
    override fun close() = Unit
}

// Streams input into a pre-built sink with a fixed buffer. A zero-length read is a failure
// (never a silent truncation), and one extra byte is probed to enforce the cap on content
// whose provider-reported length is missing or stale.
internal fun copyAttachment(input: InputStream, sink: AttachmentOutput): Long {
    val buffer = ByteArray(ATTACHMENT_BUFFER_SIZE)
    while (true) {
        sink.ensureActive()
        val remaining = sink.max.toLong() - sink.written
        if (remaining < 0L) throw FileLimit()
        val want = minOf(buffer.size.toLong(), remaining + 1L).toInt()
        val n = input.read(buffer, 0, want)
        if (n < 0) break
        if (n == 0) throw FileUnavailable()
        if (n > want) throw FileUnavailable()
        if (n.toLong() > remaining) throw FileLimit()
        sink.write(buffer, 0, n)
    }
    sink.ensureActive()
    return sink.written
}

// Only Gmail's API reports exact attachment byte sizes ahead of download. IMAP part sizes
// may describe the encoded transfer form (base64 expands by ~4/3), so there only the
// actual decoded stream is capped. A negative cap always rejects.
internal fun providerSizeWithinCap(size: Long, cap: Int, exactSize: Boolean): Boolean =
    cap >= 0 && (!exactSize || size <= cap.toLong())

internal fun streamAttachment(
    input: InputStream,
    max: Int,
    out: OutputStream,
    checkActive: () -> Unit,
    progress: (Long) -> Unit
): Long {
    val sink = AttachmentOutput(out, max, checkActive, progress)
    return copyAttachment(input, sink)
}
