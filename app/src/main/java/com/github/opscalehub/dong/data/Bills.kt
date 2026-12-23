package com.github.opscalehub.dong.data

import com.github.opscalehub.dong.data.db.BillShareEntity
import com.github.opscalehub.dong.data.db.FundKind
import com.github.opscalehub.dong.data.db.PeriodStatus
import com.github.opscalehub.dong.i18n.Fmt
import com.github.opscalehub.dong.share.Bill

/** What a month summary for the building's group or channel shows. */
data class MonthSummary(
    val building: String,
    val period: String,
    val billed: Long,
    val collected: Long,
    /** Expenses of the month by category name, largest first. */
    val expenses: List<Pair<String, Long>>,
    /** Per unit: label, this month's charge, current balance (> 0 owed). */
    val units: List<Triple<String, Long, Long>>,
    val cash: Long,
    val reserve: Long,
    val date: String,
)

/** Bills per unit, whether they were sent, and the month summary. */
class BillRepository(private val r: Repos) {
    private val reports = ReportRepository(r)
    private val dao get() = r.db.periodDao()

    /** Records that the bill of a closed [periodId] went to [unitId] (one record per hand-over). */
    suspend fun markSent(periodId: String, unitId: String, via: String) = r.tx {
        val p = dao.period(periodId) ?: fail(OpError.NOT_FOUND)
        // A month can be billed once something is charged for it: at closing, or on its first day with a fixed monthly charge.
        if (p.status != PeriodStatus.FINALIZED && r.db.financeDao().entries(p.buildingId).none { it.periodId == p.id && it.type == com.github.opscalehub.dong.domain.ledger.EntryType.CHARGE }) fail(OpError.PERIOD_NOT_FINALIZED)
        val u = r.db.buildingDao().unit(unitId) ?: fail(OpError.NOT_FOUND)
        if (u.buildingId != p.buildingId) fail(OpError.INVALID_INPUT)
        dao.insertShare(BillShareEntity(newId(), p.buildingId, periodId, unitId, r.clock.now(), via.take(100)))
    }

    suspend fun unmarkSent(periodId: String, unitId: String) = dao.deleteShares(periodId, unitId)

    /**
     * The bill of [unitId] for [periodId] (charges of that month), or a balance-only bill when null.
     * [data] is the building's report when the caller already has it (one load for many bills).
     */
    suspend fun bill(buildingId: String, unitId: String, periodId: String?, data: ReportData? = null): Bill {
        val d = data ?: reports.load(buildingId)
        val b = r.db.buildingDao().building(buildingId) ?: fail(OpError.NOT_FOUND)
        val unit = d.units.firstOrNull { it.id == unitId } ?: fail(OpError.NOT_FOUND)
        val p = periodId?.let { id -> d.periods.firstOrNull { it.id == id } ?: fail(OpError.NOT_FOUND) }
        val total = d.statements[unitId] ?: r.finance.unitStatement(buildingId, unitId)
        val since = p?.let { r.finance.unitStatement(buildingId, unitId, it.startDate, null) }
        val lines = p?.let { Insights.unitComposition(d, unitId, it.id).map { (c, v) -> d.categoryName(c) to v } }.orEmpty()
        val month = lines.sumOf { it.second }
        // Special charges («شارژ فوق‌العاده») since the month began: their own lines, by title.
        val specialCat = r.special.categoryId(buildingId)
        // A cancellation is counted under the title it cancels, so a cancelled charge nets to nothing.
        val byId = d.entries.associateBy { it.id }
        fun title(entryId: String): String = byId[entryId]?.let { e -> e.reversesEntryId?.let { byId[it]?.memo } ?: e.memo } ?: ""
        val special = since?.rows.orEmpty().filter { specialCat != null && it.categoryId == specialCat }
            .groupBy { title(it.entryId) }.map { (k, l) -> k to l.sumOf { it.amount } }.filter { it.second != 0L }
        return Bill(b.name, unit.label, p?.name, lines, since?.opening ?: 0, since?.payments ?: 0, total.closing, Fmt.date(r.clock.today(), b.calendar),
            later = since?.let { it.charges - month - special.sumOf { x -> x.second } } ?: 0,
            special = special,
            adjust = since?.let { it.refunds - it.creditsAndAdjustments } ?: 0,
            dueDate = p?.dueDate?.let { Fmt.date(it, b.calendar) },
            payAccount = b.payAccount, payHolder = b.payHolder,
            // Every open month's split bills, not only this bill's month: a bill sent right after a
            // month was closed must still show a repair already recorded for the next one.
            pending = d.periods.filter { it.status == PeriodStatus.DRAFT }.flatMap { Insights.pendingComposition(d, unitId, it.id) }
                .groupBy { it.first }.map { (k, l) -> k to l.sumOf { it.second } }.filter { it.second != 0L }.sortedByDescending { it.second })
    }

    /** A receipt for the resident payment [entryId]. */
    suspend fun receipt(entryId: String): com.github.opscalehub.dong.share.Receipt {
        val fin = r.db.financeDao()
        val e = fin.entry(entryId) ?: fail(OpError.NOT_FOUND)
        if (e.type != com.github.opscalehub.dong.domain.ledger.EntryType.RESIDENT_PAYMENT || e.unitId == null) fail(OpError.INVALID_INPUT)
        val b = r.db.buildingDao().building(e.buildingId) ?: fail(OpError.NOT_FOUND)
        val unit = r.db.buildingDao().units(e.buildingId).firstOrNull { it.id == e.unitId } ?: fail(OpError.NOT_FOUND)
        val amount = fin.linesOf(entryId).filter { it.account == com.github.opscalehub.dong.domain.ledger.AccountKind.RECEIVABLE }.sumOf { -it.amountMinor }
        val balance = r.finance.unitStatement(e.buildingId, e.unitId).closing
        return com.github.opscalehub.dong.share.Receipt(b.name, unit.label, amount, Fmt.date(e.entryDate, b.calendar), e.method, e.reference, balance,
            Fmt.date(r.clock.today(), b.calendar))
    }

    suspend fun monthSummary(buildingId: String, periodId: String): MonthSummary {
        val d = reports.load(buildingId)
        val b = r.db.buildingDao().building(buildingId) ?: fail(OpError.NOT_FOUND)
        val p = d.periods.firstOrNull { it.id == periodId } ?: fail(OpError.NOT_FOUND)
        val c = Insights.collection(d, p.id)
        // An open month (shared during the month so residents see where the money went) shows only
        // what is already charged, never the preview of what closing would charge.
        val open = p.status == PeriodStatus.DRAFT
        val charges = if (open) Insights.postedCharges(d, p.id).groupBy { it.first }.mapValues { (_, l) -> l.sumOf { it.third } }
            else d.periodResults[p.id]?.lines.orEmpty().groupBy { it.unitId }.mapValues { (_, l) -> l.sumOf { it.amount } }
        val reserve = d.funds.filter { it.kind == FundKind.RESERVE }.sumOf { d.balances.funds[it.id] ?: 0 }
        return MonthSummary(
            building = b.name, period = if (open) "${p.name} (${com.github.opscalehub.dong.ui.S.untilToday})" else p.name, billed = c.billed, collected = c.collected,
            expenses = Insights.expensesByCategory(d, p).filter { it.amount > 0 }.map { d.categoryName(it.categoryId) to it.amount },
            units = d.units.filter { (charges[it.id] ?: 0) != 0L }.map { Triple(it.label, charges[it.id] ?: 0, d.balances.units[it.id] ?: 0) },
            cash = d.balances.cashTotal, reserve = reserve, date = Fmt.date(r.clock.today(), b.calendar),
        )
    }
}

/** Units with a special charge («شارژ فوق‌العاده») dated within [p]: they get that month's bill too. */
private fun specialChargedUnits(d: ReportData, p: com.github.opscalehub.dong.data.db.PeriodEntity): Set<String> {
    val cat = d.categories.firstOrNull { !it.active && it.name == SPECIAL_CHARGE }?.id ?: return emptySet()
    val inMonth = d.entries.filter { it.entryDate in p.startDate..p.endDate }.map { it.id }.toSet()
    return d.lines.filter { it.categoryId == cat && it.entryId in inMonth && it.unitId != null && it.account == com.github.opscalehub.dong.domain.ledger.AccountKind.RECEIVABLE }
        .groupBy { it.unitId!! }.filterValues { l -> l.sumOf { it.amountMinor } != 0L }.keys
}

/** Units that were charged in [periodId] (the ones that get a bill); for an open month, those charged in advance. */
fun billedUnits(d: ReportData, periodId: String): Set<String> {
    val p = d.periods.firstOrNull { it.id == periodId }
    return (if (p != null) specialChargedUnits(d, p) else emptySet()) + if (p != null && p.status == PeriodStatus.DRAFT)
        Insights.postedCharges(d, periodId).groupBy { it.first }.filterValues { l -> l.sumOf { it.third } != 0L }.keys +
            // A unit exempt from the monthly charge still gets a bill when it shares a bill charged at closing.
            (if (isBilled(d, p)) d.units.filter { u -> Insights.pendingComposition(d, u.id, periodId).isNotEmpty() }.map { it.id } else emptyList())
    else d.periodResults[periodId]?.lines.orEmpty().filter { it.amount != 0L }.mapNotNull { it.unitId }.toSet()
}

/** A month can be billed once it has charges: when closed, or on its first day with a fixed monthly charge. */
fun isBilled(d: ReportData, p: com.github.opscalehub.dong.data.db.PeriodEntity): Boolean =
    p.status == PeriodStatus.FINALIZED || Insights.postedCharges(d, p.id).any { it.third != 0L }

/**
 * The month whose collection matters today: the current one as soon as it is charged (a prepaid month
 * is, on its first day), else the latest one that was. A month closed a day or two early must not
 * stay on Home after the next one has started. Months made ahead of time wait their turn.
 */
fun collectionMonth(d: ReportData, today: Long): com.github.opscalehub.dong.data.db.PeriodEntity? {
    val s = Insights.settle(d)
    return d.periods.filter { it.startDate <= today && s.billed(it.id) > 0 }.maxByOrNull { it.startDate }
}

data class Overdue(val period: com.github.opscalehub.dong.data.db.PeriodEntity, val units: Int)

/**
 * The latest month whose payment deadline has passed, and how many units still owe for it or earlier.
 * The new month's charge is not late yet, so it neither counts nor hides older debts. Null when none.
 */
fun overdue(d: ReportData, today: Long): Overdue? {
    val late = d.periods.filter { p -> p.dueDate?.let { today > it } == true && isBilled(d, p) }
    val last = late.maxByOrNull { it.endDate } ?: return null
    val ids = late.map { it.id }.toSet()
    val months = d.periods.map { it.id }.toSet()
    // Debts of no month (from before the app, special charges, corrections) are late once that deadline passed too.
    val units = Insights.settle(d).debits.filter { it.open > 0 && (it.periodId in ids || (it.periodId !in months && it.date <= last.dueDate!!)) }.map { it.unitId }.toSet()
    return if (units.isEmpty()) null else Overdue(last, units.size)
}

/** The latest month that has a bill (closed, or charged in advance). */
fun lastBilled(d: ReportData) = d.periods.filter { isBilled(d, it) }.maxByOrNull { it.endDate }
