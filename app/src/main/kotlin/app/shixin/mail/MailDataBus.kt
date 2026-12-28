package app.shixin.mail

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Empty set: only metadata changed. Null: discard this slot's entire baseline.
internal data class SlotChange(val uids: Set<Long>?)

internal object MailDataBus {
    private const val MAX_EVENTS = 256
    private const val MAX_UIDS = 512
    private data class Change(val version: Long, val slot: Int?, val uids: Set<Long>?)
    private val history = ArrayDeque<Change>()
    private val state = MutableStateFlow(0L)
    val version: StateFlow<Long> = state

    // Publish only after a successful write. A late collector or a cancelled load
    // must see *all* intervening edits; reading history never consumes it.
    @Synchronized fun bump(slot: Int? = null, uids: Collection<Long>? = null) {
        val next = state.value + 1
        val ids = uids?.takeIf { it.size <= MAX_UIDS }?.toSet()
        if (history.size == MAX_EVENTS) history.removeFirst()
        history.addLast(Change(next, slot, ids))
        state.value = next
    }

    // Account order lives in preferences; no database reads are needed for it.
    fun reordered() = bump(null, emptySet())

    @Synchronized fun changes(after: Long, through: Long): Map<Int, SlotChange>? {
        if (after < 0 || through < after || through > state.value) return null
        if (after == through) return emptyMap()
        if (after + 1 < history.first().version) return null
        val slots = mutableMapOf<Int, MutableSet<Long>?>()
        for (change in history) {
            if (change.version <= after) continue
            if (change.version > through) break
            val slot = change.slot
            if (slot == null) {
                if (change.uids == null) return null
                continue
            }
            if (slot !in slots) slots[slot] = mutableSetOf()
            val ids = slots[slot] ?: continue
            if (change.uids != null) ids.addAll(change.uids)
            if (change.uids == null || ids.size > MAX_UIDS) slots[slot] = null
        }
        return slots.mapValues { SlotChange(it.value) }
    }
}
