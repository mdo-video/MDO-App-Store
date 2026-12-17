package it.mdovideo.store

/** Decisions shared by the installer and its JVM regression checks. */
internal object QueuePolicy {
    private const val WAIT_LIMIT_MS = 90_000L
    // A background job must never silently install a new app or show a
    // confirmation for an update known to require user action.
    fun canInstallAutomatically(installed: Boolean, enabled: Boolean, shizuku: Boolean, native: Boolean): Boolean =
        installed && enabled && (shizuku || native)
    fun retry(attempt: Int): Boolean = attempt in 0..2
    fun stalledSession(startedAt: Long, now: Long): Boolean =
        startedAt <= 0L || now - startedAt >= WAIT_LIMIT_MS
    fun abandonOrphan(active: Boolean, sealed: Boolean, createdAt: Long, now: Long): Boolean =
        !active && !sealed && createdAt > 0L && now - createdAt >= WAIT_LIMIT_MS
}

