package app.shixin.mail

import java.util.concurrent.atomic.AtomicInteger

/**
 * 单份资源的纯 Kotlin 所有权凭证：生产者创建并持有未发布资源，
 * 通过 [publishToConsumer] 原子交接给消费者；任一方释放都只生效一次。
 */
internal class ExportPreviewLease<T : Any>(
    val resource: T,
    private val release: (T) -> Unit,
) {
    private val state = AtomicInteger(OWNED_BY_PRODUCER)

    val isReleased: Boolean get() = state.get() == RELEASED
    val isPublished: Boolean get() = state.get() == OWNED_BY_CONSUMER

    fun publishToConsumer(): Boolean = state.compareAndSet(OWNED_BY_PRODUCER, OWNED_BY_CONSUMER)

    /** 生产者取消未发布资源；若已交接给消费者则无操作，重复调用安全。 */
    fun cancelUnpublished(): Boolean {
        while (true) {
            val s = state.get()
            if (s == OWNED_BY_CONSUMER || s == RELEASED) return false
            if (state.compareAndSet(s, RELEASED)) {
                release(resource)
                return true
            }
        }
    }

    /** 消费者释放已发布资源；若尚未发布则标记关闭以阻止后续交接，重复调用安全。 */
    fun releaseByConsumer(): Boolean {
        while (true) {
            val s = state.get()
            when (s) {
                OWNED_BY_PRODUCER -> {
                    if (state.compareAndSet(OWNED_BY_PRODUCER, CLOSED_UNPUBLISHED)) return false
                }
                OWNED_BY_CONSUMER -> {
                    if (state.compareAndSet(OWNED_BY_CONSUMER, RELEASED)) {
                        release(resource)
                        return true
                    }
                }
                else -> return false
            }
        }
    }

    private companion object {
        const val OWNED_BY_PRODUCER = 0
        const val OWNED_BY_CONSUMER = 1
        const val CLOSED_UNPUBLISHED = 2
        const val RELEASED = 3
    }
}

/**
 * 消费者槽位：在解码前创建，关闭后拒绝任何后续发布并立即回收未发布资源；
 * 已发布资源只在 [close] 时回收一次，生产者取消不会提前回收已展示图。
 */
internal class ExportPreviewSlot<T : Any> {
    private val lock = Any()
    private var closed = false
    private var held: ExportPreviewLease<T>? = null

    val isClosed: Boolean get() = synchronized(lock) { closed }

    fun offer(lease: ExportPreviewLease<T>): Boolean {
        val accepted = synchronized(lock) {
            if (!closed && held == null && lease.publishToConsumer()) {
                held = lease
                true
            } else {
                false
            }
        }
        if (!accepted) lease.cancelUnpublished()
        return accepted
    }

    fun current(): ExportPreviewLease<T>? = synchronized(lock) {
        if (closed) null else held
    }

    fun close() {
        val toRelease = synchronized(lock) {
            if (closed) return
            closed = true
            val lease = held
            held = null
            lease
        }
        toRelease?.releaseByConsumer()
    }
}
