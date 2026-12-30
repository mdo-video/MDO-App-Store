package it.mdovideo.store

private data class App(val id: String, val published: Long = 0L, val added: Long = 0L)
fun main() {
    val day = 20_000L
    val pool = (1..18).map { App("app%02d".format(it)) }
    fun featured(apps: List<App>, d: Long = day, limit: Int = 5) =
        FeaturedPolicy.select(apps, d, { it.id }, { it.published }, { it.added }, limit)
    check(featured(emptyList()).isEmpty())
    check(featured(pool, limit = 0).isEmpty())
    check(featured(pool.take(3)).toSet() == pool.take(3).toSet())
    check(featured(pool).size == 5)
    check(featured(pool).distinct().size == 5)
    check(featured(pool.reversed()) == featured(pool))
    check(featured(pool, day + 1) != featured(pool))
    check((day until day+pool.size).flatMap { featured(pool,it) }.toSet() == pool.toSet())
    val new1 = App("new1", day * FeaturedPolicy.DAY_MS + 1)
    val new2 = App("new2", day * FeaturedPolicy.DAY_MS + 2)
    val old = App("old", (day - 7) * FeaturedPolicy.DAY_MS)
    val future = App("future", (day + 1) * FeaturedPolicy.DAY_MS)
    val mixed = pool + listOf(new1,new2,old,future)
    check(featured(mixed).take(2) == listOf(new2,new1))
    check(featured(mixed).size == 5)
    check(featured(mixed,day+1).take(2) == listOf(future,new2))
    check(featured(mixed,day+8) == featured(mixed.map { it.copy(published=0L) },day+8).map { row -> mixed.first { it.id == row.id } })
    val newlyAdded = App("addition", 0L, day * FeaturedPolicy.DAY_MS)
    check(featured(mixed + newlyAdded).first() == newlyAdded)
    check(featured(pool + pool).distinct().size == 5)
    println("Featured selection checks passed.")
}
