package app.shixin.mail

// A reader visit owns account identities, not just reusable database slots. Keep
// only small header keys here; message/body updates must not reset this scope.
internal data class ReaderMailboxOwner(val address: String, val oauth: Boolean, val generation: String)

internal data class ReaderMailboxScope(val slot: Int, val owners: Map<Int, ReaderMailboxOwner>)

internal fun captureReaderMailboxScope(accounts: List<Account>, slot: Int): ReaderMailboxScope =
    ReaderMailboxScope(slot, accounts.asSequence()
        .filter { slot == -1 || it.slot == slot }
        .associate { it.slot to ReaderMailboxOwner(it.address, it.oauth, it.generation) })

internal fun readerScopeLetters(snapshot: InboxSnapshot, scope: ReaderMailboxScope): List<Letter> {
    if (scope.slot < -1 || scope.owners.isEmpty()) return emptyList()
    val allowedSlots = snapshot.accounts.asSequence().filter { account ->
        scope.owners[account.slot] == ReaderMailboxOwner(account.address, account.oauth, account.generation)
    }.mapTo(hashSetOf()) { it.slot }
    // lettersFor preserves the snapshot's stable descending time order. Dedup by
    // full identity, never UID alone: two mailboxes may both contain UID 1.
    return snapshot.lettersFor(scope.slot).asSequence()
        .filter { it.slot in allowedSlots }
        .distinctBy { it.identity }
        .toList()
}

internal fun readerMailboxLetters(
    snapshot: InboxSnapshot,
    scope: ReaderMailboxScope,
    vipKeys: Set<String>? = null,
    keepIdentity: Long = 0L,
): List<Letter> {
    val scoped = readerScopeLetters(snapshot, scope)
    if (vipKeys == null) return scoped
    // Preserve the current mail through VIP/contact changes, but only if it is
    // still present in this visit's mailbox identity. No all-mailbox fallback.
    return scoped.filter { mail ->
        mail.identity == keepIdentity || contactFrom(mail.from)?.key?.let { it in vipKeys } == true
    }
}
