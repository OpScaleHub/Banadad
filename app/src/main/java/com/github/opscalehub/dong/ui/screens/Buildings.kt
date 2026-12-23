package com.github.opscalehub.dong.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.github.opscalehub.dong.data.BuildingRepository
import com.github.opscalehub.dong.data.SampleData
import com.github.opscalehub.dong.data.db.BuildingEntity
import com.github.opscalehub.dong.i18n.Fmt
import com.github.opscalehub.dong.i18n.MoneyFormat
import com.github.opscalehub.dong.ui.AppViewModel
import com.github.opscalehub.dong.ui.ClickRow
import com.github.opscalehub.dong.ui.FormDialog
import com.github.opscalehub.dong.ui.Hint
import com.github.opscalehub.dong.ui.NumberFieldState
import com.github.opscalehub.dong.ui.NumberInput
import com.github.opscalehub.dong.ui.PersianDigitsTransformation
import com.github.opscalehub.dong.ui.Routes
import com.github.opscalehub.dong.ui.S
import com.github.opscalehub.dong.ui.ScreenList
import com.github.opscalehub.dong.ui.SectionCard
import com.github.opscalehub.dong.ui.SingleChoice
import com.github.opscalehub.dong.ui.TextInput
import com.github.opscalehub.dong.ui.UnitChip
import com.github.opscalehub.dong.ui.rememberCount

/** Creates the synthetic demo building in one transaction and selects it. */
fun loadDemo(vm: AppViewModel, onDone: () -> Unit = {}) = vm.run(S.sampleCreated, onSuccess = onDone) {
    val id = vm.repos.tx { SampleData.createBuilding(vm.repos, SampleData.DEMO_NAME, SampleData.DEMO_HISTORY).also { SampleData.addDemoData(vm.repos, it, SampleData.DEMO_HISTORY) } }
    vm.select(id)
}

/** First run: short welcome, then the setup wizard, the demo, or restore. */
@Composable
fun WelcomeScreen(vm: AppViewModel) {
    var wizard by rememberSaveable { mutableStateOf(false) }
    if (wizard) {
        SetupWizard(vm, onDone = {}, onCancel = { wizard = false })
        return
    }
    ScreenList {
        item { com.github.opscalehub.dong.ui.UpdateCard(vm.updater) }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(S.appName, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(S.appTagline, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(S.noBuildingBody, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { wizard = true }, Modifier.fillMaxWidth().height(52.dp)) { Text(S.setupTitle) }
                OutlinedButton(onClick = { loadDemo(vm) }, Modifier.fillMaxWidth()) { Text(S.createSampleDemo) }
                RestoreButton(vm)
            }
        }
    }
}

/**
 * One editable unit row in the wizard; the fields stay text until [toDraft]. [halves] is the unit's
 * multiplier of the monthly charge (2 = «۱ برابر»): kept here, not by position, so that removing or
 * moving a row never gives one unit's multiplier to another.
 */
data class UnitRow(val label: String, val floor: Int, val area: String, val occupants: String, val parking: Int = 0, val halves: Long = 2) {
    /** Area may be left empty (unknown); everything else is required. */
    val valid: Boolean get() = label.isNotBlank() && (area.isBlank() || Fmt.parseCubicMeters(area) != null) &&
        Fmt.parseLong(occupants)?.let { it >= 0 } == true
    fun toDraft() = BuildingRepository.UnitDraft(label.trim(), floor, (Fmt.parseCubicMeters(area) ?: 0) / 10, Fmt.parseLong(occupants)!!.toInt(), parking)
}

/** The wizard survives Android closing the app in the background: a building of 20 units is a lot to type twice. */
internal val UnitRowsSaver = androidx.compose.runtime.saveable.listSaver<androidx.compose.runtime.snapshots.SnapshotStateList<UnitRow>, String>(
    save = { l -> l.flatMap { listOf(it.label, it.floor.toString(), it.area, it.occupants, it.parking.toString(), it.halves.toString()) } },
    restore = { l -> mutableStateListOf<UnitRow>().apply { l.chunked(6).forEach { add(UnitRow(it[0], it[1].toInt(), it[2], it[3], it[4].toInt(), it[5].toLong())) } } },
)

/** Why the units step cannot go on, or null when it can. */
internal fun unitsProblem(rows: List<UnitRow>): String? {
    if (rows.isEmpty()) return S.whyNoUnits
    rows.forEachIndexed { i, r -> if (!r.valid) return S.whyUnitIncomplete.format(if (r.label.isBlank()) S.rowNumber.format(Fmt.number(i + 1L)) else "${S.unit} ${Fmt.ltr(r.label)}") }
    return rows.groupingBy { it.label.trim() }.eachCount().entries.firstOrNull { it.value > 1 }?.let { S.whyUnitTwice.format(Fmt.ltr(it.key)) }
}

/**
 * Five plain steps, one decision each: name → units (with parking) → which bills are shared (and
 * whether units have their own water meters) → how the building charges → cash on hand and, if
 * the building is not new to accounting, each unit's debt or prepayment from before.
 * Meters and parking spaces are generated from the units, never added one by one.
 * Toman or Rial is asked at the start: a wrong guess makes every amount ten times off.
 * Technical settings (rounding, calendar) keep their defaults (Iran).
 * Creates everything atomically.
 */
@Composable
fun SetupWizard(vm: AppViewModel, onDone: () -> Unit, onCancel: (() -> Unit)? = null) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    val floors = rememberCount(4)
    val perFloor = rememberCount(2)
    var parkingAll by rememberSaveable { mutableIntStateOf(1) }
    val basements = rememberCount(0)
    var ground by rememberSaveable { mutableStateOf(false) }
    val rows = rememberSaveable(saver = UnitRowsSaver) { mutableStateListOf() }
    // The list as generated: making it again asks first when the manager has changed something.
    val generated = rememberSaveable(saver = UnitRowsSaver) { mutableStateListOf() }
    var confirmRegenerate by remember { mutableStateOf(false) }
    fun generate() {
        rows.clear()
        com.github.opscalehub.dong.domain.building.Floors.generate((basements.value ?: 0).coerceIn(0, 1000).toInt(), ground, (floors.value ?: 0).coerceIn(0, 1000).toInt(), (perFloor.value ?: 0).coerceIn(0, 1000).toInt())
            .forEach { rows += UnitRow(com.github.opscalehub.dong.i18n.Fa.unitLabel(it.floor, it.number), it.floor, "", "2", parkingAll) }
        generated.clear(); generated.addAll(rows)
    }
    var water by rememberSaveable { mutableStateOf(BuildingRepository.WaterSetup.SHARED) }
    var gas by rememberSaveable { mutableStateOf(false) }
    var fixed by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var basis by rememberSaveable { mutableStateOf(BuildingRepository.FixedBasis.PER_UNIT) }
    // Read each time, so an amount already typed follows a later change of mind about the unit.
    var toman by rememberSaveable { mutableStateOf(true) }
    fun mf() = if (toman) MoneyFormat(0, 10, S.showToman) else MoneyFormat(0, 1, S.showRial)
    val moneySaver = com.github.opscalehub.dong.ui.numberSaver({ mf().parse(it) }, true, { mf().unitName })
    val rate = rememberSaveable(saver = moneySaver) { NumberFieldState("", { mf().parse(it) }, grouped = true, unitOf = { mf().unitName }) }
    val rateM2 = rememberSaveable(saver = moneySaver) { NumberFieldState("", { mf().parse(it) }, grouped = true, unitOf = { mf().unitName }) }
    val ratePeople = rememberSaveable(saver = moneySaver) { NumberFieldState("", { mf().parse(it) }, grouped = true, unitOf = { mf().unitName }) }
    val rateBase = rememberSaveable(saver = moneySaver) { NumberFieldState("", { mf().parse(it) }, grouped = true, unitOf = { mf().unitName }) }
    var differ by rememberSaveable { mutableStateOf(false) }
    val cash = rememberSaveable(saver = moneySaver) { NumberFieldState("0", { mf().parse(it) }, grouped = true, unitOf = { mf().unitName }) }
    // Past balances per unit, keyed by label so they survive going back and reordering.
    // An explicit answer, not a switch that defaults to off: a skipped past debt shows up nowhere.
    var pastBalances by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val pastAmounts = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver<androidx.compose.runtime.snapshots.SnapshotStateMap<String, NumberFieldState>, String>(
        { m -> m.flatMap { listOf(it.key, it.value.text) } },
        { l -> androidx.compose.runtime.mutableStateMapOf<String, NumberFieldState>().apply { l.chunked(2).forEach { put(it[0], NumberFieldState(it[1], { t -> mf().parse(t) }, grouped = true, unitOf = { mf().unitName })) } } },
    )) { androidx.compose.runtime.mutableStateMapOf() }
    val pastOwes = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver<androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>, String>(
        { m -> m.flatMap { listOf(it.key, it.value.toString()) } },
        { l -> androidx.compose.runtime.mutableStateMapOf<String, Boolean>().apply { l.chunked(2).forEach { put(it[0], it[1].toBoolean()) } } },
    )) { androidx.compose.runtime.mutableStateMapOf() }
    fun pastField(label: String) = pastAmounts.getOrPut(label.trim()) { NumberFieldState("0", { mf().parse(it) }, grouped = true, unitOf = { mf().unitName }) }
    fun pastSigned(): List<Long?> = rows.map { signedOpening(pastField(it.label), pastOwes[it.label.trim()] ?: true) }
    val areasKnown = rows.all { (Fmt.parseCubicMeters(it.area) ?: 0) > 0 }
    fun plan(): BuildingRepository.ChargePlan.Fixed = when (basis) {
        BuildingRepository.FixedBasis.PER_UNIT -> {
            // Rows hold halves («½ برابر» = 1); stored as whole multipliers unless a half is used.
            val w = if (differ) com.github.opscalehub.dong.ui.halvesToWeights(rows.map { it.halves }) else null
            BuildingRepository.ChargePlan.Fixed(perUnit = rate.value ?: 0, unitWeights = w?.first, weightScale = w?.second ?: 1)
        }
        BuildingRepository.FixedBasis.PER_PERSON -> BuildingRepository.ChargePlan.Fixed(perPerson = rate.value ?: 0)
        BuildingRepository.FixedBasis.PER_M2 -> BuildingRepository.ChargePlan.Fixed(perM2 = rate.value ?: 0)
        BuildingRepository.FixedBasis.COMBINED -> BuildingRepository.ChargePlan.Fixed(perUnit = rateBase.value ?: 0, perPerson = ratePeople.value ?: 0, perM2 = rateM2.value ?: 0)
    }
    /** What unit [i] would pay each month under the plan (the same rounding-free sum the engine starts from). */
    fun exampleFor(i: Int): Long {
        val p = plan(); val r = rows[i].toDraft()
        return p.perUnit * (p.unitWeights?.getOrNull(i) ?: p.weightScale) / p.weightScale + p.perPerson * r.occupants + p.perM2 * r.areaCentiM2 / 100
    }
    val planValid = fixed == false || (fixed == true && plan().let { p ->
        p.perUnit + p.perPerson + p.perM2 > 0 && (p.perM2 == 0L || areasKnown) && (p.unitWeights?.any { it > 0 } ?: true)
    })
    val titles = listOf(S.setupStep1, S.setupStep2, S.setupStepBills, S.setupStepCharge, S.setupStep3)

    // The phone's back button goes one step back; it used to leave the wizard and lose everything.
    androidx.activity.compose.BackHandler(enabled = step > 0) { step-- }
    if (confirmRegenerate) com.github.opscalehub.dong.ui.ConfirmDialog(S.regenerateTitle, S.regenerateBody, { confirmRegenerate = false }, { confirmRegenerate = false; generate() }, S.generateUnitsButton)
    Column(Modifier.fillMaxWidth()) {
        LinearProgressIndicator(progress = { (step + 1) / titles.size.toFloat() }, modifier = Modifier.fillMaxWidth())
        // A phone on its side with the keyboard open has room for the field and nothing else.
        val typingInLittleRoom = com.github.opscalehub.dong.ui.keyboardLeavesLittleRoom()
        if (!typingInLittleRoom) Text("${Fmt.number((step + 1).toLong())} ${S.of} ${Fmt.number(titles.size.toLong())} — ${titles[step]}",
            Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.weight(1f)) {
            when (step) {
                0 -> ScreenList {
                    item { TextInput(S.buildingName, name, { name = it }, supporting = S.buildingNameHint) }
                    item { TextInput(S.addressOptional, address, { address = it }) }
                    item {
                        SectionCard(S.moneyUnitQuestion) {
                            SingleChoice(listOf(true, false), toman, { toman = it }) { if (it) S.showToman else S.showRial }
                            Hint(S.moneyUnitHint)
                        }
                    }
                    // Asked first, not hidden in Settings: older managers need bigger text from the start.
                    item {
                        val scale by vm.ui.textScale.collectAsState()
                        SectionCard(S.textSize) {
                            SingleChoice(com.github.opscalehub.dong.ui.UiPrefs.SCALES, com.github.opscalehub.dong.ui.UiPrefs.SCALES.minBy { kotlin.math.abs(it - scale) },
                                { vm.ui.setTextScale(it) }) { S.textSizes[com.github.opscalehub.dong.ui.UiPrefs.SCALES.indexOf(it)] }
                            Hint(S.textSizeLater)
                        }
                    }
                }
                1 -> ScreenList {
                    item {
                        SectionCard(S.generateUnits) {
                            com.github.opscalehub.dong.ui.TilePair({ m -> NumberInput(S.floorsCount, floors, m) }, { m -> NumberInput(S.unitsPerFloor, perFloor, m) })
                            com.github.opscalehub.dong.ui.SwitchRow(S.groundUnits, ground, { ground = it })
                            NumberInput(S.basements, basements, supporting = S.basementsHint)
                            OutlinedButton(onClick = { if (rows.toList() == generated.toList()) generate() else confirmRegenerate = true }) { Text(S.generateUnitsButton) }
                            Text(S.parkingForAll, style = MaterialTheme.typography.labelLarge)
                            ParkingChips(parkingAll) { n -> parkingAll = n; rows.indices.forEach { rows[it] = rows[it].copy(parking = n) } }
                            Hint(S.unitsHint)
                        }
                    }
                    items(rows.size) { i ->
                        UnitRowEditor(rows[i], onChange = { rows[i] = it }, onRemove = { rows.removeAt(i) },
                            onUp = if (i > 0) ({ rows.add(i - 1, rows.removeAt(i)) }) else null,
                            onDown = if (i < rows.size - 1) ({ rows.add(i + 1, rows.removeAt(i)) }) else null)
                    }
                    item { TextButton(onClick = { rows += UnitRow("", rows.lastOrNull()?.floor ?: 1, "", "2", parkingAll) }) { Text(S.addRow) } }
                    if (rows.size > 1) item { Hint(S.moveHint) }
                }
                2 -> ScreenList {
                    item { Text(S.billsQuestion, style = MaterialTheme.typography.titleMedium) }
                    item { Hint(S.billsHint) }
                    item { Text(S.waterLabel, style = MaterialTheme.typography.titleSmall) }
                    item { ChoiceCard(S.waterShared, S.waterSharedHint, water == BuildingRepository.WaterSetup.SHARED) { water = BuildingRepository.WaterSetup.SHARED } }
                    item {
                        ChoiceCard(S.waterMetered, S.waterMeteredHint + "\n" + S.meteredFirstReading, water == BuildingRepository.WaterSetup.METERED) {
                            water = BuildingRepository.WaterSetup.METERED
                        }
                    }
                    item { ChoiceCard(S.waterOwn, S.waterOwnHint, water == BuildingRepository.WaterSetup.OWN) { water = BuildingRepository.WaterSetup.OWN } }
                    item { Text(S.gasLabel, style = MaterialTheme.typography.titleSmall) }
                    item { ChoiceCard(S.gasOwn, "", !gas) { gas = false } }
                    item { ChoiceCard(S.gasShared, S.gasSharedHint, gas) { gas = true } }
                }
                3 -> ScreenList {
                    item { Text(S.chargeQuestion, style = MaterialTheme.typography.titleMedium) }
                    item {
                        ChoiceCard(S.chargeFixedTitle, S.chargeFixedBody, fixed == true) { fixed = true }
                    }
                    if (fixed == true) item {
                        SectionCard {
                            Text(S.chargeFixedHow, style = MaterialTheme.typography.labelLarge)
                            SingleChoice(BuildingRepository.FixedBasis.entries, basis, { basis = it }) {
                                when (it) {
                                    BuildingRepository.FixedBasis.PER_UNIT -> S.fixedPerUnit
                                    BuildingRepository.FixedBasis.PER_PERSON -> S.fixedPerPerson
                                    BuildingRepository.FixedBasis.PER_M2 -> S.fixedPerM2
                                    BuildingRepository.FixedBasis.COMBINED -> S.fixedCombined
                                }
                            }
                            if (basis == BuildingRepository.FixedBasis.COMBINED) {
                                Hint(S.combinedHint)
                                NumberInput(S.ratePerM2Short, rateM2)
                                NumberInput(S.ratePerPersonShort, ratePeople)
                                NumberInput(S.ratePerUnitBase, rateBase)
                            } else NumberInput(when (basis) {
                                BuildingRepository.FixedBasis.PER_PERSON -> S.ratePerPerson
                                BuildingRepository.FixedBasis.PER_M2 -> S.ratePerM2
                                else -> S.ratePerUnit
                            }, rate)
                            if (basis == BuildingRepository.FixedBasis.PER_UNIT) {
                                com.github.opscalehub.dong.ui.SwitchRow(S.unitsDiffer, differ, { differ = it }, supporting = S.unitsDifferHint)
                                if (differ) com.github.opscalehub.dong.ui.MultiplierEditor(
                                    rows.map { com.github.opscalehub.dong.ui.MultiplierRow("${S.unit} ${Fmt.ltr(it.label)}", it.floor) },
                                    rows.map { it.halves },
                                ) { w -> rows.indices.forEach { i -> rows[i] = rows[i].copy(halves = w.getOrElse(i) { 2L }) } }
                            }
                            val p = plan()
                            if (p.perM2 > 0 && !areasKnown) Hint(S.needAreas, MaterialTheme.colorScheme.error)
                            else if (rows.isNotEmpty() && p.perUnit + p.perPerson + p.perM2 > 0) Text(S.exampleShare.format(Fmt.ltr(rows[0].label), mf().withUnit(exampleFor(0))),
                                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                            Hint(S.chargeFixedNote)
                            if (water == BuildingRepository.WaterSetup.METERED) Hint(S.chargeMeteredNote)
                        }
                    }
                    item {
                        ChoiceCard(S.chargeSplitTitle, S.chargeSplitBody, fixed == false) { fixed = false }
                    }
                    item { Hint(S.chargeChangeLater) }
                }
                else -> ScreenList {
                    item { Hint(S.openingCashHint) }
                    item { NumberInput(S.openingCashSimple, cash) }
                    item { Text(S.openingUnitsQuestion, style = MaterialTheme.typography.titleMedium) }
                    item { ChoiceCard(S.openingNone, S.openingNoneHint, pastBalances == false) { pastBalances = false } }
                    item { ChoiceCard(S.openingSome, S.openingSomeHint, pastBalances == true) { pastBalances = true } }
                    if (pastBalances == true) {
                        item { Hint(S.openingUnitsHint) }
                        items(rows.size) { i ->
                            val label = rows[i].label.trim()
                            SectionCard { OpeningUnitInput("${S.unit} ${Fmt.ltr(label)}", pastField(label), pastOwes[label] ?: true) { pastOwes[label] = it } }
                        }
                        item {
                            val v = pastSigned().filterNotNull()
                            Text(S.openingSummary.format(mf().withUnit(v.filter { it > 0 }.sum()), mf().withUnit(-v.filter { it < 0 }.sum())),
                                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
        // A greyed-out button alone left people guessing: say what is missing.
        val amountsOk = cash.valid && (pastBalances != true || pastSigned().all { it != null })
        val why = when (step) {
            0 -> if (name.isBlank()) S.whyName else null
            1 -> unitsProblem(rows)
            3 -> if (planValid) null else if (fixed == null) S.whyChargeKind else S.whyChargeAmount
            4 -> if (!amountsOk) S.whyAmounts else if (pastBalances == null) S.whyPast else null
            else -> null
        }
        if (why != null && !typingInLittleRoom) Text(why, Modifier.padding(horizontal = 16.dp).padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!typingInLittleRoom) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (step > 0) OutlinedButton(onClick = { step-- }) { Text(S.previousStep) } else if (onCancel != null) TextButton(onClick = onCancel) { Text(S.cancel) }
            Spacer(Modifier.weight(1f))
            when (step) {
                0 -> Button(onClick = { step = 1 }, enabled = why == null) { Text(S.next) }
                1 -> Button(onClick = { step = 2 }, enabled = why == null) { Text(S.next) }
                2 -> Button(onClick = { step = 3 }) { Text(S.next) }
                3 -> Button(onClick = { step = 4 }, enabled = why == null) { Text(S.next) }
                else -> Button(onClick = {
                    vm.run(S.saved, onSuccess = onDone) {
                        val plan = if (fixed == true) plan() else BuildingRepository.ChargePlan.SplitBills
                        val id = vm.repos.buildings.setup(name, address, toman, 1000, rows.map { it.toDraft() }, cash.value ?: 0, 0, plan,
                            BuildingRepository.SharedBills(water, gas), if (pastBalances == true) pastSigned().map { it!! } else emptyList())
                        vm.select(id)
                    }
                }, enabled = why == null) { Text(S.finish) }
            }
        }
    }
}

/** A large tappable option: title, one-line explanation, selected state. */
@Composable
private fun ChoiceCard(title: String, body: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.OutlinedCard(
        onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.outlinedCardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow),
        border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.RadioButton(selected = selected, onClick = onClick)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (body.isNotBlank()) Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** ▲▼ to move a unit up or down the list; a missing action greys its arrow out. */
@Composable
fun MoveButtons(onUp: (() -> Unit)?, onDown: (() -> Unit)?) {
    androidx.compose.material3.IconButton(onClick = { onUp?.invoke() }, enabled = onUp != null) {
        Icon(Icons.Filled.KeyboardArrowUp, S.moveUp)
    }
    androidx.compose.material3.IconButton(onClick = { onDown?.invoke() }, enabled = onDown != null) {
        Icon(Icons.Filled.KeyboardArrowDown, S.moveDown)
    }
}

/** «ندارد، ۱، ۲، ۳» parking spaces. */
@Composable
private fun ParkingChips(count: Int, onChange: (Int) -> Unit) =
    SingleChoice((0..3).toList(), count, onChange) { if (it == 0) S.noParking else Fmt.number(it.toLong()) }

@Composable
private fun UnitRowEditor(r: UnitRow, onChange: (UnitRow) -> Unit, onRemove: () -> Unit, onUp: (() -> Unit)?, onDown: (() -> Unit)?) {
    // Two fields to a line and wrapping controls: four fields in one line broke their names in the
    // middle and pushed ▼ off a phone with large text.
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(r.label, { onChange(r.copy(label = it)) }, Modifier.weight(1f), label = { Text(S.unit) }, singleLine = true, isError = r.label.isBlank())
            // Move the row, e.g. an extra unit added at the end that belongs on the first floor.
            MoveButtons(onUp, onDown)
            androidx.compose.material3.IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "${S.delete} ${S.unit} ${r.label}") }
        }
        com.github.opscalehub.dong.ui.FloorStepper(r.floor) { onChange(r.copy(floor = it)) }
        com.github.opscalehub.dong.ui.TilePair(
            { m -> RowField(S.people, r.occupants, m) { onChange(r.copy(occupants = it)) } },
            { m -> RowField(S.areaShort, r.area, m) { onChange(r.copy(area = it)) } })
        Text(S.parkingLabel, style = MaterialTheme.typography.labelLarge)
        ParkingChips(r.parking) { onChange(r.copy(parking = it)) }
    }
}

@Composable
private fun RowField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, modifier, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), visualTransformation = PersianDigitsTransformation)

@Composable
fun BuildingsScreen(vm: AppViewModel, nav: NavController) {
    val buildings by vm.buildings.collectAsState()
    val current by vm.building.collectAsState()
    var deleting by remember { mutableStateOf<BuildingEntity?>(null) }

    ScreenList {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { nav.navigate(Routes.SETUP) }, Modifier.fillMaxWidth()) { Text(S.setupTitle) }
                OutlinedButton(onClick = { loadDemo(vm) { nav.popBackStack() } }, Modifier.fillMaxWidth()) { Text(S.createSampleDemo) }
            }
        }
        items(buildings.size) { i ->
            val b = buildings[i]
            SectionCard {
                ClickRow({ vm.select(b.id); nav.popBackStack() }) {
                    RadioButton(selected = b.id == current?.id, onClick = { vm.select(b.id); nav.popBackStack() })
                    UnitChip(b.name.take(1))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.name, style = MaterialTheme.typography.titleMedium)
                        if (b.address.isNotBlank()) Hint(b.address)
                    }
                    TextButton(onClick = { deleting = b }) { Text(S.delete) }
                }
            }
        }
    }
    deleting?.let { b ->
        var typed by remember { mutableStateOf("") }
        FormDialog(S.deleteBuilding, { deleting = null }, {
            vm.run(S.done, onSuccess = { deleting = null }) { vm.repos.buildings.delete(b.id) }
        }, canConfirm = typed.trim() == b.name, confirmText = S.delete) {
            Text(S.deleteBuildingWarn)
            TextInput(S.buildingName, typed, { typed = it })
        }
    }
}
