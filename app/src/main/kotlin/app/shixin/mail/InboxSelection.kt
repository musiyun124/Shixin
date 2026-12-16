package app.shixin.mail

internal enum class BatchAction { READ, UNREAD, STAR, UNSTAR, TRASH }
internal data class BatchResult(val failed: Set<Long>, val reason: String)
internal fun Letter.afterBatch(action: BatchAction): Letter? = when (action) {
    BatchAction.READ -> copy(unread = false)
    BatchAction.UNREAD -> copy(unread = true)
    BatchAction.STAR -> copy(star = true)
    BatchAction.UNSTAR -> copy(star = false)
    BatchAction.TRASH -> null
}

internal fun Set<Long>.toggleMail(id: Long) = if (id in this) this - id else this + id
internal fun Set<Long>.toggleGroup(ids: Set<Long>): Set<Long> =
    if (containsAll(ids)) this - ids else this + ids

internal fun selectedMail(groups: Map<String, List<InboxRow>>, ids: Set<Long>): List<Letter> =
    if (ids.isEmpty()) emptyList() else groups.values.asSequence().flatten().map { it.mail }
        .filter { it.identity in ids }.distinctBy { it.identity }.toList()

internal data class RevealedMail(val id: String)

// Physical coordinates, independent of layout direction. A closed row cannot move right.
internal fun trayOffset(position: Float, width: Float): Float =
    if (width > 0f && width.isFinite() && position.isFinite()) position.coerceIn(-width, 0f) else 0f

internal fun shouldReveal(position: Float, velocity: Float, width: Float): Boolean {
    val left = -trayOffset(position, width)
    if (left <= 0f || !velocity.isFinite() || left < .07f * width) return false
    if (velocity > 4f * width) return false
    return velocity < -4f * width || left >= .38f * width
}

// Right-swipe travel for the read/unread toggle, mirrored from the left tray.
internal fun readSwipeOffset(position: Float, width: Float): Float =
    if (width > 0f && width.isFinite() && position.isFinite()) position.coerceIn(0f, width) else 0f

internal fun shouldToggleRead(position: Float, velocity: Float, width: Float): Boolean {
    val right = readSwipeOffset(position, width)
    if (right <= 0f || !velocity.isFinite() || right < .07f * width) return false
    if (velocity < -4f * width) return false
    return velocity > 4f * width || right >= .38f * width
}
