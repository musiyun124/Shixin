// JVM fault-injection checks for the production MailQueueStore and MailSyncStatusStore.
// Uses the in-memory LocalVault/Context/SharedPreferences stubs in QueueTestSupport.kt.
package app.shixin.mail

import org.json.JSONObject
import java.io.IOException
import java.security.KeyStoreException

private fun testAlert(id: String, order: Long, time: Long = 1000L + order) =
    PendingAlert(id = id, from = "Sender", subject = "Subject $id", snippet = "snippet", time = time, order = order)

private fun expectAlertStorageFailure(block: () -> Unit) {
    var failed = false
    try {
        block()
    } catch (e: AlertStorageException) {
        failed = true
    }
    check(failed) { "expected AlertStorageException" }
}

fun main() {
    val ctx = QueueTestContext()
    val vault = LocalVault.get(ctx)
    resetMailQueueStoreSingletonForTest()
    val queue = MailQueueStore.get(ctx)
    check(MailQueueStore.get(ctx) === queue)

    // 600 mails -> latest 10 individual + 590 summarized.
    val ownerA = "ownerA"
    val batch600 = (1..600).map { testAlert("i:9:$it", it.toLong()) }
    val r1 = queue.enqueuePlanned(ownerA, batch600, "imap:9:0")
    check(!r1.failed && r1.accepted == 10 && r1.summarized == 590)
    check(queue.pendingCount(ownerA) == 10)
    check(queue.summaryCount(ownerA) == 590)
    check(queue.pending(ownerA).map { it.id }.toSet() == (591..600).map { "i:9:$it" }.toSet())
    val receiptRef = fingerprint("alert-discovery", ownerA)
    val receipt1 = JSONObject(vault.raw(ownerA, "discovery_receipt", receiptRef)!!)
    check(receipt1.optString("startCursorKey") == "imap:9:0")
    check(receipt1.optJSONArray("handledIds")!!.length() == 600)

    // Same discovery key rescan must not double the summary or re-add handled mails.
    val r2 = queue.enqueuePlanned(ownerA, batch600, "imap:9:0")
    check(!r2.failed && r2.accepted == 0 && r2.summarized == 0)
    check(queue.summaryCount(ownerA) == 590)
    check(queue.pendingCount(ownerA) == 10)

    // Same key, new mails: only fresh ids are counted.
    val batch5 = (601..605).map { testAlert("i:9:$it", it.toLong()) }
    val r3 = queue.enqueuePlanned(ownerA, batch600 + batch5, "imap:9:0")
    check(!r3.failed && r3.accepted == 5 && r3.summarized == 0)
    check(queue.summaryCount(ownerA) == 590)
    check(queue.pendingCount(ownerA) == 15)
    val batch25 = (606..630).map { testAlert("i:9:$it", it.toLong()) }
    val r4 = queue.enqueuePlanned(ownerA, batch25, "imap:9:0")
    check(!r4.failed && r4.accepted == 10 && r4.summarized == 15)
    check(queue.summaryCount(ownerA) == 605)
    check(queue.pendingCount(ownerA) == 25)
    check(JSONObject(vault.raw(ownerA, "discovery_receipt", receiptRef)!!)
        .optJSONArray("handledIds")!!.length() == 630)

    // Cursor advanced to a new key: receipt is atomically replaced, not an unbounded ledger.
    val r5 = queue.enqueuePlanned(ownerA, (631..635).map { testAlert("i:9:$it", it.toLong()) }, "imap:9:630")
    check(!r5.failed && r5.accepted == 5 && r5.summarized == 0)
    val receipt2 = JSONObject(vault.raw(ownerA, "discovery_receipt", receiptRef)!!)
    check(receipt2.optString("startCursorKey") == "imap:9:630")
    check(receipt2.optJSONArray("handledIds")!!.length() == 5)
    check(queue.summaryCount(ownerA) == 605)

    // Atomic rollback on the Nth write: no partial pending, summary or receipt.
    val ownerB = "ownerB"
    val batchB = (1..25).map { testAlert("b:$it", it.toLong()) }
    vault.clearFaults()
    vault.resetCounters()
    vault.failWriteAt = 5
    val rbFail = queue.enqueuePlanned(ownerB, batchB, "imap:1:0")
    check(rbFail.failed && rbFail.accepted == 0 && rbFail.summarized == 0)
    check(queue.pendingCount(ownerB) == 0)
    check(queue.summaryCount(ownerB) == 0)
    check(vault.count(ownerB, "pending_alert") == 0)
    check(vault.count(ownerB, "alert_summary") == 0)
    check(vault.count(ownerB, "discovery_receipt") == 0)
    vault.clearFaults()
    vault.resetCounters()
    val rbOk = queue.enqueuePlanned(ownerB, batchB, "imap:1:0")
    check(!rbOk.failed && rbOk.accepted == 10 && rbOk.summarized == 15)
    check(queue.pendingCount(ownerB) == 10)
    check(queue.summaryCount(ownerB) == 15)

    // Simulated process restart: a new store instance reuses the persistent vault.
    resetMailQueueStoreSingletonForTest()
    val restarted = MailQueueStore.get(ctx)
    check(restarted !== queue)
    check(restarted.pendingCount(ownerB) == 10)
    check(restarted.summaryCount(ownerB) == 15)
    val rbAgain = restarted.enqueuePlanned(ownerB, batchB, "imap:1:0")
    check(!rbAgain.failed && rbAgain.accepted == 0 && rbAgain.summarized == 0)
    check(restarted.summaryCount(ownerB) == 15)

    // Corrupt refs are cleaned per-ref; valid entries and other owners stay untouched.
    val ownerC = "ownerC"
    val batchC = (1..5).map { testAlert("c$it", it.toLong()) }
    check(!queue.enqueuePlanned(ownerC, batchC, "imap:2:0").failed)
    val badTagRef = fingerprint("alert", ownerC, "c2")
    val truncatedRef = fingerprint("alert", ownerC, "c3")
    vault.corruptRefs.add(badTagRef)
    vault.readFailure = { _, kind, ref ->
        if (kind == "pending_alert" && ref == truncatedRef) IllegalArgumentException("truncated ciphertext") else null
    }
    val remainingC = queue.pending(ownerC)
    check(remainingC.map { it.id }.toSet() == setOf("c1", "c4", "c5"))
    check(queue.corruptRemoved(ownerC) == 2)
    check(vault.refs(ownerC, "pending_alert").size == 3)
    vault.clearFaults()
    val ownerD = "ownerD"
    check(!queue.enqueuePlanned(ownerD, listOf(testAlert("d1", 1L)), "imap:3:0").failed)
    check(queue.pendingCount(ownerD) == 1)
    check(queue.corruptRemoved(ownerC) == 2)
    check(queue.corruptRemoved(ownerD) == 0)
    check(queue.lastCorruptRemoved >= 2)

    // Transient read failure must throw instead of returning an empty queue and must not delete.
    val ownerE = "ownerE"
    val batchE = (1..3).map { testAlert("e$it", it.toLong()) }
    check(!queue.enqueuePlanned(ownerE, batchE, "imap:4:0").failed)
    val e2Ref = fingerprint("alert", ownerE, "e2")
    val deletesBefore = vault.deleteCalls
    vault.readFailure = { _, _, ref -> if (ref == e2Ref) IOException("transient storage") else null }
    expectAlertStorageFailure { queue.pending(ownerE) }
    check(vault.refs(ownerE, "pending_alert").size == 3)
    check(vault.deleteCalls == deletesBefore)
    check(queue.corruptRemoved(ownerE) == 0)
    check(queue.storageFailures(ownerE) > 0)
    vault.clearFaults()
    check(queue.pending(ownerE).size == 3)

    // Generic KeyStore failure and key invalidation are diagnostic, not mass deletion.
    vault.readFailure = { _, _, ref -> if (ref == e2Ref) KeyStoreException("keystore busy") else null }
    expectAlertStorageFailure { queue.pending(ownerE) }
    check(vault.refs(ownerE, "pending_alert").size == 3)
    vault.readFailure = { _, _, ref ->
        if (ref == e2Ref) android.security.keystore.KeyPermanentlyInvalidatedException() else null
    }
    expectAlertStorageFailure { queue.pending(ownerE) }
    check(vault.refs(ownerE, "pending_alert").size == 3)
    check(queue.corruptRemoved(ownerE) == 0)
    vault.clearFaults()

    // markNotified/removePending terminal transaction: write failure keeps pending intact.
    val ownerF = "ownerF"
    check(!queue.enqueuePlanned(ownerF, listOf(testAlert("f1", 1L), testAlert("f2", 2L)), "imap:5:0").failed)
    vault.writeFailure = { _, kind, _ -> if (kind == "notified_alert") IOException("ledger write failed") else null }
    check(!queue.markNotifiedAndRemovePending(ownerF, "f1", true))
    check(queue.pendingCount(ownerF) == 2)
    check(!queue.isNotified(ownerF, "f1"))
    check(vault.count(ownerF, "notified_alert") == 0)
    check(queue.pending(ownerF).any { it.id == "f1" })
    vault.clearFaults()
    check(queue.markNotifiedAndRemovePending(ownerF, "f1", true))
    check(queue.pendingCount(ownerF) == 1)
    check(queue.isNotified(ownerF, "f1"))
    check(vault.count(ownerF, "notified_alert") == 1)
    val f2 = queue.pending(ownerF).first { it.id == "f2" }
    vault.writeFailure = { _, kind, _ -> if (kind == "pending_alert") IOException("pending write failed") else null }
    check(!queue.putPending(ownerF, f2.copy(attempts = 3, lastError = "TRANSIENT", lastFailedAt = 123L)))
    check(queue.pending(ownerF).first { it.id == "f2" }.attempts == 0)
    vault.clearFaults()

    // Posted ledger recovery path: pending stays posted=true until ledger write succeeds.
    val ownerP = "ownerP"
    check(!queue.enqueuePlanned(ownerP, listOf(testAlert("p1", 1L)), "imap:6:0").failed)
    vault.writeFailure = { _, kind, _ -> if (kind == "notified_alert") IOException("ledger write failed") else null }
    check(!queue.markNotifiedAndRemovePending(ownerP, "p1", false))
    check(queue.pendingCount(ownerP) == 1 && !queue.pending(ownerP).single().posted)
    val p1 = queue.pending(ownerP).single()
    check(queue.putPending(ownerP, p1.copy(posted = true)))
    check(queue.pending(ownerP).single().posted)
    vault.clearFaults()
    check(queue.markNotifiedAndRemovePending(ownerP, "p1", false))
    check(queue.pendingCount(ownerP) == 0)
    check(queue.isNotified(ownerP, "p1"))

    // If posting the posted=true flag also fails, the original pending row is retained.
    val ownerP2 = "ownerP2"
    check(!queue.enqueuePlanned(ownerP2, listOf(testAlert("p2", 1L)), "imap:7:0").failed)
    vault.writeFailure = { _, kind, _ -> if (kind == "notified_alert") IOException("ledger write failed") else null }
    check(!queue.markNotifiedAndRemovePending(ownerP2, "p2", false))
    vault.writeFailure = { _, kind, _ -> if (kind == "pending_alert") IOException("posted write failed") else null }
    check(!queue.putPending(ownerP2, queue.pending(ownerP2).single().copy(posted = true)))
    check(queue.pendingCount(ownerP2) == 1)
    check(!queue.pending(ownerP2).single().posted)
    vault.clearFaults()

    // Suppression terminal clear only affects the target owner.
    val ownerG = "ownerG"
    val ownerH = "ownerH"
    check(!queue.enqueuePlanned(ownerG, (1..25).map { testAlert("g:$it", it.toLong()) }, "imap:8:0").failed)
    check(!queue.enqueuePlanned(ownerH, (1..5).map { testAlert("h:$it", it.toLong()) }, "imap:9:0").failed)
    for (entry in queue.pending(ownerG)) {
        check(queue.markNotifiedAndRemovePending(ownerG, entry.id, true))
    }
    check(queue.clearSummary(ownerG))
    check(queue.pendingCount(ownerG) == 0 && queue.summaryCount(ownerG) == 0)
    check(queue.pendingCount(ownerH) == 5)
    check(queue.pending(ownerH).map { it.id }.toSet() == (1..5).map { "h:$it" }.toSet())

    // Oversized discovery receipt rolls back and reports failed (cursor stays uncommitted).
    val ownerI = "ownerI"
    val hugeIds = (1..32000).map { "i:9:" + it.toString().padStart(24, '0') }
    val huge = hugeIds.mapIndexed { i, id -> testAlert(id, (i + 1).toLong()) }
    val rHuge = queue.enqueuePlanned(ownerI, huge, "imap:9:0")
    check(rHuge.failed && rHuge.accepted == 0 && rHuge.summarized == 0)
    check(queue.pendingCount(ownerI) == 0)
    check(queue.summaryCount(ownerI) == 0)
    check(vault.count(ownerI, "discovery_receipt") == 0)
    check(queue.storageFailures(ownerI) > 0)

    // MailSyncStatusStore durability and failure diagnostics.
    val syncCtx = QueueTestContext()
    val prefs = syncCtx.prefs("mail-sync-status")
    resetMailSyncStatusStoreSingletonForTest()
    val statusStore = MailSyncStatusStore.get(syncCtx)
    val ownerS = "ownerSync"
    prefs.failCommit = true
    var threw = false
    try {
        statusStore.setCachePending(ownerS, true)
    } catch (e: IllegalStateException) {
        threw = true
    }
    check(threw)
    check(!statusStore.status(ownerS).cachePending)
    check(!prefs.raw.containsKey("s:$ownerS"))
    prefs.failCommit = false
    prefs.resetCounters()
    val s1 = statusStore.setCachePending(ownerS, true)
    check(s1.cachePending && statusStore.status(ownerS).cachePending)
    check(prefs.commitCalls >= 1)
    check(prefs.raw.containsKey("s:$ownerS"))

    // Same value after a failed commit must still commit before trusting StateFlow.
    prefs.failCommit = true
    threw = false
    try {
        statusStore.setCachePending(ownerS, true)
    } catch (e: IllegalStateException) {
        threw = true
    }
    check(threw)
    check(statusStore.status(ownerS).cachePending)
    prefs.failCommit = false
    prefs.resetCounters()
    statusStore.setCachePending(ownerS, true)
    check(prefs.commitCalls == 1)

    // Durable state survives a simulated restart.
    resetMailSyncStatusStoreSingletonForTest()
    val statusStore2 = MailSyncStatusStore.get(syncCtx)
    check(statusStore2.status(ownerS).cachePending)
    val before = System.currentTimeMillis()
    statusStore2.recordAlertFailure(ownerS, "AUTH", 3)
    val st = statusStore2.status(ownerS)
    check(st.failedAlertCount == 1)
    check(st.lastAlertFailureReason == "AUTH")
    check(st.lastAlertFailureAttempts == 3)
    check(st.lastAlertFailureAt >= before)
    statusStore2.recordAlertFailure(ownerS, "password=secret user@example.com", 2)
    val st2 = statusStore2.status(ownerS)
    check(st2.lastAlertFailureReason == "OTHER")
    check(st2.lastAlertFailureAttempts == 2)
    val stored = prefs.raw["s:$ownerS"] as String
    check(!stored.contains("password") && !stored.contains("example.com"))
    check(stored.contains("lastAlertFailureAttempts"))

    // Account deletion clears status only after the removal is durable.
    prefs.failCommit = true
    var clearThrew = false
    try {
        statusStore2.clear(ownerS)
    } catch (e: IllegalStateException) {
        clearThrew = true
    }
    check(clearThrew)
    check(statusStore2.status(ownerS).cachePending)
    check(prefs.raw.containsKey("s:$ownerS"))
    prefs.failCommit = false
    statusStore2.clear(ownerS)
    check(!prefs.raw.containsKey("s:$ownerS"))
    check(!statusStore2.status(ownerS).cachePending)

    // Legacy status JSON without the new attempts field still decodes.
    val legacyCtx = QueueTestContext()
    legacyCtx.prefs("mail-sync-status").seedString(
        "s:legacyOwner",
        """{"syncMode":"1h","cachePending":true,"failedAlertCount":2}"""
    )
    resetMailSyncStatusStoreSingletonForTest()
    val legacyStore = MailSyncStatusStore.get(legacyCtx)
    val legacy = legacyStore.status("legacyOwner")
    check(legacy.syncMode == "1h")
    check(legacy.cachePending)
    check(legacy.failedAlertCount == 2)
    check(legacy.lastAlertFailureAttempts == 0)

    println("MailQueueStoreCheck OK")
}
