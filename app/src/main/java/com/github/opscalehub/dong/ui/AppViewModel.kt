package com.github.opscalehub.dong.ui

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.InvalidationTracker
import com.github.opscalehub.dong.DongApp
import com.github.opscalehub.dong.data.OpException
import com.github.opscalehub.dong.data.db.BuildingEntity
import com.github.opscalehub.dong.data.db.PeriodEntity
import com.github.opscalehub.dong.data.db.PeriodStatus
import com.github.opscalehub.dong.i18n.Fa
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Activity-scoped state shared by all screens: the selected building, live
 * lists observed from Room, a database-change ticker for derived calculations,
 * and a single error/message channel. Business rules stay in the repositories.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as DongApp).container
    val repos = container.repos
    val backup = container.backup
    val reports = container.reports
    val updater = container.updater
    val ui = UiPrefs(app)

    /** Picture of the screen the person was on when they tapped «نظر», and that screen's title. */
    private val db = container.db
    private val prefs = app.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    /** A just-saved action that the snackbar offers to take back. */
    class Undo(val text: String, val action: suspend () -> Unit)
    private val _undos = MutableSharedFlow<Undo>(extraBufferCapacity = 4)
    val undos = _undos.asSharedFlow()
    fun offerUndo(text: String, action: suspend () -> Unit) { _undos.tryEmit(Undo(text, action)) }

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    /** Incremented on every database write; screens recompute previews and balances from it. */
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes.asStateFlow()
    /** Today as the screens see it. A phone keeps the app in memory for days, so it must move on by itself. */
    private val day = MutableStateFlow(repos.clock.today())
    private var shownDay by mutableLongStateOf(day.value)

    /** Called while the app is on screen: a new day updates the screens and starts a month that is due. */
    fun refreshDay() {
        val now = repos.clock.today()
        if (now == day.value) return
        shownDay = now
        day.value = now
    }

    private val observer = object : InvalidationTracker.Observer(arrayOf("buildings", "units", "occupancy", "parking_spaces", "parking_assignments",
        "meters", "meter_readings", "categories", "suppliers", "funds", "cash_accounts", "expenses", "charge_items", "water_tariffs",
        "periods", "period_revisions", "journal_entries", "journal_lines", "bill_shares")) {
        override fun onInvalidated(tables: Set<String>) {
            _changes.value = _changes.value + 1
        }
    }

    init {
        db.invalidationTracker.addObserver(observer)
    }

    override fun onCleared() {
        db.invalidationTracker.removeObserver(observer)
    }

    val buildings = db.buildingDao().observeBuildings().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val selectedId = MutableStateFlow(prefs.getString(KEY_BUILDING, null))

    val building: StateFlow<BuildingEntity?> = combine(buildings, selectedId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun select(id: String) {
        selectedId.value = id
        prefs.edit().putString(KEY_BUILDING, id).apply()
    }

    private fun <T> per(f: (String) -> Flow<List<T>>): StateFlow<List<T>> =
        building.flatMapLatest { b -> if (b == null) flowOf(emptyList()) else f(b.id) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val units = per { db.buildingDao().observeUnits(it) }
    val occupancy = per { db.buildingDao().observeOccupancy(it) }
    val spaces = per { db.buildingDao().observeSpaces(it) }
    val assignments = per { db.buildingDao().observeAssignments(it) }
    val meters = per { db.waterDao().observeMeters(it) }
    val readings = per { db.waterDao().observeReadings(it) }
    val tariffs = per { db.waterDao().observeTariffs(it) }
    val categories = per { db.expenseDao().observeCategories(it) }
    val suppliers = per { db.expenseDao().observeSuppliers(it) }
    val expenses = per { db.expenseDao().observeExpenses(it) }
    val chargeItems = per { db.expenseDao().observeChargeItems(it) }
    val funds = per { db.financeDao().observeFunds(it) }
    val cashAccounts = per { db.financeDao().observeCashAccounts(it) }
    val periods = per { db.periodDao().observePeriods(it) }
    val entries = per { db.financeDao().observeEntries(it) }
    val audit = per { db.financeDao().observeAudit(it) }
    val billShares = per { db.periodDao().observeShares(it) }

    /** Several months are due at once: they wait until the manager says the phone's date is right. */
    data class MonthsToConfirm(val buildingId: String, val first: String, val last: String, val count: Int)

    private val _monthsToConfirm = MutableStateFlow<MonthsToConfirm?>(null)
    val monthsToConfirm: StateFlow<MonthsToConfirm?> = _monthsToConfirm

    /**
     * Keeps prepaid months running on their own: with a fixed monthly charge the current month
     * starts on its first day, and its first-day charge follows later changes (rates, residents,
     * units). Both are no-ops when nothing changed, so reacting to every write is cheap.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private val prepaidKeeper = viewModelScope.launch {
        combine(building, changes, day) { b, _, _ -> b?.id }
            .debounce(800)
            .collect { id ->
                if (id == null) return@collect
                try {
                    val due = repos.periods.monthsDue(id)
                    _monthsToConfirm.value = if (due.size > 1) MonthsToConfirm(id, due.first().name, due.last().name, due.size) else null
                    if (due.size == 1) repos.periods.ensureCurrentMonth(id)
                    repos.periods.refreshAdvances(id)
                    // Old split bills in a building with a monthly charge go to the fund (told on Home).
                    val moved = repos.buildings.alignBillsWithMonthlyCharge(id)
                    if (moved > 0) ui.noteBillsMoved(id, moved)
                } catch (e: Exception) {
                    Log.w("Banadad", "prepaid month upkeep failed", e)
                }
            }
    }

    /** Draft period containing [today], else the most recent draft, else the most recent period. */
    fun currentPeriod(list: List<PeriodEntity>, today: Long): PeriodEntity? =
        list.firstOrNull { it.status == PeriodStatus.DRAFT && today in it.startDate..it.endDate }
            ?: list.filter { it.status == PeriodStatus.DRAFT }.maxByOrNull { it.startDate }
            ?: list.maxByOrNull { it.startDate }

    val today: Long get() = shownDay

    fun names(): Fa.Names = object : Fa.Names {
        override fun unit(id: String?) = units.value.firstOrNull { it.id == id }?.label ?: (id ?: "—")
        override fun meter(id: String?) = meters.value.firstOrNull { it.id == id }?.label ?: (id ?: "—")
        override fun source(id: String?) = expenses.value.firstOrNull { it.id == id }?.description
            ?: chargeItems.value.firstOrNull { it.id == id }?.name ?: (id ?: "—")
    }

    fun message(text: String) {
        _messages.tryEmit(text)
    }

    private var lastLoadFailure = 0L

    /**
     * A screen could not compute something (a bug, not a user error). Say so, at most once a
     * minute, instead of leaving an empty or default value unexplained.
     */
    fun loadFailed() {
        val now = System.currentTimeMillis()
        if (now - lastLoadFailure < 60_000) return
        lastLoadFailure = now
        message(S.loadFailed)
    }

    /** Runs a repository action, reporting failures in Persian. [onSuccess] runs on the main thread. */
    fun run(success: String? = null, onSuccess: () -> Unit = {}, block: suspend () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            val ok = try {
                block()
                true
            } catch (e: OpException) {
                Log.i("Banadad", "action rejected: ${e.code}")
                _messages.emit(Fa.error(e.code))
                false
            } catch (e: Exception) {
                // Log the type only: messages may contain resident data.
                Log.w("Banadad", "action failed: ${e.javaClass.simpleName}")
                _messages.emit(S.unexpectedError)
                false
            } finally {
                _busy.value = false
            }
            // Outside the try: a UI callback failing must never be reported as a failed (rolled back) operation.
            if (ok) {
                success?.let { _messages.emit(it) }
                onSuccess()
            }
        }
    }

    companion object {
        private const val KEY_BUILDING = "building"
    }
}
