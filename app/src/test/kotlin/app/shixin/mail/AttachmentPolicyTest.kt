package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentPolicyTest {
    private val mib = 1024 * 1024
    private val outgoing = 8 * mib

    @Test
    fun originalRustAllowanceCases() {
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 0, 10))
        assertEquals(outgoing - 700, AttachmentPolicy.remaining(700, 3, 2))
        assertEquals(0, AttachmentPolicy.remaining(outgoing.toLong(), 10, 0))
        val invalid = listOf(
            Triple(Long.MAX_VALUE, 0, 1),
            Triple(-1L, 0, 1),
            Triple(0L, -1, 1),
            Triple(0L, 0, -1),
            Triple(0L, 6, 5),
            Triple(0L, 0, Int.MAX_VALUE),
            Triple(outgoing.toLong() + 1, 1, 1),
        )
        for ((used, current, adding) in invalid) {
            assertEquals(-1, AttachmentPolicy.remaining(used, current, adding))
        }
        assertEquals(12 * mib, AttachmentPolicy.incomingLimit())
    }

    @Test
    fun usedBoundariesAndExtremes() {
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 0, 0))
        assertEquals(outgoing - 1, AttachmentPolicy.remaining(1, 0, 0))
        assertEquals(1, AttachmentPolicy.remaining(outgoing.toLong() - 1, 0, 0))
        assertEquals(0, AttachmentPolicy.remaining(outgoing.toLong(), 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(outgoing.toLong() + 1, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(-1, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MIN_VALUE, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MAX_VALUE, 0, 0))
    }

    @Test
    fun currentAndAddingBoundariesAndExtremes() {
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 10, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 10, 1))
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 9, 1))
        assertEquals(-1, AttachmentPolicy.remaining(0, 9, 2))
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 6, 4))
        assertEquals(-1, AttachmentPolicy.remaining(0, 6, 5))
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 0, 10))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, 11))
        assertEquals(-1, AttachmentPolicy.remaining(0, -1, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, Int.MIN_VALUE, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 11, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, Int.MAX_VALUE, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, Int.MIN_VALUE))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, Int.MAX_VALUE))
        assertEquals(-1, AttachmentPolicy.remaining(0, 10, Int.MAX_VALUE))
    }

    @Test
    fun invalidValuesAlwaysReturnMinusOneEvenWhenOtherFieldsAreValid() {
        assertEquals(-1, AttachmentPolicy.remaining(-1, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, -1, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, -1))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE))
    }
}
