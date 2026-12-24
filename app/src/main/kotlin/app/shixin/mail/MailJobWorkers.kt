package app.shixin.mail

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure Kotlin registry that maps each JobScheduler job id to its own worker.
 * Workers only remove their exact registration, so a stale or replaced worker
 * can never clear or interrupt a newer worker for the same or another job id.
 */
internal class JobWorkerRegistry<T> {
    private val workers = ConcurrentHashMap<Int, T>()
    private val transitionLock = Any()

    /** Registers [worker] for [jobId] and notifies [onReplaced] about a previous different worker. */
    fun register(jobId: Int, worker: T, onReplaced: (T) -> Unit = {}): T? = synchronized(transitionLock) {
        val previous = workers.put(jobId, worker)
        if (previous != null && previous !== worker) onReplaced(previous)
        previous
    }

    fun current(jobId: Int): T? = workers[jobId]

    fun isCurrent(jobId: Int, worker: T): Boolean = workers[jobId] === worker

    /** Removes [jobId] only if it still maps to this exact [worker]. */
    fun remove(jobId: Int, worker: T): Boolean = synchronized(transitionLock) {
        workers.remove(jobId, worker)
    }

    /**
     * Atomically claims normal completion. If onStopJob/replacement already removed
     * the worker, [onFinish] is not run; otherwise only this worker finishes its job.
     */
    fun finish(jobId: Int, worker: T, onFinish: () -> Unit): Boolean = synchronized(transitionLock) {
        if (!workers.remove(jobId, worker)) return@synchronized false
        onFinish()
        true
    }

    /** Removes and returns the current worker for [jobId], invoking [onStop] once if present. */
    fun stop(jobId: Int, onStop: (T) -> Unit): T? = synchronized(transitionLock) {
        val worker = workers.remove(jobId) ?: return@synchronized null
        onStop(worker)
        worker
    }
}
