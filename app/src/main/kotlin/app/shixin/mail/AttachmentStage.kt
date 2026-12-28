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
        override fun write(b: Int) {
            ensureOpen()
            raf.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            ensureOpen()
            raf.write(b, off, len)
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    val size: Long
        get() {
            ensureOpen()
            return raf.length()
        }

    fun rewind(): InputStream {
        ensureOpen()
        raf.seek(0)
        return object : InputStream() {
            override fun read(): Int {
                ensureOpen()
                return raf.read()
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                ensureOpen()
                return raf.read(b, off, len)
            }

            override fun close() = Unit
        }
    }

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
