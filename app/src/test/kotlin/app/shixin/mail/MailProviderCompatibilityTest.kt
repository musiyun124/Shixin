package app.shixin.mail

import com.sun.mail.imap.IMAPSSLStore
import com.sun.mail.imap.IMAPStore
import com.sun.mail.smtp.SMTPSSLTransport
import com.sun.mail.smtp.SMTPTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Properties
import java.util.ServiceLoader
import javax.mail.Multipart
import javax.mail.Provider
import javax.mail.Session
import javax.mail.internet.MimeMessage

class MailProviderCompatibilityTest {
    @Test
    fun discoversAndInstantiatesImapAndSmtpProvidersWithoutConnecting() {
        // Session can synthesize defaults when provider resources are missing.
        val providers = ServiceLoader.load(Provider::class.java).associateBy { it.protocol }
        val session = Session.getInstance(Properties())
        session.getStore(providers.getValue("imap")).use { assertEquals(IMAPStore::class.java, it.javaClass) }
        session.getStore(providers.getValue("imaps")).use { assertEquals(IMAPSSLStore::class.java, it.javaClass) }
        session.getTransport(providers.getValue("smtp")).use { assertEquals(SMTPTransport::class.java, it.javaClass) }
        session.getTransport(providers.getValue("smtps")).use { assertEquals(SMTPSSLTransport::class.java, it.javaClass) }
    }

    @Test
    fun composedMimeRoundTripsUtf8HeadersBodyAndBinaryAttachment() {
        val from = "writer@example.invalid"
        // Avoid a local hostname lookup when JavaMail generates the Message-ID.
        val session = Session.getInstance(Properties().apply { setProperty("mail.from", from) })
        val bytes = ByteArray(257) { it.toByte() }
        val spec = FileSpec("报告 1.bin", "application/octet-stream", bytes.size)
        val draft = Draft(
            to = "reader@example.invalid", subject = "回复：本周报告", body = "请查收附件。",
            parent = "<original@example.invalid>", files = listOf(spec)
        )
        val wire = ByteArrayOutputStream()
        composeMime(session, from, draft, listOf(MailFile(spec, bytes))).writeTo(wire)
        val received = MimeMessage(session, wire.toByteArray().inputStream())

        assertEquals(draft.subject, received.subject)
        assertEquals(draft.parent, received.getHeader("In-Reply-To").single())
        assertTrue(received.isMimeType("multipart/mixed"))
        assertEquals(draft.body, imapFolderBody(received)?.plain)

        val source = "imap:INBOX:42"
        val file = imapFiles(received, source).single()
        assertEquals(spec.name, file.name)
        assertEquals(spec.mime, file.mime)
        val part = (received.content as Multipart).getBodyPart(file.path.single())
        assertEquals("base64", part.getHeader("Content-Transfer-Encoding").single())
        assertArrayEquals(bytes, imapFileBytes(received, file, source, bytes.size))
    }
}
