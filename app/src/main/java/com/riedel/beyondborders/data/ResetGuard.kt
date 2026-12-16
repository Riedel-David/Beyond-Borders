package com.riedel.beyondborders.data

/**
 * Keeps an update run that started before "Delete everything" from writing afterwards. A run notes
 * [current] when it starts and does every write through [ifCurrent]; the reset calls [bump] first.
 * Both take the same lock, so a write already in progress finishes before the bump returns and the
 * wipe that follows removes it, and any later write sees a new generation and is dropped.
 *
 * Only the explicit Delete-everything action may call [bump]. A read that merely finds nothing
 * stored must not, or a fresh install would discard its own first download.
 */
class ResetGuard {
    private val lock = Any()
    private var generation = 0

    fun current(): Int = synchronized(lock) { generation }

    fun bump() { synchronized(lock) { generation++ } }

    /** Runs [block] only if no reset happened since [startedAt]; returns whether it ran. */
    fun ifCurrent(startedAt: Int, block: () -> Unit): Boolean = synchronized(lock) {
        if (generation != startedAt) false else { block(); true }
    }
}

/**
 * Thrown by a guarded store write from a run that a reset has overtaken. Deliberately not an IOException (that
 * would read as "offline" and be retried): the updaters let it through [runCatchingUnlessStale] and the
 * perform* functions end the run quietly.
 */
class StaleRunException : RuntimeException("a reset happened during this update run")

/** [runCatching] that lets a [StaleRunException] abort the run instead of counting as a disk error. */
inline fun <T> runCatchingUnlessStale(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: StaleRunException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
