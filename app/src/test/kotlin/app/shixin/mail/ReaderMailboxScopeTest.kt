package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderMailboxScopeTest {
    private fun mail(slot: Int, uid: Long, time: Long, sender: String = "sender@example.com") =
        Letter(uid, sender, "Mail $slot/$uid", time, true, false, slot = slot)

    private fun account(slot: Int, vararg mails: Letter) =
        Account(slot, "owner$slot@example.com", false, 0L, mails.toList(), generation = "generation-$slot")

    private fun ids(mails: List<Letter>) = mails.map { it.identity }

    @Test
    fun ordinaryReaderUsesOnlySelectedMailboxDespiteInterleavedDates() {
        val a1 = mail(0, 1, 40)
        val a2 = mail(0, 2, 20)
        val b1 = mail(1, 1, 50)
        val b2 = mail(1, 2, 30)
        val snapshot = InboxSnapshot(listOf(account(0, a2, a1), account(1, b2, b1)))
        val scope = captureReaderMailboxScope(snapshot.accounts, 0)
        assertEquals(listOf(a1, a2), readerMailboxLetters(snapshot, scope, keepIdentity = a1.identity))
        assertTrue(readerMailboxLetters(snapshot, scope).all { it.slot == 0 })
    }

    @Test
    fun secondMailboxIsNotSpecialCasedToFirstAccount() {
        val a = mail(0, 1, 50)
        val b = mail(1, 1, 20)
        val snapshot = InboxSnapshot(listOf(account(0, a), account(1, b)))
        assertEquals(listOf(b), readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, 1)))
    }

    @Test
    fun allMailboxReaderStillCrossesAccountsAndKeepsSameUidInBoth() {
        val a = mail(0, 7, 10)
        val b = mail(1, 7, 20)
        val snapshot = InboxSnapshot(listOf(account(0, a), account(1, b)))
        val result = readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, -1))
        assertEquals(listOf(b.identity, a.identity), ids(result))
        assertEquals(2, result.size)
    }

    @Test
    fun stableTimeTiesAndFullIdentityDedupRetainFirstSnapshotObject() {
        val a1 = mail(0, 1, 30)
        val a2 = mail(0, 2, 30)
        val b1 = mail(1, 1, 30)
        val duplicate = a1.copy(body = "not the first object")
        val snapshot = InboxSnapshot(listOf(account(0, a1, a2, duplicate), account(1, b1)))
        val scope = captureReaderMailboxScope(snapshot.accounts, -1)
        val result = readerMailboxLetters(snapshot, scope)
        assertEquals(listOf(a1.identity, a2.identity, b1.identity), ids(result))
        assertSame(a1, result.first())
        assertEquals(ids(result), ids(readerMailboxLetters(snapshot, scope)))
    }

    @Test
    fun vipReaderFiltersWithinMailboxEvenWhenOtherAccountHasSameVipSender() {
        val aVip = mail(0, 1, 20, "VIP <vip@example.com>")
        val aOther = mail(0, 2, 10)
        val bVip = mail(1, 1, 30, "vip@example.com")
        val snapshot = InboxSnapshot(listOf(account(0, aVip, aOther), account(1, bVip)))
        val result = readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, 0), setOf("vip@example.com"))
        assertEquals(listOf(aVip), result)
    }

    @Test
    fun keepCurrentVipExceptionStaysInScopeAndInTimeOrder() {
        val current = mail(0, 1, 40)
        val vip = mail(0, 2, 20, "vip@example.com")
        val other = mail(0, 3, 10)
        val snapshot = InboxSnapshot(listOf(account(0, other, vip, current)))
        val result = readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, 0), setOf("vip@example.com"), current.identity)
        assertEquals(listOf(current, vip), result)
    }

    @Test
    fun keepCannotImportForeignMailboxIntoVipReaderEvenWithSameUid() {
        val a = mail(0, 1, 10)
        val foreign = mail(1, 1, 20)
        val snapshot = InboxSnapshot(listOf(account(0, a), account(1, foreign)))
        val result = readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, 0), emptySet(), foreign.identity)
        assertTrue(result.isEmpty())
    }

    @Test
    fun keepCannotImportForeignMailboxIntoOrdinaryReader() {
        val a = mail(0, 1, 10)
        val foreign = mail(1, 1, 20)
        val snapshot = InboxSnapshot(listOf(account(0, a), account(1, foreign)))
        val result = readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, 0), keepIdentity = foreign.identity)
        assertEquals(listOf(a), result)
        assertFalse(result.any { it.identity == foreign.identity })
    }

    @Test
    fun frozenVipKeysDoNotConsultUpdatedContactFlagsOrReplaceCurrent() {
        val vip = mail(0, 1, 10, "vip@example.com")
        val snapshot = InboxSnapshot(listOf(account(0, vip)))
        val scope = captureReaderMailboxScope(snapshot.accounts, 0)
        val frozenKeys = setOf("vip@example.com")
        val changed = InboxSnapshot(listOf(snapshot.accounts.single().copy(accountName = "Renamed", messages = listOf(vip.copy(unread = false)))))
        assertEquals(listOf(vip.identity), ids(readerMailboxLetters(changed, scope, frozenKeys, vip.identity)))
        // Even a now-empty VIP filter may retain its current, still-scoped mail.
        assertEquals(listOf(vip.identity), ids(readerMailboxLetters(changed, scope, emptySet(), vip.identity)))
    }

    @Test
    fun deletedCurrentIsNotRecoveredFromOtherAccountWithSameUid() {
        val current = mail(0, 1, 10)
        val foreign = mail(1, 1, 20)
        val snapshot = InboxSnapshot(listOf(account(0, current), account(1, foreign)))
        val scope = captureReaderMailboxScope(snapshot.accounts, 0)
        val deleted = InboxSnapshot(listOf(account(0), account(1, foreign)))
        assertTrue(readerMailboxLetters(deleted, scope, keepIdentity = current.identity).isEmpty())
    }

    @Test
    fun removedMailboxDoesNotFollowUiFallbackToAllMailboxes() {
        val current = mail(0, 1, 10)
        val foreign = mail(1, 1, 20)
        val snapshot = InboxSnapshot(listOf(account(0, current), account(1, foreign)))
        val scope = captureReaderMailboxScope(snapshot.accounts, 0)
        val removed = InboxSnapshot(listOf(account(1, foreign)))
        assertEquals(-1, validMailboxScope(removed.accounts, 0))
        assertTrue(readerMailboxLetters(removed, scope, keepIdentity = current.identity).isEmpty())
    }

    @Test
    fun invalidScopeAtEntryNeverMeansAllMailboxes() {
        val snapshot = InboxSnapshot(listOf(account(1, mail(1, 1, 20))))
        assertTrue(readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, 0)).isEmpty())
        assertTrue(readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, -2)).isEmpty())
    }

    @Test
    fun reusedSlotWithNewGenerationCannotRetainCurrentEvenWhenIdentityAndSourceMatch() {
        val current = mail(0, 1, 10)
        val old = account(0, current)
        val scope = captureReaderMailboxScope(listOf(old), 0)
        val replaced = InboxSnapshot(listOf(old.copy(generation = "replacement-generation")))
        assertTrue(readerMailboxLetters(replaced, scope, keepIdentity = current.identity).isEmpty())
        assertTrue(readerMailboxLetters(replaced, scope, emptySet(), current.identity).isEmpty())
    }

    @Test
    fun reusedSlotWithDifferentAddressOrProtocolCannotRetainCurrent() {
        val current = mail(0, 1, 10)
        val old = account(0, current)
        val scope = captureReaderMailboxScope(listOf(old), 0)
        assertTrue(readerMailboxLetters(InboxSnapshot(listOf(old.copy(address = "new@example.com"))), scope).isEmpty())
        assertTrue(readerMailboxLetters(InboxSnapshot(listOf(old.copy(oauth = true))), scope).isEmpty())
    }

    @Test
    fun allMailboxVisitDropsReplacedAccountButNotUnchangedOtherMailbox() {
        val a = mail(0, 1, 20)
        val b = mail(1, 1, 10)
        val oldA = account(0, a)
        val oldB = account(1, b)
        val scope = captureReaderMailboxScope(listOf(oldA, oldB), -1)
        val replaced = InboxSnapshot(listOf(oldA.copy(generation = "new"), oldB))
        val result = readerMailboxLetters(replaced, scope, keepIdentity = a.identity)
        assertEquals(listOf(b), result)
        // The existing reader startIndex gate must find no current anchor, not b.
        assertEquals(-1, result.indexOfFirst { it.identity == a.identity })
    }

    @Test
    fun sameOwnerFlagAndBodyUpdatesKeepScopeAndReuseMailWithoutBodyTransformation() {
        val current = mail(0, 1, 10)
        val old = account(0, current)
        val scope = captureReaderMailboxScope(listOf(old), 0)
        val updated = current.copy(unread = false, body = "<body>unchanged source</body>", html = "<p>HTML</p>")
        val snapshot = InboxSnapshot(listOf(old.copy(messages = listOf(updated), last = 123L, more = true)))
        assertSame(updated, readerMailboxLetters(snapshot, scope).single())
    }

    @Test
    fun ordinaryMailboxScopeDoesNotAddUnreadStarSubjectOrSearchFilters() {
        val read = mail(0, 1, 30).copy(unread = false)
        val starred = mail(0, 2, 20).copy(star = true, title = "different subject")
        val ordinary = mail(0, 3, 10)
        val snapshot = InboxSnapshot(listOf(account(0, read, starred, ordinary)))
        assertEquals(listOf(read, starred, ordinary), readerMailboxLetters(snapshot, captureReaderMailboxScope(snapshot.accounts, 0)))
    }
}
