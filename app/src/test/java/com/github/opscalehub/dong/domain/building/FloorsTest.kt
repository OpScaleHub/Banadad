package com.github.opscalehub.dong.domain.building

import com.github.opscalehub.dong.i18n.Fa
import com.github.opscalehub.dong.i18n.Fmt
import org.junit.Assert.assertEquals
import org.junit.Test

class FloorsTest {
    @Test
    fun `generation covers basements, ground and upper floors, lowest first`() {
        assertEquals(listOf(-2, -2, -1, -1, 0, 0, 1, 1, 2, 2), Floors.generate(2, true, 2, 2).map { it.floor })
        assertEquals("as before when nothing is below floor 1", listOf(1 to 1, 1 to 2, 2 to 1, 2 to 2), Floors.generate(0, false, 2, 2).map { it.floor to it.number })
        assertEquals(listOf(-1), Floors.generate(1, false, 0, 1).map { it.floor })
        assertEquals("absurd numbers are capped", (10 + 1 + 60) * 20, Floors.generate(999, true, 999, 999).size)
        assertEquals(0, Floors.generate(0, false, 3, 0).size)
    }

    @Test
    fun `generated labels are unique and readable`() {
        val labels = Floors.generate(2, true, 12, 12).map { Fa.unitLabel(it.floor, it.number) }
        assertEquals(labels.size, labels.toSet().size)
        assertEquals("منفی ۲-۱", labels.first())
        assertEquals("همکف ۱", Fa.unitLabel(0, 1))
        assertEquals("existing convention kept", "۲-۱", Fa.unitLabel(2, 1))
    }

    @Test
    fun `floors are named in words`() {
        assertEquals(listOf("طبقه منفی ۲", "طبقه منفی ۱", "همکف", "طبقه ۱", "طبقه ۱۲"), listOf(-2, -1, 0, 1, 12).map { Fa.floor(it) })
        assertEquals("a pasted typographic minus is a minus", -2L, Fmt.parseLong("−۲"))
    }

    @Test
    fun `by-floor multiplier is the distance from the entrance, never silently zero below ground`() {
        assertEquals(listOf(2, 1, 0, 1, 2), listOf(-2, -1, 0, 1, 2).map { Floors.travelled(it) })
    }

    @Test
    fun `a unit added later goes next to its floor, unless the manager ordered the list differently`() {
        assertEquals(0, Floors.insertIndex(listOf(1, 1, 2), -1))
        assertEquals(2, Floors.insertIndex(listOf(1, 1, 2), 1))
        assertEquals(3, Floors.insertIndex(listOf(1, 1, 2), 5))
        assertEquals(3, Floors.insertIndex(listOf(2, 1, 1), 1))
    }
}
