package app.shixin.mail

// The page belongs to one owner and UID namespace. A missing size estimate
// must not erase a value that was probed while the network request was running.
internal fun changedEnvelopes(rows: List<Letter>, prior: Map<Long, Letter>): List<Letter> =
    rows.mapNotNull { row ->
        val old = prior[row.uid] ?: return@mapNotNull row
        val merged = if (row.rawSize == null && old.rawSize != null && old.sameSource(row))
            row.copy(rawSize = old.rawSize, rawSizeApprox = old.rawSizeApprox) else row
        merged.takeUnless { it == old }
    }

// Buffer only confirmed, idempotent flag edits. A failed flush must not be
// retried by the finally block, and MOVE always commits immediately instead.
internal class ConfirmedFlags(
    private val persist: (List<Letter>) -> Unit,
    private val complete: (Letter) -> Unit
) {
    private val buffered = ArrayList<Letter>(32)

    fun add(mail: Letter) {
        buffered.add(mail)
        if (buffered.size >= 32) flush()
    }

    fun flush() {
        if (buffered.isEmpty()) return
        val batch = buffered.toList()
        buffered.clear()
        persist(batch)
        batch.forEach(complete)
    }
}
