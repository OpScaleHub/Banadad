package com.github.opscalehub.dong.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.SaverScope
import com.github.opscalehub.dong.ui.screens.UnitRow
import com.github.opscalehub.dong.ui.screens.UnitRowsSaver
import com.github.opscalehub.dong.ui.screens.unitsProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WizardRowsTest {
    private val a = UnitRow("منفی ۱-۱", -1, "", "2")
    private val b = UnitRow("همکف ۱", 0, "85.5", "3", 1, halves = 1)

    @Test
    fun `rows survive being saved and restored, floors and multipliers included`() {
        val saved = with(UnitRowsSaver) { SaverScope { true }.save(mutableStateListOf(a, b)) }!!
        assertEquals(listOf(a, b), UnitRowsSaver.restore(saved)!!.toList())
    }

    @Test
    fun `a multiplier stays with its unit when another row is removed or moved`() {
        val rows = mutableStateListOf(a, b)
        rows.removeAt(0)
        assertEquals(1L, rows.single().halves)
    }

    @Test
    fun `the wizard says what is missing`() {
        assertEquals(S.whyNoUnits, unitsProblem(emptyList()))
        assertNull(unitsProblem(listOf(a, b)))
        assertTrue(unitsProblem(listOf(a, b.copy(label = " ")))!!.contains("ردیف ۲"))
        assertTrue(unitsProblem(listOf(a, b.copy(occupants = "")))!!.contains("همکف ۱"))
        assertTrue(unitsProblem(listOf(a, a.copy(floor = 3)))!!.contains("دو واحد"))
        assertEquals(-1, a.toDraft().floor)
    }
}
