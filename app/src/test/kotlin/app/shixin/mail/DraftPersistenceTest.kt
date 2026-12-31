package app.shixin.mail

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftPersistenceTest {
    // Only the vault's row operations and transactional rollback are simulated.
    private class Rows : DraftRows {
        val data = mutableMapOf<Triple<String, String, String>, String>()
        var transactions = 0
        var beforeCommit: () -> Unit = {}

        override fun <T> atomic(action: () -> T): T {
            transactions++
            val before = data.toMap()
            try {
                val result = action()
                beforeCommit()
                return result
            } catch (error: Throwable) {
                data.clear()
                data.putAll(before)
                throw error
            }
        }

        override fun read(owner: String, kind: String, ref: String) = data[Triple(owner, kind, ref)]
        override fun write(owner: String, kind: String, ref: String, value: String) {
            data[Triple(owner, kind, ref)] = value
        }
        override fun delete(owner: String, kind: String, ref: String) {
            val _ = data.remove(Triple(owner, kind, ref))
        }
        override fun removeKind(owner: String, kind: String) {
            val _ = data.keys.removeAll { it.first == owner && it.second == kind }
        }
        override fun hasRows(owner: String, kind: String) = data.keys.any { it.first == owner && it.second == kind }
    }

    private val a = Account(0, "a@example.org", false, 0L, emptyList(), generation = "first")
    private val b = a.copy(slot = 1, address = "b@example.org", oauth = true, generation = "second")
    private val c = a.copy(slot = 2, address = "c@example.org", generation = "third")
    private val accounts = listOf(a, b, c)
    private fun file(bytes: ByteArray) = MailFile(FileSpec("同名.bin", "application/octet-stream", bytes.size), bytes)
    private val keep = file(ByteArray(192 * 1024 + 7) { (it % 239).toByte() })
    private val remove = file(byteArrayOf(1, 2))
    private val add = file(byteArrayOf(4, -1, 8))
    private val original = Draft(to = "user@example.org", subject = "原件", body = "未修改", files = listOf(keep.spec, remove.spec))
    private val edited = original.copy(body = "已修改", files = listOf(keep.spec, add.spec))
    private val rows = Rows()
    private val opened = DraftPersistence(EditDraft(a, Draft(id = original.id)))
        .changeFiles(listOf(keep, remove), null).persist(rows, a, original) { accounts }
    private val editing = opened.changeFiles(listOf(add), remove.spec)

    private fun DraftPersistence.choose(target: Account) = checkNotNull(select(target, accounts))
    private fun DraftPersistence.save(snapshot: Draft = edited) = persist(rows, sender, snapshot) { accounts }
    private fun read(account: Account): Draft? = rows.read(account.owner, LocalVault.DRAFT, original.id)
        ?.let { parseDraft(original.id, it) }

    private fun assertStored(account: Account, expected: Draft) {
        assertEquals(expected, read(account))
        val files = rows.loadDraftFiles(account, expected)
        assertEquals(listOf(keep.spec, add.spec), files.map { it.spec })
        assertArrayEquals(keep.bytes, files[0].bytes)
        assertArrayEquals(add.bytes, files[1].bytes)
        assertEquals(3, rows.data.keys.count { it.first == account.owner && it.second == expected.fileKind })
        assertNull(rows.read(account.owner, expected.fileKind, "${remove.spec.id}.0"))
    }

    @Test fun selectingAndDiscardingEditsOrClearingTheFormNeverTouchesTheOriginal() {
        val before = rows.data.toMap()
        val start = DraftPersistence(EditDraft(a, checkNotNull(read(a)), persisted = true))
        val selected = start.changeFiles(listOf(add), remove.spec).choose(b)
        assertEquals(b, selected.sender)
        assertSame(start.saved, selected.saved)
        val back = selected.choose(c).choose(a)
        assertSame(start.saved, back.saved)
        assertSame(add, back.pending.single())
        val cleared = back.changeFiles(emptyList(), add.spec).choose(b)
        assertTrue(cleared.pending.isEmpty())
        val _ = assertThrows(IllegalArgumentException::class.java) { val _ = cleared.save(Draft(id = original.id)) }
        assertEquals(1, rows.transactions)
        assertEquals(before, rows.data)
        assertArrayEquals(remove.bytes, rows.loadDraftFiles(a, original).last().bytes)
    }

    @Test fun onlyFinalSenderGetsOneCommitWithRetainedAndNewBlocks() {
        val saved = editing.choose(b).choose(c).save()
        assertEquals(2, rows.transactions)
        assertEquals(EditDraft(c, edited, persisted = true), saved.saved)
        assertTrue(saved.pending.isEmpty())
        assertTrue(rows.data.keys.all { it.first == c.owner })
        assertStored(c, edited)
    }

    @Test fun switchingBackCommitsAgainstOriginalFilesAndRemovesOnlyDroppedBlocks() {
        val saved = editing.choose(b).choose(a).save()
        assertEquals(a, saved.saved?.account)
        assertTrue(rows.data.keys.all { it.first == a.owner })
        assertStored(a, edited)
    }

    @Test fun newDraftDoesNotDependOnInitialMailboxOrMoveItsSameIdDraft() {
        val fresh = DraftPersistence(EditDraft(a, edited)).changeFiles(listOf(keep, add), null).choose(b)
        assertNull(fresh.saved)
        val _ = assertThrows(IllegalStateException::class.java) {
            val _ = fresh.prepareDelivery(rows, b, edited) { accounts }
        }
        val saved = fresh.persist(rows, b, edited) { listOf(b) }
        assertEquals(b, saved.saved?.account)
        assertEquals(original, read(a))
        assertStored(b, edited)
    }

    @Test fun authorizationCancellationAndFailedSendBothAdvanceTheNextMoveBaseline() {
        val canceled = editing.choose(b).save()
        assertStored(b, edited)
        val retried = canceled.choose(a).choose(c).save()
        assertNull(read(b))
        val ready = retried.prepareDelivery(rows, c, edited) { accounts }
        assertArrayEquals(keep.bytes, ready.files.first().bytes)
        assertArrayEquals(add.bytes, ready.files.last().bytes)
        val uncertain = edited.copy(uncertain = true)
        assertEquals(uncertain, ready.marked.saved?.draft)
        assertStored(c, uncertain)
        val afterFailure = uncertain.copy(subject = "已核对")
        val _ = ready.marked.choose(a).save(afterFailure)
        assertNull(read(c))
        assertStored(a, afterFailure)
    }

    private fun PreparedDelivery.clear(live: List<Account> = accounts) =
        clearAccepted(rows, { live }) { owner, clear ->
            assertEquals(saved.account, owner)
            clear()
        }

    @Test fun acceptanceRemovesOnlyTheExactMarkedVersionAndItsBlocksInOneTransaction() {
        val saved = editing.choose(b).save()
        val ready = saved.prepareDelivery(rows, b, edited) { accounts }
        val marked = edited.copy(uncertain = true)
        assertEquals(marked, read(b))
        // Compare parsed drafts, not JSON formatting. The same id elsewhere is independent.
        rows.write(b.owner, LocalVault.DRAFT, edited.id, JSONObject(marked.serialize()).toString(2))
        val _ = DraftPersistence(EditDraft(c, edited)).changeFiles(listOf(keep, add), null).save(marked)
        val count = rows.transactions
        var locked = false
        rows.beforeCommit = {
            assertTrue(locked)
            assertNull(read(b))
            assertFalse(rows.hasRows(b.owner, edited.fileKind))
        }
        assertTrue(ready.clearAccepted(rows, { accounts }) { target, clear ->
            assertEquals(b, target)
            assertEquals(count, rows.transactions)
            locked = true
            clear()
            locked = false
        })
        assertEquals(count + 1, rows.transactions)
        assertTrue(rows.data.keys.all { it.first == c.owner })
        assertStored(c, marked)
    }

    @Test fun acceptedSendDoesNotDeleteConcurrentEditsOrTheirNewAttachments() {
        val saved = editing.choose(b).save()
        val ready = saved.prepareDelivery(rows, b, edited) { accounts }
        val other = DraftPersistence(EditDraft(b, checkNotNull(read(b)), persisted = true))
        val newer = edited.copy(uncertain = true, body = "第二个窗口", files = listOf(keep.spec, remove.spec))
        val _ = other.changeFiles(listOf(remove), add.spec).save(newer)
        val before = rows.data.toMap()
        assertFalse(ready.clear())
        assertEquals(before, rows.data)
        assertEquals(newer, read(b))
        assertArrayEquals(remove.bytes, rows.loadDraftFiles(b, newer).last().bytes)
    }

    @Test fun acceptedSendRequiresTheMarkerEvenWhenAllOtherFieldsAreIdentical() {
        val ready = opened.prepareDelivery(rows, a, original) { accounts }
        val _ = ready.marked.save(original)
        val before = rows.data.toMap()
        assertFalse(ready.clear())
        assertEquals(before, rows.data)
        rows.delete(a.owner, LocalVault.DRAFT, original.id)
        val orphaned = rows.data.toMap()
        assertFalse(ready.clear())
        assertEquals(orphaned, rows.data)
    }

    @Test fun accountReplacementAndFailedCleanupMeanAcceptedButNotCleared() {
        val ready = opened.prepareDelivery(rows, a, original) { accounts }
        val before = rows.data.toMap()
        val count = rows.transactions
        assertFalse(ready.clearAccepted(rows, { accounts }) { _, _ -> throw SenderChangedException() })
        assertEquals(count, rows.transactions)
        assertFalse(ready.clear(listOf(a.copy(generation = "new"))))
        assertFalse(ready.clearAccepted(rows, { if (read(a) == null) emptyList() else accounts }) { _, clear -> clear() })
        assertEquals(before, rows.data)
        rows.beforeCommit = {
            assertTrue(rows.data.isEmpty())
            throw IOException("cleanup commit failed")
        }
        assertFalse(ready.clear())
        assertEquals(before, rows.data)
    }

    private fun blocked(type: Class<out Exception> = IllegalStateException::class.java, action: () -> Any) {
        val before = rows.data.toMap()
        val _ = assertThrows(type) { val _ = action() }
        assertEquals(before, rows.data)
    }

    @Test fun preparationConflictCannotMarkOrOverwriteTheNewVersion() {
        val saved = editing.choose(b).save()
        val other = DraftPersistence(EditDraft(b, checkNotNull(read(b)), persisted = true))
        val newer = edited.copy(body = "授权期间更改", files = listOf(keep.spec))
        val _ = other.changeFiles(emptyList(), add.spec).save(newer)
        // A removed attachment must not mask the version conflict.
        blocked(DraftVersionChanged::class.java) { saved.prepareDelivery(rows, b, edited) { accounts } }
        blocked { saved.save() }
        assertEquals(newer, read(b))
        assertArrayEquals(keep.bytes, rows.loadDraftFiles(b, newer).single().bytes)
    }

    @Test fun failedMarkerCommitPreservesBothPreviouslyCertainAndUncertainStates() {
        var baseline = editing
        for (uncertain in listOf(false, true)) {
            val snapshot = edited.copy(uncertain = uncertain)
            val saved = baseline.save(snapshot)
            baseline = saved
            rows.beforeCommit = {
                assertEquals(snapshot.copy(uncertain = true), read(a))
                throw IOException("marker commit failed")
            }
            blocked(IOException::class.java) { saved.prepareDelivery(rows, a, snapshot) { accounts } }
            assertStored(a, snapshot)
            rows.beforeCommit = {}
        }
    }

    @Test fun unavailableAttachmentOrStaleSenderCannotCreateANewMarker() {
        val saved = editing.choose(b).save()
        blocked(SenderChangedException::class.java) {
            saved.choose(c).prepareDelivery(rows, b, edited) { accounts }
        }
        blocked(SenderChangedException::class.java) {
            saved.prepareDelivery(rows, b, edited) {
                if (read(b)?.uncertain == true) throw SenderChangedException()
                accounts
            }
        }
        assertStored(b, edited)
        rows.delete(b.owner, edited.fileKind, "${keep.spec.id}.1")
        blocked(FileUnavailable::class.java) { saved.prepareDelivery(rows, b, edited) { accounts } }
        assertEquals(edited, read(b))
    }

    @Test fun missingOrReplacedSourceCannotBeResurrectedEvenWithNoRetainedFiles() {
        val textOnly = edited.copy(files = emptyList())
        rows.delete(a.owner, LocalVault.DRAFT, original.id)
        blocked { editing.choose(b).save(textOnly) }
        rows.write(a.owner, LocalVault.DRAFT, original.id, original.copy(uncertain = true).serialize())
        blocked { editing.choose(b).save() }
        blocked { editing.save() }
    }

    @Test fun conflictingDestinationDraftOrBlocksAreNeverReplaced() {
        rows.write(b.owner, LocalVault.DRAFT, edited.id, edited.copy(subject = "独立草稿").serialize())
        blocked { editing.choose(b).save() }
        rows.delete(b.owner, LocalVault.DRAFT, edited.id)
        rows.write(b.owner, edited.fileKind, "${add.spec.id}.0", "BAg=")
        blocked { editing.choose(b).save() }
    }

    @Test fun removedOrReplacedAccountsAndLateGenerationChangesFailClosed() {
        val selected = editing.choose(b)
        val replaced = b.copy(generation = "replacement")
        assertNull(editing.select(replaced, accounts))
        for (stale in listOf(listOf(b), listOf(a.copy(oauth = true), b),
            listOf(a.copy(generation = "replacement"), b), listOf(a.copy(address = c.address), b))) {
            blocked { selected.persist(rows, b, edited) { stale } }
        }
        for (stale in listOf(listOf(a), listOf(a, replaced), listOf(a, b.copy(oauth = false)))) {
            blocked(SenderChangedException::class.java) { selected.persist(rows, b, edited) { stale } }
        }
        // Invalidate the target after writing and deleting, before the transaction commits.
        blocked(SenderChangedException::class.java) {
            selected.persist(rows, b, edited) { if (read(a) == null) listOf(a, replaced) else accounts }
        }
        val info = JSONObject().put("user", b.address).put("oauth", b.oauth).put("gen", b.generation)
        assertTrue(b.matchesDraftAccount(info))
        assertFalse(replaced.matchesDraftAccount(info))
        assertFalse(b.matchesDraftAccount(info.put(SETUP_PENDING_KEY, b.generation)))
    }

    @Test fun missingSecondBlockRollsBackFirstBlockAndCannotPrepareDelivery() {
        rows.delete(a.owner, original.fileKind, "${keep.spec.id}.1")
        val selected = editing.choose(b)
        val before = rows.data.toMap()
        val _ = assertThrows(FileUnavailable::class.java) { val _ = selected.save() }
        blocked { selected.prepareDelivery(rows, b, edited) { accounts } }
        assertEquals(before, rows.data)
    }

    @Test fun commitFailureRestoresSourceAndLeavesPendingFilesForRetry() {
        val selected = editing.choose(b)
        rows.beforeCommit = {
            assertNull(read(a))
            assertStored(b, edited)
            throw IOException("commit failed")
        }
        val before = rows.data.toMap()
        val _ = assertThrows(IOException::class.java) { val _ = selected.save() }
        assertEquals(before, rows.data)
        assertSame(add, selected.pending.single())
        rows.beforeCommit = {}
        blocked { selected.prepareDelivery(rows, b, edited) { accounts } }
        val saved = selected.save()
        assertStored(b, edited)
        rows.delete(b.owner, LocalVault.DRAFT, edited.id)
        blocked { saved.prepareDelivery(rows, b, edited) { accounts } }
    }
}
