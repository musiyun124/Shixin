package app.shixin.mail

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportPreviewLeaseTest {
    private class Resource {
        val releases = AtomicInteger(0)
        fun release() {
            releases.incrementAndGet()
        }
    }

    private fun lease(resource: Resource): ExportPreviewLease<Resource> =
        ExportPreviewLease(resource) { it.release() }

    @Test
    fun publishThenConsumerReleaseReleasesExactlyOnce() {
        val r = Resource()
        val l = lease(r)
        assertTrue(l.publishToConsumer())
        assertFalse(l.publishToConsumer())
        assertFalse(l.cancelUnpublished())
        assertTrue(l.isPublished)
        assertTrue(l.releaseByConsumer())
        assertTrue(l.isReleased)
        assertFalse(l.releaseByConsumer())
        assertFalse(l.cancelUnpublished())
        assertEquals(1, r.releases.get())
    }

    @Test
    fun producerCancelBeforePublishReleasesExactlyOnce() {
        val r = Resource()
        val l = lease(r)
        assertTrue(l.cancelUnpublished())
        assertTrue(l.isReleased)
        assertFalse(l.cancelUnpublished())
        assertFalse(l.publishToConsumer())
        assertFalse(l.releaseByConsumer())
        assertEquals(1, r.releases.get())
    }

    @Test
    fun consumerCloseBeforePublishBlocksHandoffAndProducerReleasesOnce() {
        val r = Resource()
        val l = lease(r)
        assertFalse(l.releaseByConsumer())
        assertFalse(l.publishToConsumer())
        assertFalse(l.releaseByConsumer())
        assertEquals(0, r.releases.get())
        assertTrue(l.cancelUnpublished())
        assertFalse(l.cancelUnpublished())
        assertEquals(1, r.releases.get())
    }

    @Test
    fun slotAcceptsOnceAndCloseReleasesPublishedResourceOnce() {
        val r = Resource()
        val l = lease(r)
        val slot = ExportPreviewSlot<Resource>()
        assertTrue(slot.offer(l))
        assertSame(l, slot.current())
        assertFalse(slot.isClosed)
        val second = Resource()
        val secondLease = lease(second)
        assertFalse(slot.offer(secondLease))
        assertEquals(1, second.releases.get())
        assertSame(l, slot.current())
        slot.close()
        assertTrue(slot.isClosed)
        assertNull(slot.current())
        assertTrue(l.isReleased)
        assertEquals(1, r.releases.get())
        slot.close()
        assertEquals(1, r.releases.get())
    }

    @Test
    fun closedSlotReleasesLateOfferImmediately() {
        val slot = ExportPreviewSlot<Resource>()
        slot.close()
        slot.close()
        val r = Resource()
        val l = lease(r)
        assertFalse(slot.offer(l))
        assertTrue(l.isReleased)
        assertEquals(1, r.releases.get())
        val late = lease(Resource())
        assertFalse(slot.offer(late))
        assertEquals(1, late.resource.releases.get())
    }

    @Test
    fun duplicateReleaseAndCancelAreIdempotent() {
        val r = Resource()
        val l = lease(r)
        assertTrue(l.publishToConsumer())
        repeat(5) {
            l.cancelUnpublished()
            l.releaseByConsumer()
        }
        assertEquals(1, r.releases.get())

        val r2 = Resource()
        val l2 = lease(r2)
        repeat(5) {
            l2.cancelUnpublished()
            l2.releaseByConsumer()
            l2.publishToConsumer()
        }
        assertEquals(1, r2.releases.get())
    }

    @Test
    fun concurrentOfferAndCloseReleaseEveryResourceExactlyOnce() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(300) {
                val r = Resource()
                val l = lease(r)
                val slot = ExportPreviewSlot<Resource>()
                val start = CountDownLatch(1)
                val offerFuture = pool.submit<Boolean> {
                    start.await()
                    slot.offer(l)
                }
                val closeFuture = pool.submit {
                    start.await()
                    slot.close()
                }
                start.countDown()
                offerFuture.get(5, TimeUnit.SECONDS)
                closeFuture.get(5, TimeUnit.SECONDS)
                assertEquals(1, r.releases.get())
                assertTrue(l.isReleased)
                slot.close()
                assertEquals(1, r.releases.get())
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun concurrentDuplicateCloseReleasesPublishedResourceExactlyOnce() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            repeat(100) {
                val r = Resource()
                val l = lease(r)
                val slot = ExportPreviewSlot<Resource>()
                assertTrue(slot.offer(l))
                val start = CountDownLatch(1)
                val futures = (1..4).map {
                    pool.submit {
                        start.await()
                        slot.close()
                        l.releaseByConsumer()
                        l.cancelUnpublished()
                    }
                }
                start.countDown()
                futures.forEach { it.get(5, TimeUnit.SECONDS) }
                assertEquals(1, r.releases.get())
                assertTrue(l.isReleased)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
