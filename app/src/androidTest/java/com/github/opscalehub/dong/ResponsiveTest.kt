package com.github.opscalehub.dong

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.opscalehub.dong.data.BuildingRepository
import com.github.opscalehub.dong.data.Clock
import com.github.opscalehub.dong.data.Repos
import com.github.opscalehub.dong.domain.calendar.Jalali
import com.github.opscalehub.dong.i18n.Fa
import com.github.opscalehub.dong.i18n.Fmt
import com.github.opscalehub.dong.ui.S
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Walks the main screens on several window and font sizes and fails on text that is cut or runs off the
 * side. FOR EMULATORS: it changes the display size and font of the device and deletes the debug app's
 * buildings. Pictures are left in the app's files/shots.
 */
@RunWith(AndroidJUnit4::class)
class ResponsiveTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as DongApp
    private val problems = LinkedHashSet<String>()

    private fun sh(c: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(c)).use { it.readBytes().decodeToString() }

    private fun wipe() = runBlocking { app.container.db.buildingDao().buildings().forEach { app.container.repos.buildings.delete(it.id) } }

    @Before fun start() { sh("input keyevent WAKEUP"); sh("wm dismiss-keyguard"); wipe() }

    @After fun reset() { sh("wm size reset"); sh("wm density reset"); sh("settings put system font_scale 1.0") }

    private fun window(widthDp: Int, heightDp: Int, font: Float) {
        sh("wm size ${widthDp * 2}x${heightDp * 2}"); sh("wm density 320"); sh("settings put system font_scale $font")
        Thread.sleep(1200)
    }

    private fun wait(t: String) = rule.waitUntil(15_000) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun click(t: String) {
        rule.waitUntil(10_000) { rule.onAllNodes((hasText(t) or hasContentDescription(t)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        val n = rule.onAllNodes((hasText(t) or hasContentDescription(t)) and hasClickAction())
        val last = n[n.fetchSemanticsNodes().size - 1]
        runCatching { last.performScrollTo() }
        last.performClick(); rule.waitForIdle()
    }

    private fun checkTexts(where: String) {
        rule.waitForIdle()
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { root ->
            fun walk(n: SemanticsNode) {
                val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString()
                if (text != null) {
                    val out = mutableListOf<TextLayoutResult>()
                    n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
                    // Unbounded text (chips in a sideways-scrolling row) has nothing to be cut by.
                    out.filter { it.layoutInput.constraints.hasBoundedWidth }.forEach { l ->
                        val full = l.layoutInput.text.text
                        for (i in 0 until l.lineCount) {
                            if (l.isLineEllipsized(i) || l.getLineRight(i) - l.getLineLeft(i) > n.size.width + 2) problems += "$where: cut «$text»"
                            val e = l.getLineEnd(i)
                            if (e in 1 until full.length && full[e - 1].isLetterOrDigit() && full[e].isLetterOrDigit()) problems += "$where: word broken «$text»"
                        }
                        if (l.multiParagraph.height > n.size.height + 2) problems += "$where: too tall «$text»"
                    }
                    val x = n.positionInRoot.x
                    if (n.size.width > 0 && (x < -1 || x + n.size.width > root.size.width + 1)) problems += "$where: off the side «$text»"
                }
                n.children.forEach(::walk)
            }
            walk(root)
        }
    }

    /** Back closes the keyboard; pressed only while one is open, or it would leave the screen. */
    private fun closeKeyboard() {
        if ("mInputShown=true" !in sh("dumpsys input_method")) return
        inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        Thread.sleep(1000); rule.waitForIdle()
    }

    private fun shot(tag: String, name: String) {
        val dir = File(inst.targetContext.filesDir, "shots").apply { mkdirs() }
        inst.uiAutomation.takeScreenshot()?.let { b -> File(dir, "$tag-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    }

    /** Checks a screen at every scroll position of its list; [tag] names the picture of its top. */
    private fun screen(tag: String, name: String) {
        rule.waitForIdle(); Thread.sleep(300)
        shot(tag, name)
        checkTexts("$tag $name")
        for (i in 1..14) {
            val ok = runCatching { rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(i) }.isSuccess
            if (!ok) break
            checkTexts("$tag $name")
        }
        runCatching { rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(0) }
    }

    /** Azar closed a day early with two units in debt; the app itself starts Dey (or whatever month today is in). */
    private fun seed() = runBlocking {
        val c = app.container
        val real = Jalali.fromEpochDay(c.repos.clock.today())
        val first = c.repos.clock.today() - real.day + 1 // first day of this month
        val prev = Jalali.fromEpochDay(first - 1)
        val clock = object : Clock { var d = first - prev.day; var m = System.currentTimeMillis() - 86_400_000; override fun now() = m++; override fun today() = d }
        val r = Repos(c.db, clock)
        val drafts = listOf(-2, -1, 0, 1, 2, 3, 4, 5, 10, 10).mapIndexed { i, f -> BuildingRepository.UnitDraft(Fa.unitLabel(f, i + 1), f, 10_000, 3, 1) }
        val b = r.buildings.setup("نمونه بازبینی", "", true, 1000, drafts, 1_200_000_000, 0, BuildingRepository.ChargePlan.Fixed(perUnit = 28_100_000))
        val cash = c.db.financeDao().cashAccounts(b).first().id
        c.db.buildingDao().units(b).take(8).forEach { r.finance.receivePayment(b, it.id, 28_100_000, cash, clock.d + 5) }
        clock.d = first - 2
        r.periods.finalize(c.db.periodDao().periods(b).single().id)
        prev
    }

    private fun walk(w: Int, h: Int, font: Float) {
        val tag = "w${w}x${h}f${(font * 10).toInt()}"
        window(w, h, font)
        val prev = seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.waitUntil(15_000) { runBlocking { val b = app.container.db.buildingDao().buildings().single(); app.container.db.periodDao().periods(b.id).size == 2 } }
            val now = Jalali.fromEpochDay(app.container.repos.clock.today()).let { d -> "${Jalali.monthNames[d.month - 1]} ${Fmt.digits(d.year.toString())}" }
            wait(S.thisMonth)
            // The reported bug: Home and the reports kept the closed month after the new one had started.
            rule.waitUntil(10_000) { rule.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
            screen(tag, "1home")
            val shown = runCatching { // the card appears once the report has loaded
                rule.waitUntil(15_000) { runCatching { rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText("${S.collectionRate} — $now")) }.isSuccess }
            }.isSuccess
            assertTrue("Home shows the collection of $now", shown)
            assertTrue(rule.onAllNodesWithText("${S.collectionRate} — ${Jalali.monthNames[prev.month - 1]}", substring = true).fetchSemanticsNodes().isEmpty())
            click(S.tabReports); wait("${S.collectionRate} — $now"); screen(tag, "3reports")
            click(S.tabUnits); wait(Fa.floor(-2)); screen(tag, "4units")
            click("${S.unit} ${Fmt.ltr(Fa.unitLabel(-2, 1))}"); wait(S.payNow); screen(tag, "5unit")
            click(S.edit); wait(Fa.floor(-2)); screen(tag, "6unitedit"); click(S.cancel)
            click(S.back)
            click(S.tabExpenses); click(S.newExpense); wait(S.amount); screen(tag, "7expense")
            val amount = rule.onAllNodes(hasSetTextAction() and hasText(S.amount, substring = true))[0]
            amount.performScrollTo().performClick()
            Thread.sleep(1200) // the keyboard slides in
            amount.assertIsDisplayed(); shot(tag, "7keys")
            closeKeyboard(); click(S.back)
            click(S.tabMore); screen(tag, "8more")
        }
        wipe()
        ActivityScenario.launch(MainActivity::class.java).use {
            click(S.setupTitle); wait(S.buildingName)
            rule.onNode(hasSetTextAction() and hasText(S.buildingName, substring = true)).performTextInput("آزمون")
            Thread.sleep(1200) // the keyboard slides in
            rule.onNode(hasSetTextAction() and hasText("آزمون", substring = true)).assertIsDisplayed()
            screen(tag, "9wizard1")
            closeKeyboard() // the buttons are back
            click(S.next); click(S.groundUnits); click(S.generateUnitsButton); screen(tag, "9wizard2")
            click(S.next); click(S.next); click(S.chargeFixedTitle); screen(tag, "9wizard4")
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun phone320() = walk(320, 640, 1f)
    @Test fun phone320largeText() = walk(320, 640, 1.3f)
    @Test fun phone360() = walk(360, 780, 1f)
    @Test fun phone360text15() = walk(360, 780, 1.5f)
    @Test fun phone393text20() = walk(393, 850, 2f)
    @Test fun phoneLandscape() = walk(780, 360, 1f)
    @Test fun tablet() = walk(800, 1280, 1.3f)
    @Test fun tabletLandscape() = walk(1280, 800, 1f)

    private fun row() {
        rule.waitUntil(10_000) { runCatching { rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText("همکف ۱")) }.isSuccess }
    }

    @Test
    fun wizardKeepsWhatWasTyped() {
        window(360, 780, 1f)
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            click(S.setupTitle); wait(S.buildingName)
            rule.onNode(hasSetTextAction() and hasText(S.buildingName, substring = true)).performTextInput("ساختمان چرخان")
            click(S.next); click(S.groundUnits); click(S.generateUnitsButton)
            row(); window(780, 360, 1f) // turned on its side
            row()
            sc.recreate() // closed in the background and reopened
            row()
            inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            wait("ساختمان چرخان")
            assertEquals(0, runBlocking { app.container.db.buildingDao().buildings().size })
        }
    }

    /** The amount typed as Toman follows a change of mind to Rial: same digits, new unit, nothing multiplied. */
    @Test
    fun moneyUnitChosenInTheWizard() {
        window(393, 850, 1f)
        ActivityScenario.launch(MainActivity::class.java).use {
            click(S.setupTitle); wait(S.buildingName)
            rule.onNode(hasSetTextAction() and hasText(S.buildingName, substring = true)).performTextInput("ریالی")
            click(S.next); click(S.generateUnitsButton); click(S.next); click(S.next); click(S.chargeFixedTitle)
            rule.onNode(hasSetTextAction() and hasText(S.ratePerUnit, substring = true)).performScrollTo().performTextInput("5000000")
            wait(S.showToman)
            // The first Back may only close the keyboard.
            var presses = 0
            while (rule.onAllNodesWithText(S.moneyUnitQuestion).fetchSemanticsNodes().isEmpty() && presses++ < 6) {
                inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rule.waitForIdle(); Thread.sleep(700)
            }
            click(S.showRial); click(S.next); click(S.next); click(S.next)
            wait(S.showRial)
            click(S.next); click(S.openingNone); click(S.finish)
            rule.waitUntil(15_000) { runBlocking { app.container.db.buildingDao().buildings().isNotEmpty() } }
            val b = runBlocking { app.container.db.buildingDao().buildings().single() }
            assertEquals(1L, b.displayDivisor)
            assertEquals(listOf(5_000_000L), runBlocking { app.container.db.expenseDao().chargeItems(b.id).map { it.amountMinor } })
        }
    }
}
