package com.github.opscalehub.dong.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.opscalehub.dong.data.db.DongDatabase
import com.github.opscalehub.dong.data.db.PeriodStatus
import com.github.opscalehub.dong.data.db.UnitEntity
import com.github.opscalehub.dong.domain.calendar.Jalali
import com.github.opscalehub.dong.domain.ledger.EntryType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Turning from one month to the next: what the screens show, and that no month is missed or charged twice. */
@RunWith(AndroidJUnit4::class)
class MonthTurnTest {
    private val db = DongDatabase.build(ApplicationProvider.getApplicationContext(), null)
    private val clock = FixedClock(Jalali.toEpochDay(1405, 9, 1))
    private val r = Repos(db, clock)
    private val rate = 10_000_000L
    private val fixed = BuildingRepository.ChargePlan.Fixed(perUnit = rate)
    private val drafts = listOf(-2, -1, 0, 1).map { BuildingRepository.UnitDraft("u$it", it, 0, 2) }

    @After fun close() = db.close()

    private suspend fun periods(b: String) = db.periodDao().periods(b).sortedBy { it.startDate }

    @Test
    fun `a month closed a day early gives way to the new one on its first day, and its debts stay visible`() = runBlocking {
        val b = r.buildings.setup("آزمون", "", true, 1000, drafts, 0, 0, fixed)
        val cash = db.financeDao().cashAccounts(b).first().id
        val units = db.buildingDao().units(b)
        units.drop(1).forEach { r.finance.receivePayment(b, it.id, rate, cash, clock.day + 3) }
        val azar = periods(b).single()
        suspend fun d() = ReportRepository(r).load(b)
        assertNull("deadline not reached", overdue(d(), clock.day))

        clock.day = azar.endDate - 1
        r.periods.finalize(azar.id)
        assertNull("the next month waits for its first day", r.periods.ensureCurrentMonth(b))
        assertEquals("still today's month", azar.id, collectionMonth(d(), clock.day)!!.id)
        assertEquals(1, overdue(d(), clock.day)!!.units)

        clock.day = azar.endDate + 1
        val dey = r.periods.ensureCurrentMonth(b)!!
        val now = d()
        assertEquals("the new month, though it is open", dey, collectionMonth(now, clock.day)!!.id)
        assertEquals(PeriodStatus.DRAFT, db.periodDao().period(dey)!!.status)
        assertEquals("last month's debt is named beside it", rate, Insights.settle(now).openBefore(clock.day))
        // The new month's own deadline is ahead: it neither hides the late unit nor makes the others late.
        assertEquals(Overdue(periods(b).first(), 1), overdue(now, clock.day))
        r.finance.receivePayment(b, units.first().id, rate, cash, clock.day)
        assertNull(overdue(d(), clock.day))
    }

    @Test
    fun `split bills keep showing the last closed month, and a month made ahead waits`() = runBlocking {
        val b = r.buildings.setup("تقسیم", "", true, 1000, drafts, 0, 0, BuildingRepository.ChargePlan.SplitBills)
        assertNull("nothing charged yet", collectionMonth(ReportRepository(r).load(b), clock.day))
        val f = r.buildings.setup("ثابت", "", true, 1000, drafts, 0, 0, fixed)
        val azar = periods(f).single()
        val m = SampleData.monthAfter(azar.endDate)
        r.periods.create(f, m.name, m.start, m.end)
        assertEquals(azar.id, collectionMonth(ReportRepository(r).load(f), clock.day)!!.id)
    }

    @Test
    fun `several months due at once are listed first, and created only when confirmed`() = runBlocking {
        val b = r.buildings.setup("ساعت", "", true, 1000, drafts, 0, 0, fixed)
        val azar = periods(b).single()
        assertTrue(r.periods.monthsDue(b).isEmpty())
        clock.day = azar.endDate + 1
        assertEquals("the normal turn of the month", 1, r.periods.monthsDue(b).size)
        clock.day = azar.endDate + 100 // clock far ahead, or a long absence
        val due = r.periods.monthsDue(b)
        assertEquals(4, due.size)
        r.buildings.saveMonthlyCharge(b, BuildingRepository.ChargePlan.Fixed(perUnit = rate * 2))
        assertEquals("changing the charge does not create them", 1, periods(b).size)
        r.periods.ensureCurrentMonth(b)
        assertEquals(due.map { it.name }, periods(b).drop(1).map { it.name })
        assertTrue(r.periods.monthsDue(b).isEmpty())
    }

    /** Every day from Bahman of a leap year to Ordibehesht two years later, opening the app twice a day. */
    @Test
    fun `no gap, overlap or double charge across leap and ordinary Esfand`() = runBlocking {
        clock.day = Jalali.toEpochDay(1403, 11, 15)
        val b = r.buildings.setup("آزمون", "", true, 1000, drafts, 0, 0, fixed)
        val end = Jalali.toEpochDay(1405, 2, 1)
        while (clock.day < end) {
            clock.day++
            r.periods.ensureCurrentMonth(b)
            assertNull("second time does nothing", r.periods.ensureCurrentMonth(b))
            r.periods.refreshAdvances(b)
            // The manager closes each month on its last day but one.
            periods(b).firstOrNull { it.status == PeriodStatus.DRAFT && clock.day == it.endDate - 1 }?.let { p ->
                r.periods.finalize(p.id)
                val snap = db.periodDao().period(p.id)!!.snapshotJson
                try { r.periods.finalize(p.id); fail("closed twice") } catch (e: OpException) { assertEquals(OpError.PERIOD_FINALIZED, e.code) }
                assertEquals(snap, db.periodDao().period(p.id)!!.snapshotJson)
            }
        }
        val all = periods(b)
        assertEquals(16, all.size) // Bahman 1403 .. Ordibehesht 1405
        all.zipWithNext().forEach { (x, y) -> assertEquals("${x.name} → ${y.name}", x.endDate + 1, y.startDate) }
        assertEquals(30L, all[1].let { it.endDate - it.startDate + 1 }) // Esfand 1403, leap
        assertEquals(29L, all[13].let { it.endDate - it.startDate + 1 }) // Esfand 1404
        val charges = db.financeDao().entries(b).filter { it.type == EntryType.CHARGE }
        assertEquals("one charge a month", all.map { it.id }.toSet(), charges.map { it.periodId }.toSet())
        assertEquals(all.size, charges.size)
        assertTrue(r.finance.balances(b).units.values.all { it == all.size * rate })
        assertTrue(SelfCheck.run(r, b).ok)
    }

    @Test
    fun `floors below ground are stored, backed up, restored and edited without touching the books`() = runBlocking {
        val b = r.buildings.setup("آزمون", "", true, 1000, drafts, 0, 0, fixed)
        val file = BackupRepository(r, "test").export(listOf(b))
        val other = DongDatabase.build(ApplicationProvider.getApplicationContext(), null)
        try {
            val backup = BackupRepository(Repos(other, clock), "test")
            val p = backup.preview(file)
            backup.apply(p, mapOf(b to RestoreMode.ADD_MISSING))
            assertEquals(listOf(-2, -1, 0, 1), other.buildingDao().units(b).map { it.floor })
        } finally { other.close() }

        r.periods.finalize(periods(b).single().id)
        val closed = periods(b).single().snapshotJson
        val owed = r.finance.balances(b).units
        val u = db.buildingDao().units(b)[1]
        r.buildings.saveUnit(u.copy(floor = -3))
        assertEquals(-3, db.buildingDao().unit(u.id)!!.floor)
        assertEquals(owed, r.finance.balances(b).units)
        assertEquals(closed, periods(b).single().snapshotJson)
        // The list no longer runs by floor (-2, -3, 0, 1), so a new unit goes to its end; back in order, next to its floor.
        r.buildings.saveUnit(u)
        val n = r.buildings.addUnit(UnitEntity(newId(), b, -1, "new", 0, sortOrder = 0))
        assertEquals(listOf(-2, -1, -1, 0, 1), db.buildingDao().units(b).map { it.floor })
        assertEquals(n, db.buildingDao().units(b)[2].id)
        assertEquals(owed, r.finance.balances(b).units.filterKeys { it != n })
    }
}
