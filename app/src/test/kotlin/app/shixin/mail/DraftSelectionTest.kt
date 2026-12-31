package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

class DraftSelectionTest {
    private val a = Account(0, "a@example.org", false, 0L, emptyList(), generation = "a-1")
    private val b = Account(1, "b@example.org", false, 0L, emptyList(), oauth = true, generation = "b-1")
    private val accounts = listOf(a, b)
    private val file = FileSpec("private.txt", "text/plain", 7, "138dbb21-6bd8-47a1-a11e-e1d67be05722")
    private val first = EditDraft(a, Draft(id = "shared", to = "Alice@example.org", cc = "Carol@example.org",
        bcc = "Bob@example.org", subject = "Project", body = "Two\nLines", files = listOf(file)), persisted = true)
    private val second = EditDraft(b, first.draft.copy(subject = "Other", body = "Project"), persisted = true)
    private val local = listOf(first, second)
    private val ra = FolderMessage(Letter(1L, "Alice", "Project", 2L, false, false, slot = a.slot), "1")
    private val rb = FolderMessage(ra.mail.copy(slot = b.slot, title = "Other", body = "Project"), "1")
    private val remote = listOf(ra, rb)

    private fun view(slot: Int = -1, query: String = "", owners: List<Account> = accounts,
                     loaded: List<EditDraft> = local, server: List<FolderMessage> = remote) =
        DraftSelection(draftScope(slot, owners), query, loaded, folderResults(listOf(FolderPage(server)), query))

    @Test fun singleMailboxRestrictsBothCardsAndSelectAllEvenWithCollidingIds() {
        val rows = view(a.slot)
        assertSame(first, rows.locals.single())
        assertEquals(listOf(ra), rows.remotes)
        assertEquals(setOf(localDraftKey(first), ra.key), rows.allKeys)
        val request = requireNotNull(rows.confirm(rows.allKeys))
        assertTrue(request.matches(rows, rows.allKeys))
        assertEquals(2, request.locals.size + request.remotes.size)
        assertNull(rows.confirm(rows.allKeys + localDraftKey(second)))
        assertNull(rows.confirm(rows.allKeys + rb.key))
        assertNull(rows.confirm(setOf(localDraftKey(second)), swipe = true))
    }

    @Test fun allMailboxesCanSelectAndDeleteMatchingDraftsAcrossOwners() {
        val rows = view(query = "  pRoJeCt ")
        assertEquals(local, rows.locals)
        assertEquals(listOf(ra), rows.remotes) // Server search does not include bodies.
        assertEquals(setOf(localDraftKey(first), localDraftKey(second), ra.key), rows.allKeys)
        val request = requireNotNull(rows.confirm(rows.allKeys))
        assertEquals(local, request.locals)
        assertEquals(listOf(ra), request.remotes)
        assertFalse(request.matches(rows, rows.allKeys - ra.key))
        assertFalse(request.matches(rows, null))
    }

    @Test fun serverOnlyFallbackKeepsSearchButRejectsOldLocalSelectionAndConfirmation() {
        val before = view(query = "project")
        val mixed = requireNotNull(before.confirm(before.allKeys))
        val failed = loadDraftRows(accounts) { if (it == a) listOf(first) else error("vault read") }
        assertTrue(failed.failed)
        assertTrue(failed.rows.isEmpty()) // Even the successful first mailbox must be discarded.
        val fallback = view(query = "project", loaded = failed.rows)
        assertEquals(setOf(ra.key), fallback.allKeys) // rb matches only by body.
        assertNull(fallback.confirm(before.allKeys))
        assertFalse(mixed.matches(fallback, before.allKeys))
        val request = requireNotNull(fallback.confirm(fallback.allKeys))
        assertFalse(request.matches(before, fallback.allKeys)) // A retry restored the local rows.
        var sent = emptyList<FolderMessage>()
        val result = request.execute({ request.matches(fallback, fallback.allKeys) }, { error("no local commit") }) {
            sent = it
            FolderResult(emptySet(), "")
        }
        assertEquals(listOf(ra), sent)
        assertTrue(result.failed.isEmpty())
    }

    @Test fun searchSelectAllNeverIncludesAnotherDraftInTheSameMailbox() {
        val hidden = EditDraft(a, Draft(id = "hidden", subject = "Other", files = listOf(file)), persisted = true)
        val rows = view(a.slot, " pRoJeCt ", loaded = local + hidden)
        val request = requireNotNull(rows.confirm(rows.allKeys))
        assertSame(first, request.locals.single())
        assertEquals(listOf(ra), request.remotes)
        assertNull(rows.confirm(rows.allKeys + localDraftKey(hidden)))
        assertNull(rows.confirm(setOf(localDraftKey(hidden)), swipe = true))
        assertFalse(request.matches(view(a.slot, loaded = local + hidden), rows.allKeys))
    }

    @Test fun localSearchUsesOnlyRecipientFieldsSubjectAndBody() {
        for (term in listOf(" aLiCe ", "CAROL@", " bob@", "ProJ", "o\nliNes")) {
            assertSame(first, view(a.slot, term).locals.single())
        }
        for (term in listOf("private.txt", "shared", "unmatched")) {
            val rows = view(a.slot, term)
            assertTrue(rows.allKeys.isEmpty())
            assertNull(rows.confirm(rows.allKeys))
            assertNull(rows.confirm(setOf(localDraftKey(first))))
        }
        assertEquals(4, view(query = "  \t ").allKeys.size)
        assertTrue(view(owners = emptyList()).allKeys.isEmpty())
        assertTrue(view(slot = 77).allKeys.isEmpty())
    }

    @Test fun swipeUsesOnlyTheVisibleEntryAndItsOwnAttachmentNamespace() {
        val rows = view()
        val swipe = requireNotNull(rows.confirm(setOf(localDraftKey(second)), swipe = true))
        assertTrue(swipe.matches(rows, null))
        assertFalse(swipe.matches(rows, rows.allKeys))
        assertNull(rows.confirm(rows.allKeys, swipe = true))
        val drafts = local.associate { (it.account.owner to it.draft.id) to it.draft.serialize() }.toMutableMap()
        val files = local.map { it.account.owner to it.draft.fileKind }.toMutableSet()
        val result = swipe.execute(current = { true }, commitLocal = {
            swipe.removeLocal(read = { owner, id -> drafts[owner to id] }, remove = { owner, kind, id ->
                assertTrue(files.remove(owner to kind))
                assertNotNull(drafts.remove(owner to id))
            })
        }, deleteServer = { error("local swipe must not send") })
        assertTrue(result.failed.isEmpty())
        assertEquals(setOf(a.owner to first.draft.id), drafts.keys)
        assertEquals(setOf(a.owner to first.draft.fileKind), files)
    }

    @Test fun staleMailboxQueryAndReaddedAccountInvalidateConfirmation() {
        val rows = view(a.slot)
        val keys = rows.allKeys
        val request = requireNotNull(rows.confirm(keys))
        assertFalse(request.matches(null, keys))
        assertFalse(request.matches(view(b.slot), keys))
        assertFalse(request.matches(view(owners = listOf(a)), keys)) // Same keys, different scope.
        assertFalse(request.matches(view(a.slot, "project"), keys)) // Same keys, different query.
        for (changed in listOf(a.copy(generation = "a-2"), a.copy(oauth = true), a.copy(address = "x@example.org"))) {
            assertTrue(view(a.slot, owners = listOf(changed)).locals.isEmpty())
            val replaced = view(a.slot, owners = listOf(changed), loaded = listOf(first.copy(account = changed)))
            assertFalse(request.matches(replaced, keys))
        }
    }

    @Test fun versionUsesExactLocalSnapshotAndServerKeysButNotMailboxChurn() {
        val rows = view(a.slot)
        val request = requireNotNull(rows.confirm(rows.allKeys))
        for (changed in listOf(first.draft.copy(body = "edited"), first.draft.copy(uncertain = true),
            first.draft.copy(files = listOf(file.copy(name = "new.txt"))))) {
            val replaced = view(a.slot, loaded = listOf(first.copy(draft = changed)))
            assertEquals(rows.allKeys, replaced.allKeys)
            assertFalse(request.matches(replaced, rows.allKeys))
        }
        assertFalse(request.matches(view(a.slot, server = listOf(ra.copy(ref = "2"))), rows.allKeys))
        assertFalse(request.matches(view(a.slot, loaded = emptyList()), rows.allKeys))
        val updated = a.copy(messages = listOf(ra.mail), last = 1L, more = true)
        val refreshed = view(a.slot, owners = listOf(updated), loaded = listOf(first.copy(account = updated)),
            server = listOf(ra.copy(mail = ra.mail.copy(star = true))))
        assertTrue(request.matches(refreshed, rows.allKeys))
    }

    @Test fun missingOrChangedLastDraftAbortsBeforeAnyRemovalOrServerRequest() {
        val rows = view()
        val request = requireNotNull(rows.confirm(rows.allKeys))
        for (stale in listOf(null, second.draft.copy(files = emptyList()).serialize())) {
            var removed = false
            var sent = false
            val _ = assertThrows(IllegalStateException::class.java) {
                val _ = request.execute(current = { true }, commitLocal = {
                    request.removeLocal(read = { owner, _ -> if (owner == a.owner) first.draft.serialize() else stale },
                        remove = { _, _, _ -> removed = true })
                }, deleteServer = { sent = true; FolderResult(emptySet(), "") })
            }
            assertFalse(removed)
            assertFalse(sent)
        }
    }

    @Test fun failedCommitOrRetiredVisitCannotStartServerDelete() {
        val rows = view()
        val request = requireNotNull(rows.confirm(rows.allKeys))
        var attempted = false
        var sent = false
        val _ = assertThrows(IllegalStateException::class.java) {
            val _ = request.execute({ false }, { attempted = true }) { sent = true; FolderResult(emptySet(), "") }
        }
        assertFalse(attempted)
        val _ = assertThrows(IllegalStateException::class.java) {
            val _ = request.execute({ true }, { error("rollback") }) { sent = true; FolderResult(emptySet(), "") }
        }
        val skipped = request.execute({ !attempted }, { attempted = true }) { sent = true; FolderResult(emptySet(), "") }
        assertEquals(setOf(ra.key, rb.key), skipped.failed)
        assertFalse(sent)
    }

    @Test fun mixedAndRemoteOnlyReturnExactPartialServerFailures() {
        val rows = view()
        val failure = FolderResult(setOf(rb.key), "network")
        for (keys in listOf(rows.allKeys, setOf(ra.key, rb.key))) {
            val request = requireNotNull(rows.confirm(keys))
            var localCommitted = false
            val result = request.execute({ true }, { localCommitted = true }) { targets ->
                assertEquals(request.locals.isNotEmpty(), localCommitted)
                assertEquals(remote, targets)
                failure
            }
            assertEquals(failure, result)
            assertEquals(listOf(rb), requireNotNull(rows.confirm(result.failed)).remotes)
        }
    }
}
