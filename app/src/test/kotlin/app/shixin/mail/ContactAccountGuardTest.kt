package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactAccountGuardTest {
    private fun saved(id: String, name: String, email: String) =
        SavedContact(id = id, name = name, emails = listOf(email))

    private fun messageOf(model: ContactListModel): MessageEntry =
        model.entries.filterIsInstance<MessageEntry>().single()

    @Test
    fun noAccountEmptyStateOnlyGuidesToMailboxes() {
        val model = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "",
            accountsEmpty = true, ready = true, error = null, indexReady = true
        )
        val message = messageOf(model)
        assertEquals("msg:empty", message.key)
        assertNull(message.primaryKey)
        assertNull(message.primaryLabel)
        assertEquals(ContactAction.MAILBOXES, message.secondaryKey)
        assertEquals("我的邮箱", message.secondaryLabel)
        assertTrue(model.entries.none {
            (it as? MessageEntry)?.primaryKey == ContactAction.NEW
        })
    }

    @Test
    fun accountEmptyStateStillAllowsCreatingContact() {
        val model = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "",
            accountsEmpty = false, ready = true, error = null, indexReady = true
        )
        val message = messageOf(model)
        assertEquals("msg:empty", message.key)
        assertEquals(ContactAction.NEW, message.primaryKey)
        assertEquals("新建联系人", message.primaryLabel)
        assertNull(message.secondaryKey)
        assertNull(message.secondaryLabel)
    }

    @Test
    fun noAccountSearchEmptyHasNoNewAction() {
        val model = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "missing",
            accountsEmpty = true, ready = true, error = null, indexReady = true
        )
        val message = messageOf(model)
        assertEquals("msg:search-empty", message.key)
        assertNull(message.primaryKey)
        assertNull(message.primaryLabel)
        assertEquals(ContactAction.MAILBOXES, message.secondaryKey)
        assertEquals("我的邮箱", message.secondaryLabel)
    }

    @Test
    fun accountSearchEmptyKeepsExistingNoNewBehavior() {
        val model = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "missing",
            accountsEmpty = false, ready = true, error = null, indexReady = true
        )
        val message = messageOf(model)
        assertEquals("msg:search-empty", message.key)
        assertNull(message.primaryKey)
        assertNull(message.secondaryKey)
    }

    @Test
    fun loadingAndIndexingBranchesShowNoEmptyStateOrNewAction() {
        val loading = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "",
            accountsEmpty = true, ready = false, error = null, indexReady = false
        )
        assertTrue(loading.entries.isEmpty())

        val indexing = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "",
            accountsEmpty = true, ready = true, error = null, indexReady = false
        )
        assertTrue(indexing.entries.isEmpty())

        val recentNotReady = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "",
            accountsEmpty = true, ready = true, error = null, indexReady = true,
            recentReady = false
        )
        assertTrue(recentNotReady.entries.isEmpty())
    }

    @Test
    fun errorStatusStillVisibleWithoutAccountsAndNoNewAction() {
        val model = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "",
            accountsEmpty = true, ready = false, error = " 加载失败 ", indexReady = false
        )
        val status = model.entries.filterIsInstance<StatusEntry>().single()
        assertEquals("加载失败", status.text)
        assertTrue(status.error)
        assertTrue(status.showRetry)
        assertFalse(status.showClear)
        assertTrue(model.entries.none { it is MessageEntry })

        val readyError = buildContactListModel(
            emptyList(), emptyList(), emptySet(), "",
            accountsEmpty = true, ready = true, error = "读取失败", indexReady = true
        )
        val readyStatus = readyError.entries.filterIsInstance<StatusEntry>().single()
        assertEquals("读取失败", readyStatus.text)
        assertFalse(readyStatus.showRetry)
        assertTrue(readyStatus.showClear)
        val message = messageOf(readyError)
        assertNull(message.primaryKey)
        assertEquals(ContactAction.MAILBOXES, message.secondaryKey)
    }

    @Test
    fun existingSavedContactsRemainVisibleWithoutAccounts() {
        val people = listOf(
            saved("keep-a", "Alice", "alice@example.com"),
            saved("keep-b", "Bob", "bob@example.com")
        )
        val model = buildContactListModel(
            indexSavedContacts(people), emptyList(), emptySet(), "",
            accountsEmpty = true, ready = true, error = null, indexReady = true
        )
        val rows = model.entries.filterIsInstance<RowEntry>()
        assertEquals(setOf("keep-a", "keep-b"), rows.mapNotNull { it.savedId }.toSet())
        assertTrue(model.entries.none { it is MessageEntry })
    }

    @Test
    fun accountSwitchControlsCreateGateButNotExistingEdit() {
        assertFalse(canCreateContact(0))
        assertTrue(canCreateContact(1))
        assertTrue(canCreateContact(3))

        assertFalse(contactSaveAllowed(canCreate = false, isNew = true))
        assertTrue(contactSaveAllowed(canCreate = false, isNew = false))
        assertTrue(contactSaveAllowed(canCreate = true, isNew = true))
        assertTrue(contactSaveAllowed(canCreate = true, isNew = false))

        assertEquals(CONTACT_CREATE_NEEDS_ACCOUNT, contactCreateDeniedMessage(false))
        assertNull(contactCreateDeniedMessage(true))

        assertTrue(shouldCloseNewContactDraft(canCreate = false, isNewDraft = true))
        assertFalse(shouldCloseNewContactDraft(canCreate = false, isNewDraft = false))
        assertFalse(shouldCloseNewContactDraft(canCreate = true, isNewDraft = true))
    }
}
