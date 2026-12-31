package app.shixin.mail

import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImapReconcileTest {
    private val meta = JSONObject().put("user", "a@example.org").put("gen", "g").put("v", 7)
    private val source = requireNotNull(imapCoverageSource(meta))
    private val coverage = ImapInboxCoverage(7, 200, 200, 181, 1, false, source = source)
    private fun row(uid: Long) = Letter(uid, "from", "subject", 1, true, false, slot = 2,
        messageId = "id", preview = "preview", rawSize = 77)
    init { val _ = meta.put(IMAP_COVERAGE_KEY, coverage.toJson()) }

    @Test fun descendingBoundedPersistentAndPaced() {
        var saved = meta
        var now = 1000L
        val calls = mutableListOf<List<Long>>()
        fun tick() {
            runImapReconcile(JSONObject(saved.toString()), 7, source, now, page = { before, limit ->
                (200L downTo 1L).filter { it < before }.take(limit).map(::row)
            }, observe = { ids ->
                val _ = calls.add(ids)
                ids.associateWith { ImapFlags(true, false) }
            }, active = {}) { checkpoint, changed, removed, _ ->
                assertTrue(changed.isEmpty() && removed.isEmpty())
                saved = mergeSyncMeta(saved, JSONObject().put(IMAP_RECONCILE_KEY, checkpoint.json()))
            }
        }
        tick(); tick()
        assertEquals(1, calls.size)
        repeat(2) { now += IMAP_RECONCILE_GAP; tick() }
        assertEquals((200L downTo 1L).toList().chunked(IMAP_RECONCILE_BATCH), calls)
        now += IMAP_RECONCILE_REST - 1
        tick()
        assertEquals(3, calls.size)
        now += 1
        tick()
        assertEquals(calls.first(), calls[3])
        assertEquals(coverage, ImapInboxCoverage.fromJson(saved.getJSONObject(IMAP_COVERAGE_KEY), 7, source))
    }

    @Test fun checkpointsStrictAndBoundToMailbox() {
        val state = ImapReconcile(7, source, 4, 200)
        fun stored(json: JSONObject) = JSONObject().put(IMAP_RECONCILE_KEY, json)
        val saved = stored(state.json())
        assertEquals(state, ImapReconcile.read(saved, 7, source))
        assertNull(ImapReconcile.read(saved, 8, source))
        assertNull(ImapReconcile.read(saved, 7, "another"))
        for ((key, bad) in listOf("version" to 2, "validity" to "7", "source" to "", "before" to 0,
            "before" to 0x100000001L, "at" to -1, "at" to 4.2)) {
            assertNull(ImapReconcile.read(stored(state.json().put(key, bad)), 7, source))
        }
    }

    @Test fun neverUseAnIncompleteOrForeignCoverage() {
        val pending = coverage.copy(high = 20)
        for (invalid in listOf(JSONObject(meta.toString()).put("v", 8),
            JSONObject(meta.toString()).put("gen", "new"),
            JSONObject(meta.toString()).put(IMAP_COVERAGE_KEY, pending.toJson()),
            JSONObject(meta.toString()).put(IMAP_COVERAGE_KEY, JSONObject()))) {
            runImapReconcile(invalid, 7, source, 5000, { _, _ -> error("read") },
                { error("observed") }, {}) { _, _, _, _ -> error("advanced") }
        }
    }

    @Test fun sparseBatchOnlyWritesChangedFlagsAndExplicitAbsence() {
        val rows = listOf(row(200), row(40), row(4).copy(body = "hot"))
        var count = 0
        runImapReconcile(meta, 7, source, 5000, { _, _ -> rows }, { ids ->
            assertEquals(listOf(200L, 40L, 4L), ids)
            mapOf(200L to ImapFlags(true, false), 4L to ImapFlags(false, true))
        }, {}) { state, changed, gone, prior ->
            count += 1
            assertEquals(listOf(row(4).copy(unread = false, star = true)), changed)
            assertEquals(listOf(row(40)), gone)
            val synced = JSONObject().put("v", 7).put(IMAP_RECONCILE_KEY, state.json())
            requireSyncRemovals(2, meta, synced, changed, gone, prior)
            val _ = assertThrows(IllegalStateException::class.java) {
                requireSyncRemovals(2, meta, synced.put("v", 8), changed, gone, prior)
            }
        }
        assertEquals(1, count)
    }

    @Test fun cancellationOrWireFailureProducesNoCommit() {
        var cancelled = false
        val _ = assertThrows(CancellationException::class.java) {
            runImapReconcile(meta, 7, source, 5000, { _, _ -> listOf(row(4)) },
                { cancelled = true; emptyMap() }, { if (cancelled) throw CancellationException() }) { _, _, _, _ -> error("commit") }
        }
        val _ = assertThrows(java.io.IOException::class.java) {
            runImapReconcile(meta, 7, source, 5000, { _, _ -> listOf(row(4)) },
                { throw java.io.IOException() }, {}) { _, _, _, _ -> error("commit") }
        }
    }

    @Test fun staleSnapshotsAndMappingChangesAbortBeforeRemoving() {
        val current = JSONObject().put("user", "a@example.org").put("oauth", true)
            .put("ids", JSONObject().put("4", "gid")).put("seq", 9)
        val mail = row(4)
        fun verify(target: JSONObject = JSONObject(current.toString()), latest: Letter = mail,
                   slot: Int = 2, rows: List<Letter> = emptyList(), gone: List<Letter> = listOf(mail)) {
            requireSyncRemovals(slot, current, target, rows, gone, mapOf(4L to latest))
        }
        verify()
        assertEquals("gid", current.getJSONObject("ids").getString("4"))
        assertEquals(9L, current.getLong("seq"))
        for (changed in listOf(mail.copy(uid = 5), mail.copy(star = true), mail.copy(messageId = "new"),
            mail.copy(preview = "updated"), mail.copy(rawSize = 90), mail.copy(body = "added"))) {
            val _ = assertThrows(IllegalStateException::class.java) { verify(latest = changed) }
        }
        val _ = assertThrows(IllegalStateException::class.java) { verify(slot = 3) }
        val _ = assertThrows(IllegalStateException::class.java) { verify(rows = listOf(mail)) }
        val _ = assertThrows(IllegalStateException::class.java) { verify(gone = listOf(mail, mail)) }
        val _ = assertThrows(IllegalStateException::class.java) { verify(JSONObject(current.toString()).put("seq", 8)) }
        val _ = assertThrows(IllegalStateException::class.java) {
            verify(JSONObject(current.toString()).put("ids", JSONObject().put("4", "other")))
        }
    }
}
