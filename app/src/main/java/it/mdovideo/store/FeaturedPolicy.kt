package it.mdovideo.store

/** Discovery should never depend on hard-coded app names or installation state. */
internal object FeaturedPolicy {
    const val DAY_MS = 86_400_000L
    private const val RECENT_DAYS = 7L
    private const val RECENT_SLOTS = 2

    fun <T> select(
        apps: List<T>, day: Long, id: (T) -> String, publishedAt: (T) -> Long,
        addedAt: (T) -> Long = { 0L }, limit: Int = 5
    ): List<T> {
        if (limit <= 0) return emptyList()
        val catalog = apps.distinctBy(id).sortedBy(id)
        if (catalog.isEmpty()) return emptyList()
        // New catalog additions take precedence over recent updates, with the
        // remaining slots always available to the rest of the public catalog.
        fun isRecent(time: Long) = time > 0 && time / DAY_MS in (day - RECENT_DAYS + 1)..day
        val recent = catalog.filter { isRecent(addedAt(it)) || isRecent(publishedAt(it)) }
            .sortedWith(compareByDescending<T> { isRecent(addedAt(it)) }
                .thenByDescending { if (isRecent(addedAt(it))) addedAt(it) else publishedAt(it) }
                .thenBy(id))
        val priority = recent.take(minOf(RECENT_SLOTS, limit))
        val priorityIds = priority.map(id).toSet()
        val rest = catalog.filter { id(it) !in priorityIds }
        val slots = minOf(limit - priority.size, rest.size)
        if (slots == 0) return priority
        // A daily contiguous window visits every remaining app, rather than picking
        // the same popular apps or constantly reshuffling on refresh/recomposition.
        val stride = if (slots == rest.size) 1 else slots
        val offset = Math.floorMod(day * stride, rest.size.toLong()).toInt()
        return priority + List(slots) { rest[(offset + it) % rest.size] }
    }
}
