package app.shixin.mail

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

class AttachmentStageTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun repeatedReadsAndWrapperCloseKeepStageOpen() {
        val dir = temp.newFolder("repeated")
        val payload = ByteArray(70_003) { ((it * 37 + 11) and 0xff).toByte() }
        AttachmentStage(dir).use { stage ->
            stage.output.write(payload, 0, 1_023)
            stage.output.write(payload, 1_023, payload.size - 1_023)
            assertEquals(payload.size.toLong(), stage.size)

            stage.output.close()
            assertArrayEquals(payload, stage.rewind().use { it.readBytes() })

            val input = stage.rewind()
            val second = ByteArray(payload.size + 16)
            var offset = 0
            while (true) {
                val read = input.read(second, offset, minOf(4_096, second.size - offset))
                if (read < 0) break
                offset += read
            }
            input.close()
            assertEquals(payload.size, offset)
            assertArrayEquals(payload, second.copyOf(offset))
            assertEquals(payload.size.toLong(), stage.size)
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun tempFileIsUnlinkedBeforeWriting() {
        val dir = temp.newFolder("anonymous")
        AttachmentStage(dir).use { stage ->
            assertTrue(dir.list()!!.isEmpty())
            val secret = "plaintext-must-not-appear".toByteArray()
            stage.output.write(secret)
            assertTrue(dir.list()!!.isEmpty())
            assertArrayEquals(secret, stage.rewind().use { it.readBytes() })
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun normalCloseLeavesNoResidue() {
        val dir = temp.newFolder("normal")
        AttachmentStage(dir).use { stage ->
            stage.output.write(byteArrayOf(1, 2, 3))
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun exceptionalCloseLeavesNoResidue() {
        val dir = temp.newFolder("exception")
        try {
            AttachmentStage(dir).use { stage ->
                stage.output.write("partial".toByteArray())
                throw IOException("simulated failure")
            }
            fail("expected IOException")
        } catch (expected: IOException) {
            assertEquals("simulated failure", expected.message)
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun cancellationCloseLeavesNoResidue() {
        val dir = temp.newFolder("cancellation")
        try {
            AttachmentStage(dir).use { stage ->
                stage.output.write("partial".toByteArray())
                throw CancellationException("cancelled")
            }
            fail("expected CancellationException")
        } catch (expected: CancellationException) {
            assertEquals("cancelled", expected.message)
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun closedStageRejectsReadsAndWrites() {
        val dir = temp.newFolder("closed")
        val stage = AttachmentStage(dir)
        stage.output.write(byteArrayOf(1, 2, 3, 4))
        val input = stage.rewind()
        stage.close()

        assertThrows(IOException::class.java) { stage.output.write(5) }
        assertThrows(IOException::class.java) { stage.output.write(byteArrayOf(5, 6)) }
        assertThrows(IOException::class.java) { input.read() }
        assertThrows(IOException::class.java) { input.read(ByteArray(4)) }
        assertThrows(IOException::class.java) { stage.rewind() }
        assertThrows(IOException::class.java) { stage.size }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun independentReadersDoNotShareOrResetPosition() {
        AttachmentStage(temp.newFolder("independent")).use { stage ->
            stage.output.write(byteArrayOf(10,20,30))
            val first=stage.rewind()
            assertEquals(10,first.read())
            val second=stage.rewind()
            assertEquals(10,second.read())
            assertEquals(20,first.read())
            assertEquals(20,second.read())
            first.close()
            assertEquals(30,second.read())
        }
    }

    @Test
    fun writingAfterRewindAppendsWithoutOverwritingPlaintext() {
        AttachmentStage(temp.newFolder("append")).use { stage ->
            stage.output.write(byteArrayOf(1,2,3))
            assertEquals(1,stage.rewind().read())
            stage.output.write(4)
            assertArrayEquals(byteArrayOf(1,2,3,4),stage.rewind().use { it.readBytes() })
        }
    }

    @Test
    fun closedInputRejectsFurtherReadWithoutClosingStage() {
        AttachmentStage(temp.newFolder("input-close")).use { stage ->
            stage.output.write(7)
            val input=stage.rewind()
            input.close(); input.close()
            assertThrows(IOException::class.java) { input.read() }
            assertEquals(7,stage.rewind().use { it.read() })
        }
    }

    @Test
    fun stageCloseIsIdempotentAndFlushRejectsClosedDescriptor() {
        val stage=AttachmentStage(temp.newFolder("double-close"))
        stage.close(); stage.close()
        assertThrows(IOException::class.java) { stage.output.flush() }
    }

    @Test
    fun zeroLengthReadReturnsZeroEvenAtEnd() {
        AttachmentStage(temp.newFolder("zero-read")).use { stage ->
            val input=stage.rewind()
            assertEquals(0,input.read(ByteArray(0),0,0))
            assertEquals(-1,input.read())
        }
    }

    @Test
    fun openFailureThrowsAndLeavesNoResidue() {
        val dir = temp.newFolder("open-failure")
        try {
            AttachmentStage(File(dir, "missing"))
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertTrue(dir.list()!!.isEmpty())
    }
}
