package us.projectplanner.android.ui.report

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.PayrunSnapshot
import us.projectplanner.android.data.PayrunSnapshotBuilder
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PayrunLink
import us.projectplanner.android.rulebook.PayrunPeriod
import us.projectplanner.android.rulebook.PayrunPeriods
import us.projectplanner.android.rulebook.PayrunSnapshotTexts
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes

/*
 * The Payrun Snapshot page's choices (wave 5 slice 1, A36), as iOS `PayrunSnapshotView` makes them. Every period, label
 * and row is the rulebook's; these tests check only which one the page shows and where a cell opens. The texts and
 * periods are what canonical-business.js 1.122.2 answers (checked with node); the real engine runs on the emulator
 * (core/rulebook PayrunSnapshotRulesTest).
 */

/** Answers by function name; a name it does not know gets no answer. */
private class Canned(val answers: Map<String, JsonElement>) : RulebookEngine {
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = one(function)
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { one(it.function) }
    private fun one(function: String): RuleAnswer = answers[function]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned")
}

private val texts = PayrunSnapshotTexts(
    label = "Payrun Snapshot",
    columns = listOf("Name", "User level", "Employment type", "Timesheet", "Overtime", "Expenses", "Price work"),
    periodLabels = mapOf("paye" to "Current PAYE period", "paymentRun" to "Current payment run period", "custom" to "Custom range"),
    employmentNote = "Employment type is taken on the last day of the period.",
    customInvalidMessage = "Choose a start and end date.",
    emptyMessage = "Nobody to show for this period.",
)
private val paye = PayrunPeriod("paye", "2026-11-26", "2026-12-25", "PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec")
private val run = PayrunPeriod("paymentRun", "2026-12-07", "2026-12-13", "Payment run: Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec")
private const val PAYE_MESSAGE = "Ask an admin to set the PAYE payday"
private const val RUN_MESSAGE = "Payment runs are not set up yet. Set them in Settings → Payment runs and timesheets."

private fun snapshot(periods: PayrunPeriods) = PayrunSnapshot(texts, periods, "2026-12-08", JsonObject(emptyMap()), bookingsFrom = "")

class PayrunSnapshotPresentTest {
    @Test fun thePayePeriodComesFirstThenThePaymentRunThenCustom() {
        assertEquals("paye", PayrunSnapshotPresent.defaultKind(PayrunPeriods(paye, null, run, null)))
        assertEquals("paymentRun", PayrunSnapshotPresent.defaultKind(PayrunPeriods(null, PAYE_MESSAGE, run, null)))
        assertEquals("custom", PayrunSnapshotPresent.defaultKind(PayrunPeriods(null, PAYE_MESSAGE, null, RUN_MESSAGE)))
    }

    @Test fun theCustomRangeStartsAsThePayePayrunElseToday() {
        assertEquals("2026-11-26" to "2026-12-25", PayrunSnapshotPresent.defaultCustom(PayrunPeriods(paye, null, run, null), "2026-12-08"))
        assertEquals("2026-12-08" to "2026-12-08", PayrunSnapshotPresent.defaultCustom(PayrunPeriods(null, PAYE_MESSAGE, run, null), "2026-12-08"))
    }

    @Test fun aPeriodThatIsNotSetSaysWhyAndShowsNoRows() = runTest {
        val engine = Canned(emptyMap())
        val ui = PayrunSnapshotPresent.present(engine, PayrunSnapshotBuilder(engine, "Europe/London"), snapshot(PayrunPeriods(null, PAYE_MESSAGE, null, RUN_MESSAGE)), "paye", null)!!
        assertEquals(PAYE_MESSAGE, ui.note)
        assertFalse(ui.hasPeriod)
        assertTrue(ui.rows.isEmpty())
        // An unavailable period says why and cannot be chosen; Custom always can, with the screen's own words.
        assertEquals(listOf(PAYE_MESSAGE, RUN_MESSAGE, null), ui.options.map { it.detail })
        assertEquals(listOf(false, false, true), ui.options.map { it.enabled })
        assertEquals(listOf("Current PAYE period", "Current payment run period", "Custom range"), ui.options.map { it.title })
    }

    @Test fun aCustomRangeTheRulebookRefusesShowsItsMessage() = runTest {
        val engine = Canned(mapOf("payrunSnapshotCustomPeriod" to JsonNull))
        val ui = PayrunSnapshotPresent.present(engine, PayrunSnapshotBuilder(engine, "Europe/London"), snapshot(PayrunPeriods(null, PAYE_MESSAGE, null, RUN_MESSAGE)), null, "bad" to "2026-12-10")!!
        assertEquals("custom", ui.kind)
        assertEquals(texts.customInvalidMessage, ui.note)
        assertFalse(ui.hasPeriod)
    }

    /**
     * The pay run's bookings are not all here yet: the rows wait (known issue #70 (1)), so a sheet whose bookings changed
     * never first says Signed. The page says which day it needs, and the periods stay to be chosen.
     */
    @Test fun theRowsWaitForThePayRunsBookings() = runTest {
        val runs = JsonArray(listOf(JsonObject(mapOf("startDayKey" to JsonPrimitive("2026-11-23"), "endDayKey" to JsonPrimitive("2026-11-29")))))
        val engine = Canned(mapOf("payRunsOverlapping" to runs, "payrunSnapshotRows" to JsonArray(emptyList())))
        val builder = PayrunSnapshotBuilder(engine, "Europe/London")
        val periods = PayrunPeriods(paye, null, run, null)
        val waiting = PayrunSnapshotPresent.present(engine, builder, snapshot(periods).copy(bookingsFrom = "2026-12-08"), "paye", null)!!
        assertTrue(waiting.waitsForBookings)
        assertEquals("2026-11-23", waiting.bookingsNeededFrom)
        assertTrue(waiting.hasPeriod)
        assertEquals(3, waiting.options.size)
        val here = PayrunSnapshotPresent.present(engine, builder, snapshot(periods).copy(bookingsFrom = "2026-11-23"), "paye", null)!!
        assertFalse(here.waitsForBookings)
        // The bookings saved on this phone come first; until the server has answered the rows still wait.
        assertTrue(PayrunSnapshotPresent.present(engine, builder, snapshot(periods).copy(bookingsFrom = "2026-11-23", bookingsAnswered = false), "paye", null)!!.waitsForBookings)
        // The rulebook cannot say where the download starts: "Couldn't load the rules", never the stored sign-off.
        assertNull(PayrunSnapshotPresent.present(engine, builder, snapshot(periods).copy(bookingsFrom = "2026-12-08", downloadUnanswered = true), "paye", null))
        // No answer for the pay runs is no page, never a guess.
        assertNull(PayrunSnapshotPresent.present(Canned(emptyMap()), PayrunSnapshotBuilder(Canned(emptyMap()), "Europe/London"), snapshot(periods), "paye", null))
    }

    /** RULEBOOK §7: "when the rows themselves fail the page says" its message, and another period can still be chosen. */
    @Test fun rowsThatCannotBeWorkedOutSaySo() = runTest {
        val message = "The snapshot could not be worked out for this period. Nothing has been changed. Try another period, or reload the page."
        val answers = mapOf<String, JsonElement>("payRunsOverlapping" to JsonArray(emptyList()), "PAYRUN_SNAPSHOT_ROWS_FAILED_MESSAGE" to JsonPrimitive(message))
        val periods = PayrunPeriods(paye, null, run, null)
        suspend fun page(engine: RulebookEngine) = PayrunSnapshotPresent.present(engine, PayrunSnapshotBuilder(engine, "Europe/London"), snapshot(periods), "paye", null)
        val failed = page(Canned(answers))!!
        assertEquals(message, failed.rowsFailedMessage)
        assertTrue(failed.rows.isEmpty())
        assertEquals(listOf(true, true, true), failed.options.map { it.enabled })
        assertNull(page(Canned(answers + ("payrunSnapshotRows" to JsonArray(emptyList()))))!!.rowsFailedMessage)
        // A rulebook that cannot even say that is not there: "Couldn't load the rules".
        assertNull(page(Canned(answers - "PAYRUN_SNAPSHOT_ROWS_FAILED_MESSAGE")))
    }

    @Test fun noAnswerFromTheRulebookIsNoPage() = runTest {
        val engine = Canned(emptyMap())
        assertNull(PayrunSnapshotPresent.present(engine, PayrunSnapshotBuilder(engine, "Europe/London"), snapshot(PayrunPeriods(null, PAYE_MESSAGE, null, RUN_MESSAGE)), "custom", null))
    }

    @Test fun aCellOpensTheExistingReadOnlyPayPage() {
        fun link(kind: String, doc: String? = null) = PayrunLink(kind, "users", "ollie", "2026-12-07", "2026-12-13", doc)
        val range = listOf("person" to "ollie", "start" to "2026-12-07", "end" to "2026-12-13")
        assertEquals(PayrunTarget(Routes.TIMESHEET, listOf("doc" to "timesheet_ollie_1796601600") + range, over = Routes.USER_TIMESHEETS), PayrunSnapshotPresent.target(link("timesheet"), "timesheet_ollie_1796601600"))
        assertEquals(PayrunTarget(Routes.OVERTIME_LINES, range), PayrunSnapshotPresent.target(link("overtime"), null))
        assertEquals(PayrunTarget(Routes.PAYE_CLAIMS, range + ("kind" to "expense")), PayrunSnapshotPresent.target(link("expenses"), null))
        assertEquals(PayrunTarget(Routes.PAYE_CLAIMS, range + ("kind" to "priceWork")), PayrunSnapshotPresent.target(link("priceWork"), null))
        assertNull(PayrunSnapshotPresent.target(null, null))
        assertNull(PayrunSnapshotPresent.target(link("timesheet"), null))
    }

    /** iOS `destination`: somebody else's sheet is over the list of timesheets, which Back shows; the viewer's own opens alone. */
    @Test fun somebodyElsesSheetOpensOverUserTimesheets() {
        fun opened(scope: String): List<String> {
            val stack = mutableListOf<Page>()
            val nav = Navigator(stack, selectTab = {}, forget = {})
            PayrunSnapshotPresent.target(PayrunLink("timesheet", scope, "ollie", "2026-12-07", "2026-12-13", null), "sheet1")!!.openOn(nav)
            return stack.map { it.route }
        }
        assertEquals(listOf(Routes.USER_TIMESHEETS, Routes.TIMESHEET), opened("users"))
        assertEquals(listOf(Routes.TIMESHEET), opened("mine"))
    }

    /** Try again: what could not be read or worked out is loading once more, and the answer (or the message again) follows. */
    @Test fun whileTryAgainAsksThePageIsLoading() = runTest {
        val stopped = PayrunSnapshotUiState.Stopped("Some pay records did not load.")
        assertEquals(PayrunSnapshotUiState.Loading, stopped.whileAsking(true))
        assertEquals(PayrunSnapshotUiState.Loading, PayrunSnapshotUiState.RulesUnavailable.whileAsking(true))
        assertEquals(stopped, stopped.whileAsking(false))

        val engine = Canned(emptyMap())
        val ui = PayrunSnapshotPresent.present(engine, PayrunSnapshotBuilder(engine, "Europe/London"), snapshot(PayrunPeriods(null, PAYE_MESSAGE, null, RUN_MESSAGE)), "paye", null)!!
        val rowsFailed = PayrunSnapshotUiState.Ready(ui.copy(rowsFailedMessage = "The rows could not be worked out."), offline = false)
        val asking = (rowsFailed.whileAsking(true) as PayrunSnapshotUiState.Ready).ui
        assertNull(asking.rowsFailedMessage)
        assertTrue("the rows wait, the periods stay", asking.waitsForBookings)
        val shown = PayrunSnapshotUiState.Ready(ui, offline = false)
        assertEquals(shown, shown.whileAsking(true))
    }
}
