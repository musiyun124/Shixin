package app.shixin.mail

import java.util.concurrent.CancellationException
import org.json.JSONObject

internal class SenderChangedException : Exception()
internal class DraftVersionChanged : IllegalStateException()

// The caller holds the saved account's slot lock. Check the editor's in-memory
// identity too; never take a cache lock from inside a vault transaction.
private fun <T> EditDraft.withSavedVersion(
    rows: DraftRows, currentAccounts: () -> List<Account>, change: () -> T
): T = rows.atomic {
    fun checkCurrent() {
        if (currentAccounts().composeAccount(account) == null) throw SenderChangedException()
    }
    checkCurrent()
    val data = rows.read(account.owner, LocalVault.DRAFT, draft.id) ?: throw DraftVersionChanged()
    if (parseDraft(draft.id, data) != draft) throw DraftVersionChanged()
    val result = change()
    checkCurrent()
    result
}

// The saved snapshot is also the attachment baseline. Selecting another sender never
// changes it, even if the working draft is blank or has unsaved file changes.
internal class DraftPersistence private constructor(
    val sender: Account,
    val saved: EditDraft?,
    val pending: List<MailFile>
) {
    constructor(start: EditDraft) : this(start.account, start.takeIf { it.persisted }, emptyList())

    fun select(target: Account, accounts: List<Account>): DraftPersistence? {
        if (accounts.composeAccount(sender) == null) return null
        val live = accounts.composeAccount(target) ?: return null
        return if (live.slot == sender.slot) this else DraftPersistence(live, saved, pending)
    }

    fun changeFiles(imported: List<MailFile>, remove: FileSpec?): DraftPersistence =
        DraftPersistence(sender, saved, pending.filterNot { it.spec.id == remove?.id } + imported)

    fun persist(
        rows: DraftRows, target: Account, snapshot: Draft, currentAccounts: () -> List<Account>
    ): DraftPersistence {
        require(!snapshot.blank)
        if (listOf(sender).composeAccount(target) == null) throw SenderChangedException()
        rows.commitDraft(saved?.account, saved?.draft, target, snapshot, pending) {
            // In-memory only. Check again before committing, so a stale attempt rolls back.
            val live = currentAccounts()
            if (live.composeAccount(target) == null) throw SenderChangedException()
            if (saved != null) check(live.composeAccount(saved.account) != null)
        }
        return DraftPersistence(EditDraft(target, snapshot, persisted = true))
    }

    // Authorization may have taken an arbitrary amount of time. Only the exact saved
    // version can be sent; a change in storage must not be overwritten by the marker.
    fun prepareDelivery(
        rows: DraftRows, target: Account, snapshot: Draft, currentAccounts: () -> List<Account>
    ): PreparedDelivery {
        check(saved != null && saved.draft == snapshot && !snapshot.blank && pending.isEmpty() &&
            listOf(saved.account).composeAccount(target) != null)
        if (listOf(sender).composeAccount(target) == null) throw SenderChangedException()
        val marked = EditDraft(target, snapshot.copy(uncertain = true), persisted = true)
        return saved.withSavedVersion(rows, currentAccounts) {
            // Compare before loading files: a concurrent edit may have replaced them.
            val files = try {
                rows.loadDraftFiles(target, snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw FileUnavailable()
            }
            rows.write(target.owner, LocalVault.DRAFT, snapshot.id, marked.draft.serialize())
            PreparedDelivery(DraftPersistence(marked), files)
        }
    }
}

internal class PreparedDelivery(val marked: DraftPersistence, val files: List<MailFile>) {
    val saved = checkNotNull(marked.saved)

    // Only called after transport acceptance. Even a generation change while
    // acquiring the slot lock is a cleanup failure, never an unsent message.
    fun clearAccepted(
        rows: DraftRows, currentAccounts: () -> List<Account>,
        withLockedAccount: (Account, () -> Unit) -> Unit
    ): Boolean = try {
        check(saved.draft.uncertain)
        withLockedAccount(saved.account) {
            saved.withSavedVersion(rows, currentAccounts) {
                rows.removeKind(saved.account.owner, saved.draft.fileKind)
                rows.delete(saved.account.owner, LocalVault.DRAFT, saved.draft.id)
            }
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

internal fun Account.matchesDraftAccount(info: JSONObject): Boolean =
    isPublishedAccount(info) && accountIdentity(info) == AccountIdentity(address, oauth, generation)

// Cache slot locks (in ascending order) precede LocalVault.atomic, never the reverse.
// Keep both account generations stable through the commit, but not across network IO.
internal fun <T> Accounts.withDraftAccounts(source: Account?, target: Account, action: () -> T): T {
    if (source != null && source.slot == target.slot) check(listOf(source).composeAccount(target) != null)
    val ordered = listOfNotNull(target, source).distinctBy { it.slot }.sortedBy { it.slot }
    fun locked(index: Int): T {
        val account = ordered.getOrNull(index) ?: return action()
        val cache = db(account.slot)
        return cache.withLock {
            if (!account.matchesDraftAccount(cache.info())) {
                if (account.slot == target.slot) throw SenderChangedException()
                throw AccountChanged()
            }
            locked(index + 1)
        }
    }
    return locked(0)
}
