package app.shixin.mail

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.mail.AuthenticationFailedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import org.junit.Assert.*
import org.junit.Test

class DeliveryTransportTest {
    @Test fun smtpPreparationFailureIsDefinitelyNotSubmitted() {
        var submitted = false
        val failure = assertThrows(DeliveryNotSubmitted::class.java) {
            submitOnce<Unit>(prepare = { throw AuthenticationFailedException() },
                submit = { submitted = true }, close = {})
        }
        assertTrue(failure.cause is AuthenticationFailedException)
        assertFalse(submitted)
    }

    @Test fun everyGenericSubmitFailureStaysUnknownEvenWhenItLooksLikeAuthentication() {
        for (error in listOf(IOException("lost reply"), AuthenticationFailedException())) {
            var closed = false
            val actual = assertThrows(Exception::class.java) {
                submitOnce(prepare = { Unit }, submit = { throw error }, close = { closed = true })
            }
            assertSame(error, actual)
            assertFalse(actual is DeliveryNotSubmitted)
            assertTrue(closed)
        }
    }

    @Test fun smtpQuitFailureCannotOverrideSuccessfulAcceptanceOrSubmitError() {
        submitOnce(prepare = { Unit }, submit = {}, close = { throw IOException("QUIT") })
        val original = IOException("DATA")
        val actual = assertThrows(IOException::class.java) {
            submitOnce(prepare = { Unit }, submit = { throw original }, close = { throw IOException("QUIT") })
        }
        assertSame(original, actual)
    }

    @Test fun gmailOnlyMessageAcknowledgementCanConfirmAcceptance() {
        confirmGoogleAcceptance(200) { "{\"id\":\"message-id\",\"threadId\":\"thread\"}" }
        confirmGoogleAcceptance(200) { """ {"labelIds":["SENT"],"id":"ok","payload":{"other":1}}  """ }
        for (body in listOf(
            "", "not json", "{}", """{"id":""}""", """{"id":"  "}""", """{"id":123}""", """{"id":null}""",
            """{"id":true}""", """{"id":{}}""", """{"payload":{"id":"nested"}}""", """[{"id":"x"}]""",
            """{"id":"x","error":{"code":400}}""", """{"error":null,"id":"x"}""",
            """{"id":"x","id":"y"}""", """{"id":"x"} trailing""", """{"id":"x"} {}""",
            "{\"id\":\"x\"", """{'id':'x'}""", """{"id":"x","extra":[1,]}"""
        )) {
            val failure = assertThrows(Exception::class.java) { confirmGoogleAcceptance(200) { body } }
            assertFalse(failure is DeliveryNotSubmitted)
        }
        val _ = assertThrows(IOException::class.java) { confirmGoogleAcceptance(200) { throw IOException("truncated") } }
    }

    @Test fun gmailExplicitClientRejectionIsNotSubmittedButServerErrorsAndThrottleRemainUnknown() {
        for (status in listOf(400, 401, 403, 404, 405, 413, 415, 422)) {
            val error = assertThrows(DeliveryNotSubmitted::class.java) {
                confirmGoogleAcceptance(status) { error("must not read body") }
            }
            assertEquals(status, (error.cause as SendRejected).status)
        }
        for (status in listOf(301, 408, 409, 429, 500, 502, 503)) {
            val error = assertThrows(SendRejected::class.java) { confirmGoogleAcceptance(status) { "{}" } }
            assertEquals(status, error.status)
        }
    }

    @Test fun expiredDeadlineClosesTrackedResourcesAndRejectsNewOnes() {
        val deadline = DeliveryDeadline(60_000)
        var firstClosed = false
        var lateClosed = false
        try {
            val _ = deadline.track(Closeable { firstClosed = true })
            deadline.expire()
            assertTrue(firstClosed)
            val _ = assertThrows(SocketTimeoutException::class.java) { deadline.check() }
            val _ = assertThrows(SocketTimeoutException::class.java) { val _ = deadline.track(Closeable { lateClosed = true }) }
            assertTrue(lateClosed)
        } finally { deadline.close() }
    }

    @Test fun normalCompletionCancelsDeadlineAndNeverClosesLaterUnrelatedResources() {
        var closed = false
        val deadline = DeliveryDeadline(60_000)
        val _ = deadline.track(Closeable { closed = true })
        deadline.close()
        deadline.expire()
        assertFalse(closed)
        val _ = assertThrows(SocketTimeoutException::class.java) { val _ = deadline.track(Closeable {}) }
    }

    @Test fun failingResourceCloseDoesNotPreventUnderlyingSocketClosure() {
        val deadline = DeliveryDeadline(60_000)
        val socket = Socket()
        try {
            val _ = deadline.track(Closeable { throw IOException("close") })
            val _ = deadline.track(socket)
            deadline.expire()
            assertTrue(socket.isClosed)
        } finally { deadline.close(); socket.close() }
    }

    @Test fun plainFactoryRegistersActualSocketForDeadlineClose() {
        val deadline = DeliveryDeadline(60_000)
        try {
            val socket = DeliverySocketFactory(deadline).createSocket()
            assertFalse(socket.isClosed)
            deadline.expire()
            assertTrue(socket.isClosed)
        } finally { deadline.close() }
    }

    private class WrapFactory(private val wrap: () -> Socket) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = emptyArray()
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket = wrap()
        override fun createSocket(host: String, port: Int): Socket = error("unexpected connect")
        override fun createSocket(host: InetAddress, port: Int): Socket = error("unexpected connect")
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = error("unexpected connect")
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = error("unexpected connect")
    }

    @Test fun tlsWrapFailureClosesOwnedUnderlyingSocketAndPreservesOriginalError() {
        DeliveryDeadline().use { deadline ->
            val failure = IOException("wrap failed")
            val factory = DeliverySslSocketFactory(deadline, WrapFactory { throw failure })
            for (owned in listOf(true, false)) {
                Socket().use { plain ->
                    val actual = assertThrows(IOException::class.java) {
                        val _ = factory.createSocket(plain, "mail.example.org", 465, owned)
                    }
                    assertSame(failure, actual)
                    assertEquals(owned, plain.isClosed)
                }
            }
        }
    }

    @Test fun invalidTlsDelegateClosesBothWrapperAndOwnedUnderlyingSocket() {
        DeliveryDeadline().use { deadline ->
            Socket().use { plain ->
                Socket().use { invalid ->
                    val factory = DeliverySslSocketFactory(deadline, WrapFactory { invalid })
                    val _ = assertThrows(IllegalStateException::class.java) {
                        val _ = factory.createSocket(plain, "mail.example.org", 465, true)
                    }
                    assertTrue(invalid.isClosed)
                    assertTrue(plain.isClosed)
                }
            }
        }
    }

    @Test fun sslFactoryKeepsSystemCipherSuitesAndTracksRealTlsSocket() {
        val deadline = DeliveryDeadline(60_000)
        try {
            val system = SSLSocketFactory.getDefault() as SSLSocketFactory
            val factory = DeliverySslSocketFactory(deadline, system)
            assertArrayEquals(system.defaultCipherSuites, factory.defaultCipherSuites)
            assertArrayEquals(system.supportedCipherSuites, factory.supportedCipherSuites)
            val socket = factory.createSocket() as SSLSocket
            assertEquals("HTTPS", socket.sslParameters.endpointIdentificationAlgorithm)
            assertTrue(socket.enabledProtocols.isNotEmpty())
            assertTrue(socket.enabledProtocols.all { it == "TLSv1.2" || it == "TLSv1.3" })
            deadline.expire()
            assertTrue(socket.isClosed)
        } finally { deadline.close() }
    }
}
