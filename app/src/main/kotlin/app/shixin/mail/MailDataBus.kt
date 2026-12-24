package app.shixin.mail

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

internal object MailDataBus {
    private val counter = AtomicLong(0L)
    private val state = MutableStateFlow(0L)
    val version: StateFlow<Long> = state

    fun bump() {
        val next = counter.incrementAndGet()
        state.update { current -> if (current >= next) current else next }
    }
}
