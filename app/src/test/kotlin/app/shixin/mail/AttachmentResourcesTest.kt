package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AttachmentResourcesTest {
    private class Tracked(private val content: ByteArray = byteArrayOf(1,2,3)) : ByteArrayInputStream(content) {
        var closes=0
        override fun close() { closes++ }
    }
    private fun imported(input:InputStream?, name:()->String?={"file.txt"}, type:()->String?={"text/plain"}, check:()->Unit={}) =
        importAttachmentDocuments(emptyList(), listOf(0), { name() }, { type() }, { input }, check)

    @Test fun metadataFailureFallsBackButReadsExactContent() {
        val input=Tracked()
        val result=imported(input,{throw SecurityException("query")},{throw IOException("type")}).single()
        assertEquals("附件.bin",result.spec.name)
        assertEquals("application/octet-stream",result.spec.mime)
        assertArrayEquals(byteArrayOf(1,2,3),result.bytes)
        assertEquals(1,input.closes)
    }
    @Test fun nullMetadataFallsBackAndEmptyContentIsValid() {
        val input=Tracked(byteArrayOf())
        assertEquals(0,imported(input,{null},{null}).single().spec.size)
        assertEquals(1,input.closes)
    }
    @Test fun contentOpenFailureIsNotAnEmptyAttachment() {
        assertThrows(FileUnavailable::class.java) { imported(null) }
        assertThrows(SecurityException::class.java) {
            importAttachmentDocuments(emptyList(),listOf(0),{"n"},{null},{throw SecurityException()}, {})
        }
    }
    @Test fun contentReadFailureClosesAndFailsWholeImport() {
        var closed=false
        val input=object:InputStream() {
            override fun read():Int=throw IOException("read")
            override fun close() { closed=true }
        }
        assertThrows(IOException::class.java) { imported(input) }
        assertTrue(closed)
    }
    @Test fun closeFailureMustNotPublishSuccessfulImport() {
        val input=object:ByteArrayInputStream(byteArrayOf(1)) { override fun close() { throw IOException("close") } }
        assertThrows(IOException::class.java) { imported(input) }
    }
    @Test fun zeroReadMustNotBecomeEmptySuccess() {
        val input=object:InputStream() {
            override fun read()=0
            override fun read(b:ByteArray,off:Int,len:Int)=0
        }
        assertThrows(FileUnavailable::class.java) { imported(input) }
    }
    @Test fun metadataCancellationDoesNotFallBackOrOpenContent() {
        var opened=false
        assertThrows(CancellationException::class.java) {
            importAttachmentDocuments(emptyList(),listOf(0),{throw CancellationException()},{null},{opened=true;Tracked()}, {})
        }
        assertFalse(opened)
    }
    @Test fun cancellationDuringReadClosesAndNeverReturnsBytes() {
        var cancelled=false
        val input=object:ByteArrayInputStream(byteArrayOf(1,2)) {
            var closed=false
            override fun read(b:ByteArray,off:Int,len:Int):Int { cancelled=true; return super.read(b,off,len) }
            override fun close() { closed=true }
        }
        assertThrows(CancellationException::class.java) { imported(input,check={if(cancelled)throw CancellationException()}) }
        assertTrue(input.closed)
    }
    @Test fun lastDocumentFailureDoesNotReturnPartialList() {
        val first=Tracked()
        val second=object:InputStream() { override fun read():Int=throw IOException() }
        assertThrows(IOException::class.java) {
            importAttachmentDocuments(emptyList(),listOf(0,1),{"n"},{null},{if(it==0) first else second},{})
        }
        assertEquals(1,first.closes)
    }
    @Test fun cancelledHandlesRejectAndCloseLateAcquisition() {
        val handles=AttachmentHandles()
        handles.cancel()
        val input=Tracked()
        var used=false
        assertThrows(CancellationException::class.java) { handles.use(input) { used=true } }
        assertFalse(used)
        assertEquals(1,input.closes)
    }
    @Test fun cancellationClosesAllHandlesOnceEvenWhenOneCloseFails() {
        val handles=AttachmentHandles()
        var first=0
        var second=0
        handles.use(Closeable { first++; throw IOException() }) {
            handles.use(Closeable { second++ }) { handles.cancel(); handles.cancel() }
        }
        assertEquals(1,first)
        assertEquals(1,second)
        assertThrows(CancellationException::class.java) { handles.checkActive() }
    }
    @Test fun cancelUnblocksRegisteredBlockingRead() {
        val handles=AttachmentHandles()
        val entered=CountDownLatch(1)
        val closed=CountDownLatch(1)
        val done=CountDownLatch(1)
        val input=object:InputStream() {
            override fun read():Int { entered.countDown(); if(!closed.await(2,TimeUnit.SECONDS)) throw IOException("timeout"); return -1 }
            override fun close() { closed.countDown() }
        }
        val worker=Thread { try { handles.use(input) { it.read() } } finally { done.countDown() } }
        worker.start()
        try {
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            handles.cancel()
            assertTrue(done.await(2,TimeUnit.SECONDS))
        } finally { handles.cancel(); worker.join(2000) }
    }
    @Test fun cancelledBlockingProductionImportCannotPublishEmptySuccess() {
        val handles=AttachmentHandles()
        val entered=CountDownLatch(1)
        val released=CountDownLatch(1)
        val failure=java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val published=java.util.concurrent.atomic.AtomicBoolean(false)
        val input=object:InputStream() {
            override fun read():Int { entered.countDown(); if(!released.await(2,TimeUnit.SECONDS))throw IOException("timeout"); return -1 }
            override fun close() { released.countDown() }
        }
        val worker=Thread {
            try {
                importAttachmentDocuments(emptyList(),listOf(0),{"n"},{null},{input},{},handles)
                published.set(true)
            } catch(t:Throwable) { failure.set(t) }
        }
        worker.start()
        try {
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            handles.cancel()
            worker.join(2000)
            assertFalse(worker.isAlive)
            assertFalse(published.get())
            assertTrue(failure.get() is CancellationException)
        } finally { handles.cancel(); worker.join(2000) }
    }
    @Test fun previewDisposesOnlyAfterBothOwnersReleaseAndOnlyOnce() {
        var disposed=0
        val lease=AttachmentLease("image") { disposed++ }
        val composition=checkNotNull(lease.tryRetain())
        lease.close(); lease.close()
        assertEquals(0,disposed)
        composition.close(); composition.close()
        assertEquals(1,disposed)
        assertNull(lease.tryRetain())
    }
    @Test fun ownerClosedBeforeCompositionCannotRetainDisposedImage() {
        var disposed=0
        val lease=AttachmentLease(1) { disposed++ }
        lease.close()
        assertNull(lease.tryRetain())
        assertEquals(1,disposed)
    }
    @Test fun compositionCanReleaseBeforeProducer() {
        var disposed=0
        val lease=AttachmentLease(1) { disposed++ }
        checkNotNull(lease.tryRetain()).close()
        assertEquals(0,disposed)
        lease.close()
        assertEquals(1,disposed)
    }
    @Test fun concurrentRetainAndProducerCloseHaveSingleDisposal() {
        repeat(50) {
            val disposed=AtomicInteger()
            val lease=AttachmentLease(1) { disposed.incrementAndGet() }
            val start=CountDownLatch(1)
            val done=CountDownLatch(1)
            val worker=Thread { try { start.await(); lease.tryRetain()?.use { Thread.yield() } } finally { done.countDown() } }
            worker.start(); start.countDown(); lease.close()
            assertTrue(done.await(2,TimeUnit.SECONDS))
            worker.join(2000)
            assertEquals(1,disposed.get())
        }
    }
}
