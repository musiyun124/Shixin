package app.shixin.mail

import kotlinx.coroutines.CancellationException

// Publish rows and status together. null is reserved for loading; on failure
// discard the whole local pass, not the independently loaded server results.
internal class DraftLoad(val rows: List<EditDraft>, val failed: Boolean = false)

internal fun loadDraftRows(visible: List<Account>, read: (Account) -> List<EditDraft>): DraftLoad = try {
    DraftLoad(visible.flatMap(read))
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    DraftLoad(emptyList(), failed = true)
}

// Account.owner intentionally survives some account changes. A *view* must not:
// a recycled slot, a new generation or a change of protocol ends the old visit.
internal data class DraftScope(val slot: Int, val owners: Map<Int, AccountIdentity>) {
    fun includes(account: Account): Boolean = owners[account.slot] == account.draftIdentity()
}

private fun Account.draftIdentity() = AccountIdentity(address, oauth, generation)

internal fun draftScope(slot: Int, accounts: List<Account>): DraftScope = DraftScope(
    slot, accounts.filter { slot < 0 || it.slot == slot }.associate { it.slot to it.draftIdentity() }
)

internal fun localDraftKey(edit: EditDraft): String = "local:${edit.account.owner}:${edit.draft.id}"

internal fun localDraftTitle(draft: Draft): String {
    val subject = draft.subject.ifBlank { "（无主题）" }
    return when {
        draft.accepted -> "[已接受·勿重发] $subject"
        draft.uncertain -> "[待核对] $subject"
        else -> subject
    }
}

private fun Draft.matchesDraft(query: String): Boolean = query.isEmpty() ||
    to.contains(query, true) || cc.contains(query, true) || bcc.contains(query, true) ||
    subject.contains(query, true) || body.contains(query, true)

// Do not compare whole Accounts (inbox rows, flags, sync cursors) or only draft ids.
internal data class DraftVersion(
    val scope: DraftScope, val query: String,
    val local: Map<String, Draft>, val remote: Set<String>
)

internal class DraftSelection(
    scope: DraftScope, search: String, loaded: List<EditDraft>, serverMatches: List<FolderMessage>
) {
    private val query = search.trim()
    val locals = loaded.filter { scope.includes(it.account) && it.draft.matchesDraft(query) }
    // Keep the existing server search (loaded title/from only) and its ordering.
    val remotes = serverMatches.filter { it.mail.slot in scope.owners }
    private val localByKey = locals.associateBy(::localDraftKey)
    val version = DraftVersion(scope, query, localByKey.mapValues { it.value.draft },
        remotes.mapTo(linkedSetOf()) { it.key })
    val allKeys = version.remote + version.local.keys

    fun confirm(keys: Set<String>, swipe: Boolean = false): DraftDeletion? {
        if (keys.isEmpty() || (swipe && keys.size != 1) || !allKeys.containsAll(keys)) return null
        if (allKeys.size != locals.size + remotes.size) return null
        val local = localByKey.filterKeys { it in keys }.values.toList()
        val remote = remotes.filter { it.key in keys }
        return DraftDeletion(version, if (swipe) null else keys.toSet(), local, remote)
    }
}

internal class DraftDeletion(
    val version: DraftVersion, private val selection: Set<String>?,
    val locals: List<EditDraft>, val remotes: List<FolderMessage>
) {
    fun matches(view: DraftSelection?, selected: Set<String>?): Boolean {
        if (view == null || version != view.version || selection != selected) return false
        val targets = linkedSetOf<String>()
        for (entry in locals) {
            val key = localDraftKey(entry)
            if (!version.scope.includes(entry.account) || version.local[key] != entry.draft || !targets.add(key)) return false
        }
        for (item in remotes) if (item.key !in version.remote || !targets.add(item.key)) return false
        return if (selection == null) targets.size == 1 else targets.isNotEmpty() && targets == selection
    }

    // Run both passes in one vault transaction. A stale or missing record must
    // abort the entire local batch before any draft or attachment is removed.
    fun removeLocal(read: (owner: String, id: String) -> String?,
                    remove: (owner: String, fileKind: String, id: String) -> Unit) {
        for (entry in locals) {
            // Same transaction as validation/deletion. A live transport owns its
            // marker until the durable outcome is recorded; do not erase evidence.
            DeliveryClaims.checkEditable(entry.account, entry.draft)
            val id = entry.draft.id
            check(parseDraft(id, checkNotNull(read(entry.account.owner, id))) == entry.draft)
        }
        for (entry in locals) remove(entry.account.owner, entry.draft.fileKind, entry.draft.id)
    }

    // Account checks run *outside* the vault transaction. In a mixed batch the
    // server step is unreachable if the local transaction throws or rolls back.
    fun execute(
        current: () -> Boolean, commitLocal: () -> Unit,
        deleteServer: (List<FolderMessage>) -> FolderResult
    ): FolderResult {
        check(current())
        if (locals.isNotEmpty()) commitLocal()
        if (remotes.isEmpty()) return FolderResult(emptySet(), "")
        if (locals.isNotEmpty() && !current()) {
            return FolderResult(remotes.mapTo(linkedSetOf()) { it.key }, "草稿列表已变化，服务器草稿未删除")
        }
        return deleteServer(remotes)
    }
}

// Keep generations stable through the local commit. Acquire slot locks in the
// same order as draft saves, before the vault; no DB lookups in stillVisible.
internal fun Accounts.deleteConfirmedDrafts(vault: LocalVault, request: DraftDeletion, stillVisible: () -> Boolean) {
    val slots = request.locals.map { it.account.slot }.distinct().sorted()
    fun locked(index: Int) {
        if (index == slots.size) {
            vault.atomic {
                check(stillVisible())
                request.removeLocal(read = { owner, id -> vault.read(owner, LocalVault.DRAFT, id) },
                    remove = { owner, kind, id ->
                        val _ = vault.removeKind(owner, kind)
                        check(vault.delete(owner, LocalVault.DRAFT, id) == 1)
                    })
                check(stillVisible())
            }
            return
        }
        val slot = slots[index]
        val cache = db(slot)
        cache.withLock {
            val info = cache.info()
            check(isPublishedAccount(info) && accountIdentity(info) == request.version.scope.owners[slot])
            locked(index + 1)
        }
    }
    locked(0)
}
