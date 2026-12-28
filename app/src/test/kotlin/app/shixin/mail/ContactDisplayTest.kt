package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactDisplayTest {
    @Test
    fun singleValidFromResolvesAndPreservesSourceNameAndAddress() {
        val raw = "Alice Example <Alice.Example@Example.COM>"
        val contact = contactFor(raw, emptySet())
        assertNotNull(contact)
        assertEquals("Alice Example", contact!!.name)
        assertEquals("Alice.Example@Example.COM", contact.address)
        assertEquals("alice.example@example.com", contact.key)

        val display = contactDisplay(raw, "fallback", ContactBook(), emptySet())
        assertEquals("Alice Example", display.name)
        assertNull(display.saved)
        assertEquals(contact, display.contact)
    }

    @Test
    fun bareDisplayNameCannotImpersonateSavedContact() {
        val book = ContactBook(
            listOf(
                SavedContact(
                    id = "saved-alice",
                    name = "Alice",
                    emails = listOf("alice@example.com"),
                    vip = true
                )
            )
        )

        assertNull(contactFor("Alice", emptySet()))
        assertNull(contactFrom("Alice"))
        val display = contactDisplay("Alice", "外部发件人", book, emptySet())
        assertEquals(ContactDisplay("外部发件人", null, null), display)
    }

    @Test
    fun multipleAddressesAreRejected() {
        val raw = "alice@example.com, bob@example.com"
        assertNull(contactFrom(raw))
        assertNull(contactFor(raw, emptySet()))
        val display = contactDisplay(raw, "回退名", ContactBook(), emptySet())
        assertEquals("回退名", display.name)
        assertNull(display.contact)
    }

    @Test
    fun groupSyntaxIsRejected() {
        val raw = "Team: alice@example.com, bob@example.com;"
        assertNull(contactFrom(raw))
        assertNull(contactFor(raw, emptySet()))
        val display = contactDisplay(raw, "回退名", ContactBook(), emptySet())
        assertEquals("回退名", display.name)
        assertNull(display.saved)
        assertNull(display.contact)
    }

    @Test
    fun newlineHeaderInjectionIsRejected() {
        val raw = "Alice <alice@example.com>\r\nBcc: evil@example.com"
        assertNull(contactFrom(raw))
        assertNull(contactFor(raw, emptySet()))
        assertNull(contactDisplay(raw, "回退名", ContactBook(), emptySet()).contact)
    }

    @Test
    fun controlCharactersAreRejected() {
        val raw = "Alice\u0007 <alice@example.com>"
        assertNull(contactFrom(raw))
        assertNull(contactFor(raw, emptySet()))
        assertNull(contactDisplay(raw, "回退名", ContactBook(), emptySet()).contact)
    }

    @Test
    fun ownMailboxIsExcludedCaseInsensitively() {
        val own = setOf("me@example.com")
        val raw = "ME <ME@EXAMPLE.COM>"

        assertNotNull(contactFrom(raw))
        assertNull(contactFor(raw, own))
        val display = contactDisplay(raw, "我自己", ContactBook(), own)
        assertEquals(ContactDisplay("我自己", null, null), display)
    }

    @Test
    fun savedContactMultiEmailAliasUsesLabelAndVipWhileKeepingSource() {
        val saved = SavedContact(
            id = "contact-1",
            name = "小王",
            emails = listOf("work@example.com", "alias@example.com"),
            vip = true
        )
        val book = ContactBook(listOf(saved))
        val raw = "Alias Sender <ALIAS@Example.COM>"

        val display = contactDisplay(raw, "回退名", book, emptySet())
        assertEquals("小王", display.name)
        assertEquals(saved, display.saved)
        assertTrue(display.saved!!.vip)
        assertEquals(MailContact("Alias Sender", "ALIAS@Example.COM"), display.contact)
    }

    @Test
    fun savedContactWithBlankLabelFallsBackToPrimaryEmail() {
        val saved = SavedContact(
            id = "contact-2",
            name = "",
            emails = listOf("primary@example.com", "second@example.com"),
            vip = false
        )
        val book = ContactBook(listOf(saved))

        val display = contactDisplay("Second <second@example.com>", "回退名", book, emptySet())
        assertEquals("primary@example.com", display.name)
        assertEquals(saved, display.saved)
        assertEquals(MailContact("Second", "second@example.com"), display.contact)
    }

    @Test
    fun missingContactUsesFallbackAndBlankFallbackBecomesUnknownSender() {
        val display = contactDisplay("not-an-address", "通知发件人", ContactBook(), emptySet())
        assertEquals(ContactDisplay("通知发件人", null, null), display)

        val blankFallback = contactDisplay("not-an-address", "   ", ContactBook(), emptySet())
        assertEquals(ContactDisplay("未知发件人", null, null), blankFallback)

        val emptyRaw = contactDisplay("", "", ContactBook(), emptySet())
        assertEquals(ContactDisplay("未知发件人", null, null), emptyRaw)
    }
}
