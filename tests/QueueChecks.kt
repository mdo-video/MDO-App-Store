package it.mdovideo.store

fun main() {
    check(QueuePolicy.retry(0))
    check(QueuePolicy.retry(2))
    check(!QueuePolicy.retry(3))
    check(!QueuePolicy.retry(30))
    check(QueuePolicy.stalledSession(0L, 600_000L))
    check(QueuePolicy.stalledSession(10_000L, 100_000L))
    check(!QueuePolicy.stalledSession(10_000L, 99_999L))
    check(QueuePolicy.abandonOrphan(false, false, 10_000L, 100_000L))
    check(!QueuePolicy.abandonOrphan(true, false, 10_000L, 600_000L))
    check(!QueuePolicy.abandonOrphan(false, true, 10_000L, 600_000L))
    check(!QueuePolicy.abandonOrphan(false, false, 10_000L, 30_000L))
    check(!QueuePolicy.abandonOrphan(false, false, 0L, 600_000L))
    check(QueuePolicy.canInstallAutomatically(true, true, true, false))
    check(QueuePolicy.canInstallAutomatically(true, true, false, true))
    check(!QueuePolicy.canInstallAutomatically(true, true, false, false))
    check(!QueuePolicy.canInstallAutomatically(false, true, true, false))
    check(!QueuePolicy.canInstallAutomatically(true, false, true, true))
    println("17 queue and silent-install policy checks passed")
}

