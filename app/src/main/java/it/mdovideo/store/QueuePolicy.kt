package it.mdovideo.store

/** Decisions shared by the installer and its JVM regression checks. */
internal object QueuePolicy {
    private const val WAIT_LIMIT_MS = 90_000L
    fun retry(attempt: Int): Boolean = attempt in 0..2
    fun stalledSession(startedAt: Long, now: Long): Boolean =
        startedAt <= 0L || now - startedAt >= WAIT_LIMIT_MS
    fun abandonOrphan(active: Boolean, sealed: Boolean, createdAt: Long, now: Long): Boolean =
        !active && !sealed && createdAt > 0L && now - createdAt >= WAIT_LIMIT_MS
}
