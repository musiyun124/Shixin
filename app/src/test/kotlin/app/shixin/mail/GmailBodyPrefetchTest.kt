package app.shixin.mail

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.security.cert.Certificate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Exercise the production page, HTTP status/stream handling, MIME and CID paths.
// Only the encrypted DB, authorization service and HTTPS connection are fixtures.
class GmailBodyPrefetchTest {
    private class Reply(val code: Int, val json: String = "", val onRead: (CountDownLatch) -> Unit = {}) :
        HttpsURLConnection(URI.create("https://example.org").toURL()) {
        private val disconnected = CountDownLatch(1)
        override fun connect() = Unit
        override fun disconnect() = disconnected.countDown()
        override fun usingProxy() = false
        override fun getCipherSuite() = "fixture"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getContentLengthLong() = -1L
        override fun getResponseCode(): Int {
            assertEquals("GET", requestMethod)
            onRead(disconnected)
            return code
        }
        override fun getInputStream() = ByteArrayInputStream(json.toByteArray())
    }

    private class Store(vararg uids: Long) : GmailBodyStore {
        override val slot = 44
        val expected = AccountIdentity("reader@example.org", true, "g1")
        val ids = JSONObject()
        val meta = JSONObject().put("user", expected.user).put("oauth", true).put("gen", expected.gen).put("ids", ids)
        val rows = uids.asList().associateWith {
            val _ = ids.put(it.toString(), "m$it")
            Letter(it, "Alice", "Title", 100L, true, false, slot = slot)
        }.toMutableMap()
        val events = mutableListOf<String>()
        val state = AtomicLong()
        override val version get() = state.get()
        var reply: (String) -> Reply = { mail(it) }
        var profile = expected.user.uppercase()
        var opens = 0
        override fun <T> locked(block: () -> T): T = synchronized(this, block)
        override fun info() = locked { JSONObject(meta.toString()) }
        override fun find(uid: Long) = rows[uid]
        override fun hasBody(mail: Letter) = rows[mail.uid]?.body != null
        override fun save(expected: AccountIdentity, row: Letter, body: MailBody) {
            assertTrue(Thread.holdsLock(this))
            assertEquals(this.expected, expected)
            assertEquals(rows[row.uid], row)
            assertFalse(hasBody(row))
            rows[row.uid] = row.copy(body = body.plain, html = body.html)
            val _ = state.incrementAndGet()
        }
        override fun authorize(user: String, io: GmailBodyIo): GoogleMail {
            assertFalse(Thread.holdsLock(this))
            assertEquals(expected.user, user)
            opens++
            return GoogleMail("fixture") { path ->
                assertFalse(Thread.holdsLock(this))
                val id = path.substringBefore('?').removePrefix("messages/")
                val _ = events.add(id)
                if (id == "profile") Reply(200, """{"emailAddress":"$profile"}""") else reply(id)
            }
        }
        fun mail(id: String, inline: Boolean = false, read: (CountDownLatch) -> Unit = {}): Reply {
            val headers = """"headers":[{"name":"From","value":"Alice"},{"name":"Subject","value":"Title"}]"""
            val text = if (inline) "<p>body</p><img src='cid:image'>" else "body"
            val data = Base64.getUrlEncoder().encodeToString(text.toByteArray())
            val payload = if (inline) """{$headers,"mimeType":"multipart/related","parts":[
                {"mimeType":"text/html","body":{"data":"$data"}},
                {"mimeType":"image/png","body":{"size":4,"attachmentId":"image"},
                 "headers":[{"name":"Content-ID","value":"<image>"}]}]}"""
                else """{$headers,"mimeType":"text/plain","body":{"data":"$data"}}"""
            return Reply(200, """{"id":"$id","internalDate":"100","payload":$payload}""", read)
        }
        fun page(current: List<Letter> = rows.values.toList(), previous: JSONObject? = null, ms: Long = 10_000): BodyWork? {
            var captured: BodyWork? = null
            registerGmailBodies(this, expected, current, ids, previous, ms) { slot, owner, work ->
                assertEquals(this.slot, slot)
                assertEquals(fingerprint(slot.toString(), expected.user.lowercase()), owner)
                assertNull(captured)
                captured = work
            }
            return captured
        }
        fun work() = checkNotNull(page())
    }

    @Test fun publishFirstThenReadLazilyAndKeepLatestFlags() {
        val db = Store(3)
        markSetupPending(db.meta, db.expected)
        assertNull(db.page())
        assertTrue(clearSetupPending(db.meta, db.expected))
        val _ = db.meta.put("autoCache", false)
        assertNull(db.page())
        val _ = db.meta.remove("autoCache")
        registerGmailBodies(db, db.expected, db.rows.values.toList(), db.ids, null) { _, _, _ -> error("queue unavailable") }
        val work = db.work()
        assertEquals(0, db.opens)
        db.reply = { id -> db.mail(id) { db.rows[3L] = db.rows.getValue(3L).copy(star = true) } }
        work.run { true }
        val row = db.rows.getValue(3L)
        assertTrue(row.unread && row.star)
        assertEquals("body", row.body)
        assertEquals(listOf("profile", "m3"), db.events)
        assertNull(db.page())
    }

    @Test fun emptyHistoryRetriesTheActualOldPageOnceWithoutTrustingUidOrder() {
        val db = Store(77, 1, 98, 15)
        val page = listOf(1L, 98L, 15L).map { db.rows.getValue(it) }
        val hints = GmailInboxCoverage("123").json()
        rememberGmailPage(hints, page, db.ids)
        val originalKey = checkNotNull(db.page(page)).key
        assertEquals(originalKey, checkNotNull(db.page(emptyList(), hints)).key)
        val _ = db.ids.put("98", "different")
        db.rows[15L] = db.rows.getValue(15L).copy(title = "replacement")
        val retry = checkNotNull(db.page(emptyList(), hints))
        assertNotEquals(originalKey, retry.key)
        retry.run { true }
        assertEquals(listOf("profile", "m1"), db.events)
        assertEquals("body", db.rows.getValue(1L).body)
        checkNotNull(db.page(emptyList(), hints)).run { true }
        assertEquals(1, db.opens)
        val next = GmailInboxCoverage("124").json()
        rememberGmailPage(next, emptyList(), db.ids)
        assertNull(db.page(emptyList(), next))
    }

    @Test fun sourceOrGenerationChangesCannotOverwriteANewerBody() {
        val edits = listOf<(Store) -> Unit>(
            { val _ = it.meta.put("gen", "g2") },
            { val _ = it.meta.put("oauth", false) },
            { val _ = it.meta.put("autoCache", false) },
            { val _ = it.meta.put("key", "unexpected") },
            { markSetupPending(it.meta, it.expected) },
            { val _ = it.ids.put("1", "replaced") },
            { it.rows[1L] = it.rows.getValue(1L).copy(time = 200) },
            { it.rows[1L] = it.rows.getValue(1L).copy(body = "foreground") },
            { val _ = it.rows.remove(1L) }
        )
        for (edit in edits) {
            val db = Store(1)
            db.reply = { id -> db.mail(id) { edit(db) } }
            db.work().run { true }
            assertEquals(listOf("profile", "m1"), db.events)
            assertNotEquals("body", db.rows[1L]?.body)
        }
        val wrong = Store(1)
        wrong.profile = "wrong@example.org"
        wrong.work().run { true }
        assertEquals(listOf("profile"), wrong.events)
        val stale = Store(1)
        stale.reply = { stale.mail("m2") }
        stale.work().run { true }
        assertNull(stale.rows[1L]?.body)
    }

    @Test fun brokenMessagesAreLocalButQuotaAndConsentStopEvenInsideCid() {
        for (code in listOf(401, 403, 429)) {
            val db = Store(1, 2, 3)
            db.reply = { when (it) {
                "m1" -> Reply(404)
                "m2" -> db.mail(it, inline = true)
                else -> Reply(code)
            } }
            db.work().run { true }
            assertEquals(listOf("profile", "m1", "m2", "m2/attachments/image"), db.events)
            assertTrue(db.rows.values.none { it.body != null })
        }
        val failing = Store(1, 2, 3)
        failing.reply = { Reply(503) }
        failing.work().run { true }
        assertEquals(listOf("profile", "m1", "m2"), failing.events)
    }

    @Test fun deadlineDisconnectsBlockedCidAndGivesNextRowANewBudget() {
        val db = Store(1, 2)
        db.reply = { when (it) {
            "m1" -> db.mail(it, inline = true)
            "m1/attachments/image" -> Reply(200) { closed ->
                assertTrue(closed.await(5, TimeUnit.SECONDS))
                throw IOException("disconnected")
            }
            else -> db.mail(it)
        } }
        checkNotNull(db.page(ms = 1200)).run { true }
        assertEquals(listOf("profile", "m1", "m1/attachments/image", "m2"), db.events)
        assertNull(db.rows[1L]?.body)
        assertEquals("body", db.rows[2L]?.body)
    }

    @Test fun cancellationAndDisablingTheSettingAbortAnInFlightConnection() {
        for (disable in listOf(false, true)) {
            val db = Store(1, 2)
            val work = db.work()
            db.reply = { id -> db.mail(id) { closed ->
                if (disable) db.locked {
                    val _ = db.meta.put("autoCache", false)
                    val _ = db.state.incrementAndGet()
                } else work.cancel()
                assertTrue(closed.await(4, TimeUnit.SECONDS))
                throw IOException("disconnected")
            } }
            work.run { true }
            assertTrue(db.rows.values.none { it.body != null })
            assertEquals(listOf("profile", "m1"), db.events)
        }
    }

    @Test fun ownerConflictAndEarlyCancelLeaveThePageRenewable() {
        val db = Store(1, 2)
        val first = db.work()
        first.cancel()
        first.run { true }
        val next = first.renewed()
        val owner = fingerprint(db.slot.toString(), db.expected.user)
        val _ = MailSyncCoordinator.run(owner, SyncPolicy.WAIT) { next.run { true } }
        assertEquals(0, db.opens)
        db.rows[2L] = db.rows.getValue(2L).copy(body = "foreground")
        next.renewed().run { true }
        assertEquals(listOf("profile", "m1"), db.events)
        assertEquals("foreground", db.rows[2L]?.body)
    }
}
