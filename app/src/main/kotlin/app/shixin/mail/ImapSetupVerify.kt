package app.shixin.mail

import com.sun.mail.imap.IMAPFolder
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.mail.AuthenticationFailedException
import javax.mail.Folder
import javax.mail.MessagingException
import javax.net.SocketFactory
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.suspendCancellableCoroutine

internal const val IMAP_VERIFY_TIMEOUT_MS = 20_000L
internal const val IMAP_VERIFY_CONNECT_TIMEOUT_MS = 8_000

internal enum class ImapVerifyError(val userMessage: String) {
    AUTH("登录失败，请检查邮箱地址和授权码后重试"),
    TIMEOUT("验证超时，请检查网络后重试"),
    TLS("安全连接失败，请检查服务器地址和安全类型后重试"),
    NETWORK("无法连接邮箱服务器，请检查服务器地址、端口和网络后重试"),
    CONFIG("邮箱服务器配置无效，请检查收件服务器和端口"),
    INBOX("无法读取收件箱，请检查服务器配置后重试"),
    SERVER("邮箱服务器返回错误，请稍后重试"),
    UNKNOWN("验证失败，请检查网络、邮箱地址和授权码后重试")
}

internal sealed interface ImapVerifyResult {
    data object Verified : ImapVerifyResult
    data object Cancelled : ImapVerifyResult
    data object TimedOut : ImapVerifyResult
    data class Failed(val error: ImapVerifyError) : ImapVerifyResult
}

internal fun imapVerifyFailureMessage(result: ImapVerifyResult): String = when (result) {
    ImapVerifyResult.Verified -> ""
    ImapVerifyResult.Cancelled -> "已取消验证"
    ImapVerifyResult.TimedOut -> ImapVerifyError.TIMEOUT.userMessage
    is ImapVerifyResult.Failed -> result.error.userMessage
}

// Deliberately maps only a small, fixed set of failure categories. Raw server or
// library messages may contain addresses, credentials or host details and are never
// surfaced to the UI.
internal fun classifyImapVerifyError(error: Throwable): ImapVerifyError {
    val chain = generateSequence(error) { it.cause }.take(10).toList()
    if (chain.any { it is ImapVerifyConfigException }) return ImapVerifyError.CONFIG
    if (chain.any { it is AuthenticationFailedException }) return ImapVerifyError.AUTH
    if (chain.any { it is SocketTimeoutException || it is TimeoutException }) return ImapVerifyError.TIMEOUT
    if (chain.any { it is SSLException }) return ImapVerifyError.TLS
    if (chain.any {
            it is UnknownHostException || it is ConnectException || it is NoRouteToHostException ||
                it is PortUnreachableException || it is SocketException
        }) return ImapVerifyError.NETWORK
    if (chain.any { it is ImapVerifyInboxException }) return ImapVerifyError.INBOX
    if (chain.any { it is MessagingException }) return ImapVerifyError.SERVER
    return ImapVerifyError.UNKNOWN
}

internal class ImapVerifyCancelled : RuntimeException()
internal class ImapVerifyInboxException(cause: Throwable? = null) : Exception(cause)
internal class ImapVerifyConfigException : Exception()

// Explicit candidate configuration only: never consult or publish MailRouting.
internal fun normalizeExplicitImapConfig(cfg: AccountSettings, user: String): AccountSettings? {
    val host = cfg.imapHost.trim().ifBlank { AccountSettings.defaults(user).imapHost.trim() }
    if (!validServerHost(host)) return null
    if (cfg.imapPort !in 1..65535) return null
    return cfg.copy(imapHost = host, imapPort = cfg.imapPort)
}

internal class ImapVerifySession(
    private val closeAsync: (() -> Unit) -> Unit = ImapVerifyRuntime.shared::closeAsync
) {
    private enum class State { RUNNING, VERIFIED, FAILED, CANCELLED, TIMED_OUT }

    private val lock = Any()
    @Volatile private var state = State.RUNNING
    private var terminal: ImapVerifyResult = ImapVerifyResult.Cancelled
    private val resources = ArrayList<() -> Unit>()
    private var inboxCallback: (() -> Unit)? = null

    fun setInboxCallback(callback: () -> Unit) {
        synchronized(lock) {
            if (state == State.RUNNING) inboxCallback = callback
        }
    }

    // Runs only while the session is still RUNNING, under the same lock as finish(),
    // so a late callback after timeout/cancellation can never fire.
    fun notifyInbox() {
        synchronized(lock) {
            if (state != State.RUNNING) throw ImapVerifyCancelled()
            val callback = inboxCallback ?: return
            inboxCallback = null
            callback()
        }
    }

    fun ensureActive() {
        if (state != State.RUNNING) throw ImapVerifyCancelled()
    }

    // Registration and cancellation share one short lock. A resource registered after
    // cancellation is immediately scheduled for closing and rejected; the late worker
    // can therefore never keep using a socket/store past the terminal decision.
    fun attach(close: () -> Unit): Boolean {
        val closeNow = synchronized(lock) {
            if (state != State.RUNNING) true else {
                resources.add(close)
                false
            }
        }
        if (closeNow) {
            closeAsync { val _ = runCatching { close() } }
            return false
        }
        return true
    }

    fun cancel(): Boolean = finish(State.CANCELLED, ImapVerifyResult.Cancelled)

    fun timeout(): Boolean = finish(State.TIMED_OUT, ImapVerifyResult.TimedOut)

    fun completeVerified(): Boolean = finish(State.VERIFIED, ImapVerifyResult.Verified)

    fun completeFailed(error: ImapVerifyError): Boolean =
        finish(State.FAILED, ImapVerifyResult.Failed(error))

    private fun finish(next: State, result: ImapVerifyResult): Boolean {
        val closing: List<() -> Unit>
        synchronized(lock) {
            if (state != State.RUNNING) return false
            state = next
            terminal = result
            // Close sockets (attached last) before store.close(), which can block.
            closing = resources.asReversed().toList()
            resources.clear()
        }
        if (closing.isNotEmpty()) {
            closeAsync { closing.forEach { close -> val _ = runCatching { close() } } }
        }
        return true
    }

    fun terminalResult(): ImapVerifyResult = synchronized(lock) { terminal }
}

// Delegating factories only for the verification path. They preserve the JVM/Android
// default TLS trust and hostname checks, tighten endpoint identification/protocols,
// and register every created socket so cancellation/timeout can close it immediately.
internal class ImapTrackingSocketFactory(
    private val session: ImapVerifySession,
    private val connectTimeoutMs: Int = IMAP_VERIFY_CONNECT_TIMEOUT_MS
) : SocketFactory() {
    private fun track(socket: Socket): Socket {
        if (!session.attach { val _ = runCatching { socket.close() } }) throw ImapVerifyCancelled()
        return socket
    }

    private fun connect(socket: Socket, address: InetSocketAddress, local: InetAddress?, localPort: Int): Socket {
        try {
            if (local != null) socket.bind(InetSocketAddress(local, localPort))
            socket.connect(address, connectTimeoutMs)
            return socket
        } catch (t: Throwable) {
            val _ = runCatching { socket.close() }
            throw t
        }
    }

    override fun createSocket(): Socket = track(Socket())

    override fun createSocket(host: String, port: Int): Socket =
        connect(createSocket(), InetSocketAddress(host, port), null, 0)

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        connect(createSocket(), InetSocketAddress(host, port), localHost, localPort)

    override fun createSocket(host: InetAddress, port: Int): Socket =
        connect(createSocket(), InetSocketAddress(host, port), null, 0)

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        connect(createSocket(), InetSocketAddress(address, port), localAddress, localPort)
}

internal class ImapTrackingSslSocketFactory(
    private val session: ImapVerifySession,
    private val delegate: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    private val connectTimeoutMs: Int = IMAP_VERIFY_CONNECT_TIMEOUT_MS
) : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    private fun harden(socket: SSLSocket) {
        val _ = runCatching {
            val params = socket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            socket.sslParameters = params
        }
        val _ = runCatching {
            val allowed = socket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }
            if (allowed.isNotEmpty()) socket.enabledProtocols = allowed.toTypedArray()
        }
    }

    private fun track(socket: Socket): Socket {
        if (!session.attach { val _ = runCatching { socket.close() } }) throw ImapVerifyCancelled()
        return socket
    }

    private fun createTracked(): Socket {
        val socket = delegate.createSocket()
        if (socket is SSLSocket) harden(socket)
        return track(socket)
    }

    private fun connect(socket: Socket, address: InetSocketAddress, local: InetAddress?, localPort: Int): Socket {
        try {
            if (local != null) socket.bind(InetSocketAddress(local, localPort))
            socket.connect(address, connectTimeoutMs)
            return socket
        } catch (t: Throwable) {
            val _ = runCatching { socket.close() }
            throw t
        }
    }

    override fun createSocket(): Socket = createTracked()

    override fun createSocket(host: String, port: Int): Socket =
        connect(createTracked(), InetSocketAddress(host, port), null, 0)

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        connect(createTracked(), InetSocketAddress(host, port), localHost, localPort)

    override fun createSocket(host: InetAddress, port: Int): Socket =
        connect(createTracked(), InetSocketAddress(host, port), null, 0)

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        connect(createTracked(), InetSocketAddress(address, port), localAddress, localPort)

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
        val wrapped: Socket
        try {
            session.ensureActive()
            wrapped = delegate.createSocket(s, host, port, autoClose)
            if (wrapped is SSLSocket) harden(wrapped)
        } catch (t: Throwable) {
            val _ = runCatching { s.close() }
            throw t
        }
        // Break underlying I/O before TLS shutdown can wait on a blocked reader.
        // attach() also schedules this cleanup when cancellation has already won.
        if (!session.attach {
                val _ = runCatching { s.close() }
                val _ = runCatching { wrapped.close() }
            }) throw ImapVerifyCancelled()
        return wrapped
    }
}

internal interface ImapVerifyTransport {
    fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession)
}

internal object RealImapVerifyTransport : ImapVerifyTransport {
    override fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession) {
        withMailStore(user, secret, cfg, session) { store ->
            session.ensureActive()
            session.notifyInbox()
            session.ensureActive()
            val folder = try {
                store.getFolder(cfg.imapPrefix + "INBOX") as? IMAPFolder
                    ?: throw ImapVerifyInboxException()
            } catch (e: ImapVerifyCancelled) {
                throw e
            } catch (e: Exception) {
                throw ImapVerifyInboxException(e)
            }
            try {
                folder.open(Folder.READ_ONLY)
            } catch (e: ImapVerifyCancelled) {
                throw e
            } catch (e: Exception) {
                throw ImapVerifyInboxException(e)
            }
            session.ensureActive()
            if (folder.uidValidity <= 0L) throw ImapVerifyInboxException()
        }
    }
}

internal class ImapVerifyRuntime(
    verifyThreads: Int = 2,
    cleanupThreads: Int = 2
) {
    private val verifyPool = ThreadPoolExecutor(
        verifyThreads.coerceAtLeast(1),
        verifyThreads.coerceAtLeast(1),
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(16),
        daemonThreadFactory("shixin-imap-verify"),
        ThreadPoolExecutor.AbortPolicy()
    )
    private val cleanupPool = ThreadPoolExecutor(
        cleanupThreads.coerceAtLeast(1),
        cleanupThreads.coerceAtLeast(1),
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(),
        daemonThreadFactory("shixin-imap-close")
    )
    private val scheduler = Executors.newSingleThreadScheduledExecutor(
        daemonThreadFactory("shixin-imap-deadline")
    )

    fun submit(task: () -> Unit): Future<*> {
        // Apply backpressure before opening more connections. Already admitted
        // probes must always be able to enqueue cleanup without blocking callers.
        if (cleanupPool.queue.size >= MAX_PENDING_CLOSES) throw RejectedExecutionException()
        return verifyPool.submit { task() }
    }

    fun schedule(delayMs: Long, task: () -> Unit): ScheduledFuture<*> =
        scheduler.schedule({ task() }, delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)

    fun closeAsync(close: () -> Unit) {
        val task = Runnable { val _ = runCatching { close() } }
        try {
            cleanupPool.execute(task)
        } catch (_: RejectedExecutionException) {
            // A worker can register a late socket even after runtime shutdown.
            lateCleanup.execute(task)
        }
    }

    internal fun shutdown() {
        verifyPool.shutdownNow()
        scheduler.shutdownNow()
        cleanupPool.shutdown()
    }

    companion object {
        private const val MAX_PENDING_CLOSES = 32
        private val lateCleanup = Executors.newSingleThreadExecutor(daemonThreadFactory("shixin-imap-late-close"))
        val shared = ImapVerifyRuntime()

        private fun daemonThreadFactory(prefix: String): ThreadFactory =
            object : ThreadFactory {
                private val counter = AtomicInteger(1)
                override fun newThread(r: Runnable): Thread =
                    Thread(r, "$prefix-${counter.getAndIncrement()}").apply { isDaemon = true }
            }
    }
}

internal suspend fun verifyNewImapAccount(
    cfg: AccountSettings,
    user: String,
    secret: String,
    timeoutMs: Long = IMAP_VERIFY_TIMEOUT_MS,
    transport: ImapVerifyTransport = RealImapVerifyTransport,
    runtime: ImapVerifyRuntime = ImapVerifyRuntime.shared,
    onInbox: () -> Unit = {}
): ImapVerifyResult {
    val explicit = normalizeExplicitImapConfig(cfg, user)
        ?: return ImapVerifyResult.Failed(ImapVerifyError.CONFIG)
    return suspendCancellableCoroutine { continuation ->
        val session = ImapVerifySession { close -> runtime.closeAsync(close) }
        session.setInboxCallback(onInbox)
        val done = AtomicBoolean(false)
        val timeoutFuture = AtomicReference<ScheduledFuture<*>?>(null)
        val taskFuture = AtomicReference<Future<*>?>(null)
        fun complete(result: ImapVerifyResult) {
            if (!done.compareAndSet(false, true)) return
            timeoutFuture.getAndSet(null)?.cancel(false)
            continuation.resumeWith(Result.success(result))
        }
        continuation.invokeOnCancellation {
            done.set(true)
            timeoutFuture.getAndSet(null)?.cancel(false)
            session.cancel()
            taskFuture.getAndSet(null)?.cancel(true)
        }
        if (!continuation.isActive) {
            done.set(true)
            session.cancel()
            return@suspendCancellableCoroutine
        }
        val scheduled = try {
            runtime.schedule(timeoutMs.coerceAtLeast(1L)) {
                if (session.timeout()) {
                    taskFuture.getAndSet(null)?.cancel(true)
                    complete(ImapVerifyResult.TimedOut)
                }
            }
        } catch (e: RejectedExecutionException) {
            session.cancel()
            complete(ImapVerifyResult.Failed(ImapVerifyError.UNKNOWN))
            return@suspendCancellableCoroutine
        }
        timeoutFuture.set(scheduled)
        if (!continuation.isActive || done.get()) {
            scheduled.cancel(false)
            timeoutFuture.compareAndSet(scheduled, null)
            session.cancel()
            return@suspendCancellableCoroutine
        }
        val future = try {
            runtime.submit {
                val outcome: ImapVerifyResult = try {
                    session.ensureActive()
                    transport.verify(explicit, user, secret, session)
                    if (session.completeVerified()) ImapVerifyResult.Verified else session.terminalResult()
                } catch (e: ImapVerifyCancelled) {
                    session.terminalResult()
                } catch (e: Exception) {
                    val error = classifyImapVerifyError(e)
                    if (session.completeFailed(error)) ImapVerifyResult.Failed(error) else session.terminalResult()
                } catch (t: Throwable) {
                    if (session.completeFailed(ImapVerifyError.UNKNOWN)) ImapVerifyResult.Failed(ImapVerifyError.UNKNOWN)
                    else session.terminalResult()
                }
                complete(outcome)
            }
        } catch (e: RejectedExecutionException) {
            val outcome = if (session.completeFailed(ImapVerifyError.UNKNOWN)) {
                ImapVerifyResult.Failed(ImapVerifyError.UNKNOWN)
            } else session.terminalResult()
            complete(outcome)
            return@suspendCancellableCoroutine
        }
        taskFuture.set(future)
        if (done.get() || !continuation.isActive) {
            future.cancel(true)
        }
    }
}
