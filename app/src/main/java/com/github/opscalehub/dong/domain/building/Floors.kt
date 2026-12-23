package com.github.opscalehub.dong.domain.building

/**
 * Floor numbers are plain integers everywhere (database, backups, exports): 0 is the ground floor,
 * negative numbers are below it. Only the wording («همکف»، «منفی ۱») is presentation: see Fa.floor.
 */
object Floors {
    const val MIN = -10
    const val MAX = 100
    const val MAX_BASEMENTS = 10
    const val MAX_ABOVE = 60
    const val MAX_PER_FLOOR = 20

    data class Slot(val floor: Int, val number: Int)

    /** Every unit position of a building, lowest floor first: basements, the ground floor if it has units, then 1 and up. */
    fun generate(basements: Int, ground: Boolean, above: Int, perFloor: Int): List<Slot> {
        val floors = (-basements.coerceIn(0, MAX_BASEMENTS)..-1).toList() + (if (ground) listOf(0) else emptyList()) + (1..above.coerceIn(0, MAX_ABOVE))
        return floors.flatMap { f -> (1..perFloor.coerceIn(0, MAX_PER_FLOOR)).map { Slot(f, it) } }
    }

    /** Floors travelled from the entrance: the «بر اساس طبقه» multiplier. Floor −2 counts as 2, the ground floor as 0. */
    fun travelled(floor: Int): Int = kotlin.math.abs(floor)

    /**
     * Where a unit on [floor] goes in a list whose floors are [existing]: after the last unit on the same or a
     * lower floor. When the manager arranged the list differently, at the end (their order is kept).
     */
    fun insertIndex(existing: List<Int>, floor: Int): Int =
        if (existing.zipWithNext().all { (a, b) -> a <= b }) existing.count { it <= floor } else existing.size
}
