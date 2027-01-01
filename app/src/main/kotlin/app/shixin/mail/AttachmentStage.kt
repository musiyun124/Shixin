package app.shixin.mail

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile

internal class AttachmentStage(dir: File) : Closeable {
    private val raf: RandomAccessFile = openAnonymous(dir)
    @Volatile
    private var closed = false

    val output: OutputStream = object : OutputStream() {
        override fun write(b: Int) = synchronized(this@AttachmentStage) {
            ensureOpen()
            raf.seek(raf.length())
            raf.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) = synchronized(this@AttachmentStage) {
            ensureOpen()
            raf.seek(raf.length())
            raf.write(b, off, len)
        }

        override fun flush() = synchronized(this@AttachmentStage) { ensureOpen() }

        // Wrappers never own the anonymous descriptor; only AttachmentStage does.
        override fun close() = Unit
    }

    val size: Long
        get() = synchronized(this) {
            ensureOpen()
            raf.length()
        }

    fun rewind(): InputStream = synchronized(this) {
        ensureOpen()
        object : InputStream() {
            private var offset = 0L
            private var inputClosed = false
            private fun checkInput() {
                ensureOpen()
                if (inputClosed) throw IOException("AttachmentStage input is closed")
            }
            override fun read(): Int = synchronized(this@AttachmentStage) {
                checkInput()
                raf.seek(offset)
                raf.read().also { if (it >= 0) offset++ }
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int = synchronized(this@AttachmentStage) {
                checkInput()
                raf.seek(offset)
                raf.read(b, off, len).also { if (it > 0) offset += it }
            }

            override fun close() = synchronized(this@AttachmentStage) { inputClosed = true }
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        raf.close()
    }

    private fun ensureOpen() {
        if (closed) throw IOException("AttachmentStage is closed")
    }

    private companion object {
        const val PREFIX = "shixin-attachment-"
        const val SUFFIX = ".stage"

        fun openAnonymous(dir: File): RandomAccessFile {
            val file = File.createTempFile(PREFIX, SUFFIX, dir)
            var opened: RandomAccessFile? = null
            try {
                val raf = RandomAccessFile(file, "rw")
                opened = raf
                if (!file.delete()) throw IOException("Failed to unlink attachment stage file")
                return raf
            } catch (t: Throwable) {
                try {
                    opened?.close()
                } catch (_: Throwable) {
                }
                file.delete()
                throw t
            }
        }
    }
}
