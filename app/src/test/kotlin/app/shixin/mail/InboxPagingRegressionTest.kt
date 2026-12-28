package app.shixin.mail

import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun InboxPageData.testIdentities(): List<Long> =
    groups.values.flatten().flatMap { it.mails }.map { it.identity }

private fun fixedInboxNow(): Long = Calendar.getInstance().apply {
    clear()
    set(2026, Calendar.DECEMBER, 28, 12, 0, 0)
}.timeInMillis

class InboxPagingRegressionTest {
    @Test
    fun orderedLettersAndSnapshotFilterStableTimeDescendingAcrossAccounts() {
        val now = fixedInboxNow()
        val o1 = Letter(1L, "A <a@example.com>", "A1", now - 2000, false, false, "a1", slot = 0)
        val o2 = Letter(2L, "B <b@example.com>", "A2", now - 1000, false, false, "a2", slot = 0)
        val o6 = Letter(3L, "C <c@example.com>", "A3", now - 2000, false, false, "a3", slot = 0)
        val o3 = Letter(1L, "D <d@example.com>", "B1", now - 1000, true, false, "b1", slot = 1)
        val o4 = Letter(2L, "E <e@example.com>", "B2", now - 2000, false, true, "b2", slot = 1)
        val o5 = Letter(1L, "F <f@example.com>", "C1", now - 2000, false, false, "c1", slot = 2)
        val orderAccounts = listOf(
            Account(0, "a@example.com", false, 0, listOf(o1, o2, o6)),
            Account(1, "b@example.com", false, 0, listOf(o3, o4)),
            Account(2, "c@example.com", false, 0, listOf(o5))
        )
        val ordered = orderedInboxLetters(orderAccounts)
        val expectedOrder = listOf(o2.identity, o3.identity, o1.identity, o6.identity, o4.identity, o5.identity)
        assertEquals(expectedOrder, ordered.map { it.identity })
        assertEquals(ordered.size, ordered.map { it.identity }.distinct().size)
        val orderSnap = InboxSnapshot(orderAccounts)
        assertEquals(ordered, orderSnap.letters)
        assertEquals(ordered, orderSnap.lettersFor(-1))
        assertEquals(listOf(o2.identity, o1.identity, o6.identity), orderSnap.lettersFor(0).map { it.identity })
        assertEquals(listOf(o3.identity, o4.identity), orderSnap.lettersFor(1).map { it.identity })
        assertEquals(listOf(o5.identity), orderSnap.lettersFor(2).map { it.identity })
        assertTrue(orderSnap.lettersFor(9).isEmpty())
    }

    @Test
    fun localInboxPagerPagesIdempotentlyAndRejectsInvalidPageSize() {
        val now = fixedInboxNow()
        val mails = (1..5).map { i ->
            Letter(
                uid = i.toLong(),
                from = "Sender $i <s$i@example.com>",
                title = "Mail $i",
                time = now - i * 1000L,
                unread = i % 2 == 0,
                star = false,
                body = "body $i"
            )
        }
        val pager = LocalInboxPager(mails, 0, ContactBook(), false, 2, now)
        val p1 = pager.ensurePages(1)
        assertTrue(p1.loadedPages == 1 && p1.loadedMails == 2 && p1.totalMails == 5 && p1.hasMore)
        assertTrue(pager.loadedPages == 1 && pager.loadedMails == 2 && pager.totalMails == 5 && pager.hasMore)
        assertEquals(mails.take(2).map { it.identity }, p1.testIdentities())
        val p2 = pager.ensurePages(2)
        assertTrue(p2.loadedPages == 2 && p2.loadedMails == 4 && p2.totalMails == 5 && p2.hasMore)
        assertEquals(mails.take(4).map { it.identity }, p2.testIdentities())
        val p3 = pager.ensurePages(3)
        assertTrue(p3.loadedPages == 3 && p3.loadedMails == 5 && p3.totalMails == 5 && !p3.hasMore)
        assertEquals(mails.map { it.identity }, p3.testIdentities())
        val p4 = pager.ensurePages(4)
        assertTrue(p4.loadedPages == 3 && p4.loadedMails == 5 && p4.totalMails == 5 && !p4.hasMore)
        val p10 = pager.ensurePages(10)
        assertTrue(p10.loadedPages == 3 && p10.loadedMails == 5 && p10.totalMails == 5 && !p10.hasMore)
        assertEquals(mails.map { it.identity }, p10.testIdentities())
        assertEquals(5, p10.testIdentities().distinct().size)
        assertTrue(runCatching { LocalInboxPager(mails, 0, ContactBook(), false, 0, now) }.isFailure)
        assertTrue(runCatching { LocalInboxPager(mails, 0, ContactBook(), false, -2, now) }.isFailure)
    }

    @Test
    fun inboxPreloadDueBoundaries() {
        assertFalse(inboxPreloadDue(0, 0))
        assertFalse(inboxPreloadDue(-1, 0))
        assertFalse(inboxPreloadDue(5, 0))
        assertFalse(inboxPreloadDue(-1, 10))
        assertFalse(inboxPreloadDue(-5, 10))
        assertFalse(inboxPreloadDue(1, 10))
        assertTrue(inboxPreloadDue(2, 10))
        assertTrue(inboxPreloadDue(3, 10))
        assertTrue(inboxPreloadDue(9, 10))
        assertTrue(inboxPreloadDue(4, 5))
        assertTrue(inboxPreloadDue(0, 8))
        assertTrue(inboxPreloadDue(1, 3, threshold = 2))
        assertFalse(inboxPreloadDue(0, 3, threshold = 2))
        assertFalse(inboxPreloadDue(0, 10, threshold = 0))
        assertFalse(inboxPreloadDue(8, 10, threshold = 0))
        assertFalse(inboxPreloadDue(8, 10, threshold = -2))
        assertTrue(inboxPreloadDue(4, 5, threshold = 0))
        assertTrue(inboxPreloadDue(4, 5, threshold = -3))
    }

    @Test
    fun vipFilterRunsBeforePagingAndSubjectAggregation() {
        val now = fixedInboxNow()
        val vipBook = ContactBook(people = listOf(
            SavedContact(name = "Alice VIP", emails = listOf("Alice@Example.com", "ALIAS@Example.org"), vip = true),
            SavedContact(name = "Bob", emails = listOf("bob@example.com")),
            SavedContact(name = "Former", emails = listOf("former@example.com"), vip = false)
        ))
        val v1 = Letter(1L, "Alice <alice@example.com>", "Re: Project Sync", now - 1000, false, true, "vip body 1", slot = 0)
        val v2 = Letter(2L, "Bob <bob@example.com>", "Project Sync", now - 2000, true, true, "non vip body", slot = 0)
        val v3 = Letter(3L, "Alias <alias@example.org>", "回复：Project Sync", now - 3000, true, false, "vip body 3", slot = 1)
        val v4 = Letter(4L, "Lookalike <alice@example.com.evil>", "Project Sync", now - 4000, false, true, "forged body", slot = 0)
        val v5 = Letter(5L, "Alice <alice@example.com>", "Project Sync", now - 5000, false, false, "vip body 5", slot = 0)
        val v6 = Letter(6L, "Former <former@example.com>", "Other", now - 6000, true, false, "non vip former", slot = 2)
        val vipFilter = checkNotNull(MailTab.VIP.inboxFilter)
        assertEquals(3, vipFilter)
        val vipPager = LocalInboxPager(listOf(v1, v2, v3, v4, v5, v6), vipFilter, vipBook, true, 2, now)
        assertEquals(listOf(v1.identity, v3.identity, v5.identity), vipPager.filteredLetters().map { it.identity })
        val vipPage1 = vipPager.ensurePages(1)
        assertTrue(vipPage1.loadedPages == 1 && vipPage1.loadedMails == 2 && vipPage1.totalMails == 3 && vipPage1.hasMore)
        val vipThreads1 = vipPage1.groups.values.flatten()
        assertTrue(vipThreads1.size == 1 && vipThreads1.single().key == "t:project sync")
        assertEquals(listOf(v1.identity, v3.identity), vipThreads1.single().mails.map { it.identity })
        assertTrue(vipThreads1.single().mails.none { it.uid in setOf(2L, 4L, 6L) })
        val vipRows = vipPager.threadRows(subjectKey("Re: Project Sync"))
        assertEquals(listOf(v1.identity, v3.identity, v5.identity), vipRows.map { it.mail.identity })
        assertTrue(vipRows.none { it.mail.uid in setOf(2L, 4L, 6L) })
        val vipPage2 = vipPager.ensurePages(2)
        assertTrue(vipPage2.loadedPages == 2 && vipPage2.loadedMails == 3 && vipPage2.totalMails == 3 && !vipPage2.hasMore)
        val vipThreads2 = vipPage2.groups.values.flatten()
        assertEquals(1, vipThreads2.size)
        val vipThread = vipThreads2.single()
        assertTrue(vipThread.key == "t:project sync" && vipThread.count == 3 && vipThread.latest.mail === v1)
        assertEquals(listOf(v1.identity, v3.identity, v5.identity), vipThread.mails.map { it.identity })
        assertEquals(3, vipThread.mails.map { it.identity }.distinct().size)
        assertTrue(vipThread.mails.none { it.uid in setOf(2L, 4L, 6L) })
        assertEquals(
            listOf(v1.identity, v3.identity, v5.identity),
            vipPager.threadRows(subjectKey("Re: Project Sync")).map { it.mail.identity }
        )
    }

    @Test
    fun subjectAggregationAcrossPagesPrefixesAndEmptySubjects() {
        val now = fixedInboxNow()
        val s1 = Letter(1L, "A <a@example.com>", "Re: Weekly Report", now - 1000, false, false, "b1", slot = 0)
        val s2 = Letter(2L, "B <b@example.com>", "Other", now - 2000, false, false, "b2", slot = 0)
        val s3 = Letter(3L, "C <c@example.com>", "回复：Weekly Report", now - 3000, true, false, "b3", slot = 1)
        val s4 = Letter(4L, "D <d@example.com>", "", now - 4000, false, false, "b4", slot = 0)
        val s5 = Letter(5L, "E <e@example.com>", "  ", now - 5000, false, false, "b5", slot = 0)
        val s6 = Letter(6L, "F <f@example.com>", "FW: weekly report", now - 6000, false, true, "b6", slot = 1)
        val aggPager = LocalInboxPager(listOf(s1, s2, s3, s4, s5, s6), 0, ContactBook(), true, 2, now)
        val aggPartial = aggPager.ensurePages(1)
        val partialWeekly = aggPartial.groups.values.flatten().single { it.key == "t:weekly report" }
        assertTrue(partialWeekly.count == 1 && partialWeekly.mails.single().identity == s1.identity)
        val aggFull = aggPager.ensurePages(3)
        assertTrue(aggFull.loadedPages == 3 && aggFull.loadedMails == 6 && aggFull.totalMails == 6 && !aggFull.hasMore)
        val aggThreads = aggFull.groups.values.flatten()
        val weekly = aggThreads.single { it.key == "t:weekly report" }
        assertEquals(listOf(s1.identity, s3.identity, s6.identity), weekly.mails.map { it.identity })
        assertEquals(3, weekly.mails.map { it.identity }.distinct().size)
        assertTrue(weekly.count == 3 && weekly.latest.mail === s1)
        assertEquals(4, aggThreads.size)
        val empty4 = aggThreads.single { it.key == "m:${s4.identity}" }
        val empty5 = aggThreads.single { it.key == "m:${s5.identity}" }
        assertTrue(!empty4.isThread && empty4.mails.single().identity == s4.identity)
        assertTrue(!empty5.isThread && empty5.mails.single().identity == s5.identity)
        assertTrue(empty4.key != empty5.key)
        assertEquals(6, aggThreads.flatMap { it.mails }.map { it.identity }.distinct().size)
    }

    @Test
    fun updateSourceKeepsLoadedPagesReusesRowsAndHandlesFlagsDeleteAndAdd() {
        val now = fixedInboxNow()
        val u1 = Letter(1L, "A <a@example.com>", "First", now - 1000, true, false, "body one", slot = 0)
        val u2 = Letter(2L, "B <b@example.com>", "Second", now - 2000, false, true, "body two", slot = 0)
        val u3 = Letter(3L, "C <c@example.com>", "Third", now - 3000, false, false, "body three", slot = 0)
        val u4 = Letter(4L, "D <d@example.com>", "Fourth", now - 4000, true, false, "body four", slot = 0)
        val u5 = Letter(5L, "E <e@example.com>", "Fifth", now - 5000, false, false, "body five", slot = 0)
        val updatePager = LocalInboxPager(listOf(u1, u2, u3, u4, u5), 0, ContactBook(), false, 2, now)
        val firstPage = updatePager.ensurePages(2)
        val initialRows = firstPage.groups.values.flatten().map { it.latest }
        assertEquals(listOf(u1.identity, u2.identity, u3.identity, u4.identity), initialRows.map { it.mail.identity })
        assertTrue(firstPage.loadedPages == 2 && firstPage.loadedMails == 4 && firstPage.totalMails == 5)
        val sameSource = updatePager.updateSource(listOf(u1, u2, u3, u4, u5))
        assertTrue(sameSource.loadedPages == 2 && sameSource.loadedMails == 4 && sameSource.totalMails == 5 && sameSource.hasMore)
        val sameRows = sameSource.groups.values.flatten().map { it.latest }
        assertEquals(4, sameRows.size)
        for (i in 0 until 4) assertSame(initialRows[i], sameRows[i])
        val flagsChanged = u2.copy(unread = true, star = false)
        assertTrue(flagsChanged.sameContent(u2) && flagsChanged != u2)
        val flagUpdate = updatePager.updateSource(listOf(u1, flagsChanged, u3, u4, u5))
        assertTrue(flagUpdate.loadedPages == 2 && flagUpdate.loadedMails == 4 && flagUpdate.totalMails == 5)
        val flagRows = flagUpdate.groups.values.flatten().map { it.latest }
        assertEquals(4, flagRows.size)
        assertSame(initialRows[0], flagRows[0])
        assertNotSame(initialRows[1], flagRows[1])
        assertSame(flagsChanged, flagRows[1].mail)
        assertTrue(flagRows[1].mail.unread && !flagRows[1].mail.star)
        assertSame(initialRows[1].snippet, flagRows[1].snippet)
        assertSame(initialRows[1].subject, flagRows[1].subject)
        assertSame(initialRows[2], flagRows[2])
        assertSame(initialRows[3], flagRows[3])
        val added = Letter(6L, "F <f@example.com>", "Inserted", now - 1500, false, false, "body six", slot = 0)
        val afterUpdate = updatePager.updateSource(listOf(u1, added, u3, u4, u5))
        assertTrue(afterUpdate.loadedPages == 2 && afterUpdate.loadedMails == 4 && afterUpdate.totalMails == 5 && afterUpdate.hasMore)
        val afterRows = afterUpdate.groups.values.flatten().map { it.latest }
        assertEquals(listOf(u1.identity, added.identity, u3.identity, u4.identity), afterRows.map { it.mail.identity })
        assertTrue(afterRows.none { it.mail.identity == u2.identity })
        assertSame(initialRows[0], afterRows[0])
        assertSame(added, afterRows[1].mail)
        assertSame(initialRows[2], afterRows[2])
        assertSame(initialRows[3], afterRows[3])
        val afterAll = updatePager.ensurePages(3)
        assertTrue(afterAll.loadedPages == 3 && afterAll.loadedMails == 5 && afterAll.totalMails == 5 && !afterAll.hasMore)
        assertEquals(
            listOf(u1.identity, added.identity, u3.identity, u4.identity, u5.identity),
            afterAll.testIdentities()
        )
        assertTrue(afterAll.testIdentities().none { it == u2.identity })
    }

    private fun snapshotFixture(): Triple<InboxSnapshot, List<InboxRow>, List<Letter>> {
        val now = fixedInboxNow()
        val n1 = Letter(1L, "Alice <alice@example.com>", "One", now - 1000, true, false, "body one", slot = 0)
        val n2 = Letter(2L, "Bob <bob@example.com>", "Two", now - 2000, false, true, "body two", slot = 0)
        val n3 = Letter(1L, "Carol <carol@example.com>", "Three", now - 3000, true, false, "body three", slot = 1)
        val n4 = Letter(2L, "Dan <dan@example.com>", "Four", now - 4000, false, false, "body four", slot = 1)
        val acc0 = Account(0, "first@example.com", false, 0, listOf(n1, n2))
        val acc1 = Account(1, "second@example.com", false, 0, listOf(n3, n4))
        val snap = InboxSnapshot(listOf(acc0, acc1))
        return Triple(snap, snap.rowsFor(-1), listOf(n1, n2, n3, n4))
    }

    @Test
    fun inboxSnapshotMaterializesLettersAndReusesRows() {
        val (snap, snapRows, expectedLetters) = snapshotFixture()
        assertEquals(expectedLetters, snap.letters)
        assertEquals(expectedLetters, snap.lettersFor(-1))
        assertEquals(expectedLetters.take(2), snap.lettersFor(0))
        assertEquals(expectedLetters.drop(2), snap.lettersFor(1))
        assertTrue(snap.lettersFor(2).isEmpty())
        assertSame(snapRows, snap.rowsFor(-1))
        assertEquals(expectedLetters, snapRows.map { it.mail })
        assertEquals(expectedLetters.take(2), snap.rowsFor(0).map { it.mail })
        assertEquals(expectedLetters.drop(2), snap.rowsFor(1).map { it.mail })
        assertSame(snapRows[0], snap.rowsFor(0)[0])
        assertSame(snapRows[2], snap.rowsFor(1)[0])
    }

    @Test
    fun inboxSnapshotOptimisticBatchReadStarAndTrash() {
        val (snap, snapRows, expectedLetters) = snapshotFixture()
        val n1 = expectedLetters[0]
        val n2 = expectedLetters[1]
        val n3 = expectedLetters[2]
        val n4 = expectedLetters[3]
        val readSnap = snap.optimisticBatch(listOf(n1), BatchAction.READ)
        assertEquals(expectedLetters.map { it.identity }, readSnap.letters.map { it.identity })
        assertTrue(!readSnap.letters.first().unread && !readSnap.letters.first().star)
        assertFalse(readSnap.rowsFor(-1).first().mail.unread)
        assertSame(snapRows[1], readSnap.rowsFor(-1)[1])
        val starSnap = snap.optimisticBatch(listOf(n4), BatchAction.STAR)
        assertEquals(expectedLetters.map { it.identity }, starSnap.letters.map { it.identity })
        assertTrue(starSnap.letters.last().star)
        assertTrue(starSnap.rowsFor(1).last().mail.star)
        assertSame(snapRows[0], starSnap.rowsFor(-1)[0])
        val trashSnap = snap.optimisticBatch(listOf(n2, n3), BatchAction.TRASH)
        assertEquals(listOf(n1.identity, n4.identity), trashSnap.letters.map { it.identity })
        assertEquals(listOf(n1.identity, n4.identity), trashSnap.rowsFor(-1).map { it.mail.identity })
        assertEquals(listOf(n1.identity), trashSnap.rowsFor(0).map { it.mail.identity })
        assertEquals(listOf(n4.identity), trashSnap.rowsFor(1).map { it.mail.identity })
        assertSame(snapRows[0], trashSnap.rowsFor(-1)[0])
        assertSame(snapRows[3], trashSnap.rowsFor(-1)[1])
        assertEquals(listOf(n1.identity), trashSnap.accounts[0].messages.map { it.identity })
        assertEquals(listOf(n4.identity), trashSnap.accounts[1].messages.map { it.identity })
    }

    @Test
    fun inboxSnapshotWithUpdatedAddsAndFlagsWithoutBreakingReuse() {
        val (snap, snapRows, expectedLetters) = snapshotFixture()
        val now = fixedInboxNow()
        val n1 = expectedLetters[0]
        val n2 = expectedLetters[1]
        val n3 = expectedLetters[2]
        val n4 = expectedLetters[3]
        val n5 = Letter(3L, "Eve <eve@example.com>", "Five", now, true, false, "body five", slot = 0)
        val addedSnap = snap.withUpdated(n5)
        assertEquals(
            listOf(n5.identity, n1.identity, n2.identity, n3.identity, n4.identity),
            addedSnap.lettersFor(-1).map { it.identity }
        )
        assertEquals(
            listOf(n5.identity, n1.identity, n2.identity),
            addedSnap.lettersFor(0).map { it.identity }
        )
        assertTrue(addedSnap.lettersFor(-1).first() == n5 && addedSnap.lettersFor(-1).first().unread)
        assertEquals(
            listOf(n5.identity, n1.identity, n2.identity, n3.identity, n4.identity),
            addedSnap.rowsFor(-1).map { it.mail.identity }
        )
        assertEquals(
            listOf(n5.identity, n1.identity, n2.identity),
            addedSnap.rowsFor(0).map { it.mail.identity }
        )
        val flaggedSnap = snap.withUpdated(n1.copy(unread = false, star = true))
        assertEquals(expectedLetters.map { it.identity }, flaggedSnap.letters.map { it.identity })
        assertTrue(!flaggedSnap.letters.first().unread && flaggedSnap.letters.first().star)
        val flaggedRow = flaggedSnap.rowsFor(-1).first()
        assertTrue(!flaggedRow.mail.unread && flaggedRow.mail.star)
        assertSame(snapRows[0].snippet, flaggedRow.snippet)
        assertSame(snapRows[0].subject, flaggedRow.subject)
        assertSame(snapRows[1], flaggedSnap.rowsFor(-1)[1])
    }

    @Test
    fun inboxSnapshotReloadedReusesUnchangedRowsAndUpdatesChangedOnes() {
        val (snap, snapRows, expectedLetters) = snapshotFixture()
        val now = fixedInboxNow()
        val n1 = expectedLetters[0]
        val n2 = expectedLetters[1]
        val n3 = expectedLetters[2]
        val n4 = expectedLetters[3]
        val acc0 = Account(0, "first@example.com", false, 0, listOf(n1, n2))
        val acc1 = Account(1, "second@example.com", false, 0, listOf(n3, n4))
        val reloadSame = snap.reloaded(listOf(acc0, acc1))
        assertEquals(expectedLetters, reloadSame.letters)
        assertSame(snapRows, reloadSame.rowsFor(-1))
        val changedN2 = n2.copy(unread = true)
        val editedReload = snap.reloaded(listOf(acc0.copy(messages = listOf(n1, changedN2)), acc1))
        val editedRows = editedReload.rowsFor(-1)
        assertEquals(4, editedRows.size)
        assertSame(snapRows[0], editedRows[0])
        assertNotSame(snapRows[1], editedRows[1])
        assertSame(changedN2, editedRows[1].mail)
        assertTrue(editedRows[1].mail.unread && editedRows[1].mail.star)
        assertSame(snapRows[1].snippet, editedRows[1].snippet)
        assertSame(snapRows[1].subject, editedRows[1].subject)
        assertSame(snapRows[2], editedRows[2])
        assertSame(snapRows[3], editedRows[3])
        assertSame(changedN2, editedReload.letters[1])
        val n6 = Letter(3L, "Fay <fay@example.com>", "Six", now - 500, false, false, "body six", slot = 1)
        val addedReload = snap.reloaded(listOf(acc0, acc1.copy(messages = acc1.messages + n6)))
        val addedReloadRows = addedReload.rowsFor(-1)
        assertEquals(5, addedReloadRows.size)
        assertEquals(n6.identity, addedReloadRows.first().mail.identity)
        val addedById = addedReloadRows.associateBy { it.mail.identity }
        assertSame(snapRows[0], addedById.getValue(n1.identity))
        assertSame(snapRows[1], addedById.getValue(n2.identity))
        assertSame(snapRows[2], addedById.getValue(n3.identity))
        assertSame(snapRows[3], addedById.getValue(n4.identity))
    }
}
