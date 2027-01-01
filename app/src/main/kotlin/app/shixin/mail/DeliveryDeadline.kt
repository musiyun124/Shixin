package app.shixin.mail

import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

// One shared daemon scheduler; each attempt cancels/removes its deadline on close.
// Closing the actual sockets, not merely cancelling a coroutine, breaks blocked IO.
internal class DeliveryDeadline(timeoutMs: Long = 120_000L) : Closeable {
    private val expired = AtomicBoolean(false)
    private val resources = ArrayList<Closeable>()
    private var finished = false
    private val deadline = scheduler.schedule(Runnable { expire() }, timeoutMs, TimeUnit.MILLISECONDS)

    private fun checkCurrent() { if (expired.get()) throw SocketTimeoutException("Delivery deadline") }
    fun check() = checkCurrent()

    fun <T : Closeable> track(resource: T): T {
        val reject = synchronized(resources) {
            if (finished || expired.get()) true else { resources.add(resource); false }
        }
        if (reject) {
            try { resource.close() } catch (_: Exception) { }
            throw SocketTimeoutException("Delivery deadline")
        }
        return resource
    }

    internal fun expire() {
        val close = synchronized(resources) {
            if (finished || !expired.compareAndSet(false, true)) return
            resources.toList().also { resources.clear() }
        }
        // Underlying sockets are registered before TLS wrappers.
        close.forEach { try { it.close() } catch (_: Exception) { } }
    }

    override fun close() {
        synchronized(resources) { finished = true; resources.clear() }
        val _ = deadline.cancel(false)
    }

    companion object {
        private val scheduler = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "mail-delivery-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}

internal class DeliverySocketFactory(private val deadline: DeliveryDeadline) : SocketFactory() {
    private fun connect(host: InetSocketAddress, local: InetSocketAddress? = null): Socket {
        val socket = createSocket()
        try {
            if (local != null) socket.bind(local)
            deadline.check()
            socket.connect(host, 15_000)
            return socket
        } catch (e: Exception) { try { socket.close() } catch (_: Exception) { }; throw e }
    }
    override fun createSocket(): Socket = deadline.track(Socket())
    override fun createSocket(host: String, port: Int) = connect(InetSocketAddress(host, port))
    override fun createSocket(host: InetAddress, port: Int) = connect(InetSocketAddress(host, port))
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) =
        connect(InetSocketAddress(host, port), InetSocketAddress(local, localPort))
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) =
        connect(InetSocketAddress(host, port), InetSocketAddress(local, localPort))
}

internal class DeliverySslSocketFactory(
    private val deadline: DeliveryDeadline,
    private val delegate: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
) : SSLSocketFactory() {
    private val plain = DeliverySocketFactory(deadline)
    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    private inline fun <T> closeOnFailure(socket: Socket, owned: Boolean = true, action: () -> T): T {
        try {
            return action()
        } catch (failure: Throwable) {
            if (owned) try { socket.close() } catch (_: Throwable) { }
            throw failure
        }
    }

    private fun trackTls(socket: Socket): Socket = closeOnFailure(socket) {
        check(socket is SSLSocket)
        val parameters = socket.sslParameters
        parameters.endpointIdentificationAlgorithm = "HTTPS"
        socket.sslParameters = parameters
        val allowed = socket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }
        check(allowed.isNotEmpty())
        socket.enabledProtocols = allowed.toTypedArray()
        deadline.track(socket)
    }

    override fun createSocket(): Socket = trackTls(delegate.createSocket())
    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        closeOnFailure(s, owned = autoClose) {
            // Only an owned underlying socket may be closed separately from the TLS wrapper.
            if (autoClose) { val _ = deadline.track(s) }
            deadline.check()
            trackTls(delegate.createSocket(s, host, port, autoClose))
        }
    override fun createSocket(host: String, port: Int): Socket =
        createSocket(plain.createSocket(host, port), host, port, true)
    override fun createSocket(host: InetAddress, port: Int): Socket =
        createSocket(plain.createSocket(host, port), host.hostAddress ?: host.hostName, port, true)
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket =
        createSocket(plain.createSocket(host, port, local, localPort), host, port, true)
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket =
        createSocket(plain.createSocket(host, port, local, localPort), host.hostAddress ?: host.hostName, port, true)
}
