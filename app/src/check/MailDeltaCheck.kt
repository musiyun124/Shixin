package app.shixin.mail

fun main() {
    val bus = MailDataBus
    val initial = bus.version.value
    check(bus.changes(-1, initial) == null)
    bus.bump(2, listOf(7L, 9L))
    val first = bus.version.value
    bus.bump(0, listOf(7L))
    bus.bump(2, listOf(9L, 10L))
    bus.bump(3, emptyList())
    bus.reordered()
    val through = bus.version.value
    val delta = bus.changes(initial, through)!!
    check(delta.keys == setOf(0, 2, 3))
    check(delta[2]?.uids == setOf(7L, 9L, 10L) && delta[0]?.uids == setOf(7L))
    check(delta[3]?.uids == emptySet<Long>())
    check(bus.changes(initial, first)?.get(2)?.uids == setOf(7L, 9L))
    bus.bump(2) // Wipe, UIDVALIDITY change, or slot reuse.
    bus.bump(2, listOf(7L))
    check(bus.changes(initial, through) == delta) // cancelled read did not consume history
    val afterReset = bus.changes(initial, bus.version.value)!!
    check(afterReset.getValue(2).uids == null && afterReset.getValue(0).uids == setOf(7L))
    bus.bump(0, (1L..513L).toList())
    check(bus.changes(through, bus.version.value)!!.getValue(0).uids == null)
    bus.bump()
    check(bus.changes(through, bus.version.value) == null)
    val gap = bus.version.value
    repeat(257) { bus.bump(2, listOf(7L)) }
    check(bus.changes(gap, bus.version.value) == null)
    check(bus.changes(gap + 1, bus.version.value)!!.getValue(2).uids == setOf(7L))

    val a = Letter(7L, "a@example.org", "topic", 123L, true, false, slot = 0, messageId = "A")
    val b = a.copy(slot = 2, messageId = "B")
    val c = a.copy(uid = 5L, time = 122L, messageId = "C")
    val firstAccount = Account(0, "a", false, 0L, listOf(a, c))
    val secondAccount = Account(2, "b", false, 0L, listOf(b))
    val baseline = InboxSnapshot(listOf(firstAccount, secondAccount))
    val originalRows = baseline.rowsFor(-1)
    check(originalRows.map { it.mail } == listOf(a, b, c))
    val changed = a.copy(star = true)
    val messages = mergeMailRows(firstAccount.messages, setOf(7L), mapOf(7L to changed))
    val flagged = baseline.reloaded(listOf(firstAccount.copy(messages = messages), secondAccount))
    check(flagged.rowsFor(-1)[1] === originalRows[1] && flagged.rowsFor(-1)[2] === originalRows[2])
    check(flagged.rowsFor(0).first().mail === changed && !flagged.rowsFor(2).first().mail.star)
    val added = a.copy(uid = 11L, messageId = "new")
    val replaced = mergeMailRows(messages, setOf(5L, 11L), mapOf(11L to added))
    check(replaced == listOf(added, changed))
    val reordered = flagged.reloaded(listOf(secondAccount, firstAccount.copy(messages = replaced)))
    check(reordered.rowsFor(-1).map { it.mail } == listOf(b, added, changed))
    check(reordered.rowsFor(-1)[0] === originalRows[1])
    check(mergeMailRows(messages, emptySet(), emptyMap()) === messages)
    val body = a.copy(body = "new search text", html = "<p>new search text</p>", rawSize = 345L)
    val fresh = baseline.reloaded(listOf(firstAccount.copy(messages = listOf(body, c)), secondAccount))
    check(fresh.rowsFor(0).first().snippet.contains("new search text"))
    val read = fresh.optimisticBatch(listOf(a), BatchAction.STAR).rowsFor(0).first().mail
    check(read == body.copy(star = true))
    check(!body.sameSource(body.copy(messageId = "reused")))
    check(changedEnvelopes(listOf(body.copy(rawSize = null)), mapOf(7L to body)).isEmpty())
    check(changedEnvelopes(listOf(read.copy(rawSize = null)), mapOf(7L to body)) == listOf(read))
    check(changedEnvelopes(listOf(a, c), mapOf(7L to a)) == listOf(c))

    // Later edits win even when two toggles return to the same value (ABA).
    val queue = OptimisticInbox()
    val star = OptimisticInbox.Edit(listOf(a, b), BatchAction.STAR)
    val undo = OptimisticInbox.Edit(listOf(a), BatchAction.UNSTAR)
    val redo = OptimisticInbox.Edit(listOf(a), BatchAction.STAR)
    val mark = OptimisticInbox.Edit(listOf(a), BatchAction.READ)
    var ui = queue.begin(fresh, star)
    ui = queue.begin(ui, undo)
    ui = queue.begin(ui, redo)
    ui = queue.begin(ui, mark)
    ui = queue.finish(ui, star, setOf(a.identity))
    check(ui.rowsFor(0).first().mail == read.copy(unread = false) && ui.rowsFor(2).single().mail.star)
    ui = queue.finish(ui, undo, emptySet())
    ui = queue.finish(ui, redo, setOf(a.identity))
    ui = queue.finish(ui, mark, emptySet())
    check(ui.rowsFor(0).first().mail == body.copy(unread = false))
    val remove = OptimisticInbox.Edit(listOf(a, b), BatchAction.TRASH)
    ui = queue.begin(ui, remove)
    check(ui.rowsFor(-1).single().mail == c)
    ui = queue.finish(ui, remove, setOf(a.identity))
    check(ui.rowsFor(2).isEmpty() && ui.rowsFor(0).first().mail == body.copy(unread = false))
    ui = queue.begin(ui, redo)
    queue.begin(ui, remove)
    check(queue.cancel(remove).rowsFor(0).first().mail.star)
    check(!queue.cancel(redo).rowsFor(0).first().mail.star)
    check(queue.finish(queue.begin(fresh, redo), redo, emptySet()).rowsFor(0).first().mail == read)
    check(fresh.rowsFor(0).first().mail == body)

    val counts = mutableListOf<Int>()
    val done = mutableListOf<Long>()
    val buffer = ConfirmedFlags({ counts.add(it.size) }, { done.add(it.uid) })
    try {
        for (id in 1L..67L) buffer.add(a.copy(uid = id))
        throw java.io.IOException("next request failed")
    } catch (_: java.io.IOException) {
        // Not-yet-attempted rows are not reported as committed.
    } finally { buffer.flush() }
    check(counts == listOf(32, 32, 3) && done == (1L..67L).toList())
    var attempts = 0
    val broken = ConfirmedFlags({ attempts++; error("commit failed") }, { error("false success") })
    broken.add(a)
    check(runCatching { broken.flush() }.isFailure)
    broken.flush()
    check(attempts == 1)

    val many = (5000L downTo 1L).map { a.copy(uid = it, time = it) }
    val large = InboxSnapshot(listOf(firstAccount.copy(messages = many)))
    val updated = mergeMailRows(many, setOf(7L), mapOf(7L to many[4993].copy(star = true)))
    val patched = large.reloaded(listOf(firstAccount.copy(messages = updated)))
    val reused = large.rowsFor(-1).zip(patched.rowsFor(-1)).count { (old, new) -> old === new }
    check(reused == 4999 && patched.rowsFor(-1)[4993].mail.star)
    println("MailDelta OK: scoped versions, gaps, UID merge, stable order, content, rollback, cancellation; 67 confirmations -> $counts; reused $reused/5000 rows")
}
