package us.projectplanner.android.ui.report

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.PayrunSnapshotRow
import us.projectplanner.android.rulebook.PayrunCell
import us.projectplanner.android.rulebook.PayrunLink
import us.projectplanner.android.rulebook.PayrunRow
import us.projectplanner.android.ui.nav.Routes
import androidx.compose.ui.test.assertTextEquals
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The Payrun Snapshot page as drawn (iOS `PayrunSnapshotView`): every word below that is not the screen's own is what
 * canonical-business.js 1.122.2 answers (PayrunSnapshotRulesTest checks the same values against the real rulebook).
 */
@RunWith(AndroidJUnit4::class)
class PayrunSnapshotContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val columns = listOf("Name", "User level", "Employment type", "Timesheet", "Overtime", "Expenses", "Price work")
    private fun link(kind: String) = PayrunLink(kind, "users", "ollie", "2026-12-07", "2026-12-13", null)
    private val blocked = PayrunCell("notApplicable", "Self Employed", "blocked", null)
    private val ollie = PayrunSnapshotRow(
        PayrunRow(
            personId = "ollie", name = "Ollie Op", level = "operative", levelLabel = "Operative", employment = "selfEmployed",
            employmentLabel = "Self-employed", employmentNote = "", active = true,
            timesheet = PayrunCell("notStarted", "Not started", "neutral", link("timesheet")),
            overtime = blocked, expenses = blocked, priceWork = blocked,
        ),
        timesheetDocumentId = "timesheet_ollie_1796601600",
    )

    private fun ui(rows: List<PayrunSnapshotRow> = listOf(ollie), kind: String = "paymentRun", paye: Boolean = false) = PayrunSnapshotUi(
        label = "Payrun Snapshot",
        options = listOf(
            PayrunPeriodOption("paye", "Current PAYE period", if (paye) "PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec" else "Ask an admin to set the PAYE payday", paye),
            PayrunPeriodOption("paymentRun", "Current payment run period", "Payment run: Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec", true),
            PayrunPeriodOption("custom", "Custom range", null, true),
        ),
        kind = kind, customStart = "2026-12-08", customEnd = "2026-12-08",
        note = "Payment run: Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec · Employment type is taken on the last day of the period.",
        hasPeriod = true, rows = rows, emptyMessage = "Nobody to show for this period.", columns = columns,
    )

    private val picks = mutableListOf<String>()
    private val opened = mutableListOf<PayrunTarget>()
    private var retries = 0

    private fun show(state: PayrunSnapshotUiState) = rule.setContent {
        PayrunSnapshotContent(state, onClose = {}, onRetry = { retries++ }, onPick = { picks += it }, onCustom = { _, _ -> }, onOpen = { opened += it })
    }

    @Test fun thePeriodsAndARowShowTheRulebooksWords() {
        show(PayrunSnapshotUiState.Ready(ui(), offline = false))
        rule.onNodeWithText("Current payment run period").assertIsDisplayed()
        rule.onNodeWithTag("payrunSnapshot.period.paymentRun.selected", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Ask an admin to set the PAYE payday").assertIsDisplayed()
        rule.onNodeWithTag("payrunSnapshot.page").performScrollToNode(hasTestTag("payrunSnapshot.row.ollie"))
        rule.onNodeWithTag("payrunSnapshot.row.ollie.name", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Operative · Self-employed").assertIsDisplayed()
    }

    @Test fun anUnavailablePeriodIgnoresTheTap() {
        show(PayrunSnapshotUiState.Ready(ui(), offline = false))
        rule.onNodeWithTag("payrunSnapshot.period.paye").performClick()
        rule.onNodeWithTag("payrunSnapshot.period.custom").performClick()
        assertEquals(listOf("custom"), picks)
    }

    /** iOS `.isSelected`: TalkBack says which period is chosen. Before, only the drawn mark did. */
    @Test fun theChosenPeriodSaysItIsChosen() {
        show(PayrunSnapshotUiState.Ready(ui(), offline = false))
        rule.onNodeWithTag("payrunSnapshot.period.paymentRun").assertIsSelected()
        rule.onNodeWithTag("payrunSnapshot.period.paye").assertIsNotSelected()
        rule.onNodeWithTag("payrunSnapshot.period.custom").assertIsNotSelected()
    }

    /** Before, a long name took the whole line and "not active" had none of it; then the name's words were split beside it. */
    @Test fun aLongNameAndNotActiveAreBothWholeUnderEachCondition() {
        val left = ollie.copy(row = ollie.row.copy(name = "Christopher Montgomery Featherstone", active = false))
        rule.showUnderEachCondition(content = {
            PayrunSnapshotContent(PayrunSnapshotUiState.Ready(ui(rows = listOf(left)), offline = false), onClose = {}, onRetry = {}, onPick = {}, onCustom = { _, _ -> }, onOpen = {})
        }) {
            rule.onNodeWithTag("payrunSnapshot.page").performScrollToNode(hasTestTag("payrunSnapshot.row.ollie"))
            rule.onNodeWithTag("payrunSnapshot.row.ollie.name", useUnmergedTree = true).assertUsable().assertTextNotCut()
            rule.onNodeWithText("not active", useUnmergedTree = true).assertUsable().assertTextNotCut()
        }
    }

    @Test fun aLinkedCellOpensTheSheet() {
        show(PayrunSnapshotUiState.Ready(ui(), offline = false))
        rule.onNodeWithTag("payrunSnapshot.page").performScrollToNode(hasTestTag("payrunSnapshot.row.ollie"))
        rule.onNodeWithTag("payrunSnapshot.cell.timesheet", useUnmergedTree = true).performClick()
        assertEquals(Routes.TIMESHEET, opened.single().route)
        assertEquals("timesheet_ollie_1796601600", opened.single().args.toMap()["doc"])
        assertEquals("the list of timesheets is under it", Routes.USER_TIMESHEETS, opened.single().over)
    }

    /** Ollie signed, then his bookings changed (known issue #70 (1)); a second sheet of his could not be checked. */
    private val changed = ollie.copy(
        row = ollie.row.copy(timesheet = PayrunCell("notStarted", "Awaiting re-sign", "neutral", link("timesheet"))),
        unreadNote = "One timesheet could not be checked for booking changes, so its stored sign-off is shown.",
    )

    @Test fun aChangedSheetSaysAwaitingReSignAndAnUncheckedOneSaysSo() {
        rule.showUnderEachCondition(content = {
            PayrunSnapshotContent(PayrunSnapshotUiState.Ready(ui(rows = listOf(changed)), offline = false), onClose = {}, onRetry = {}, onPick = {}, onCustom = { _, _ -> }, onOpen = { opened += it })
        }) {
            rule.onNodeWithTag("payrunSnapshot.page").performScrollToNode(hasTestTag("payrunSnapshot.row.ollie"))
            rule.onNodeWithTag("payrunSnapshot.row.ollie.unread", useUnmergedTree = true).assertTextEquals(changed.unreadNote!!).assertTextNotCut()
            rule.onNodeWithTag("payrunSnapshot.cell.timesheet.label", useUnmergedTree = true).performScrollTo().assertTextEquals("Awaiting re-sign").assertTextNotCut()
            rule.onNodeWithTag("payrunSnapshot.cell.timesheet", useUnmergedTree = true).performClick()
        }
        assertEquals(List(PhoneCondition.entries.size) { Routes.TIMESHEET }, opened.map { it.route })
    }

    @Test fun whileThePayRunsBookingsComeTheRowsWait() {
        show(PayrunSnapshotUiState.Ready(ui(rows = emptyList()).copy(waitsForBookings = true), offline = false))
        rule.onNodeWithTag("payrunSnapshot.page").performScrollToNode(hasTestTag("payrunSnapshot.rows.loading"))
        rule.onNodeWithTag("payrunSnapshot.empty").assertDoesNotExist()
    }

    /** The rows could not be worked out: why, with Try again, and the periods stay to be chosen. */
    @Test fun rowsThatCannotBeWorkedOutSaySoUnderEachCondition() {
        val message = "The snapshot could not be worked out for this period. Nothing has been changed. Try another period, or reload the page."
        rule.showUnderEachCondition(content = {
            PayrunSnapshotContent(PayrunSnapshotUiState.Ready(ui(rows = emptyList()).copy(rowsFailedMessage = message), offline = false), onClose = {}, onRetry = { retries++ }, onPick = {}, onCustom = { _, _ -> }, onOpen = {})
        }) {
            rule.onNodeWithTag("payrunSnapshot.periods").assertExists()
            rule.onNodeWithTag("payrunSnapshot.page").performScrollToNode(hasTestTag("payrunSnapshot.rowsFailed"))
            rule.onNodeWithTag("payrunSnapshot.rowsFailed").assertTextEquals(message).assertTextNotCut()
            rule.onNodeWithTag("payrunSnapshot.empty").assertDoesNotExist()
            rule.onNodeWithTag("payrunSnapshot.rowsRetry").performScrollTo().assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, retries)
    }

    @Test fun nobodyToShowSaysSo() {
        show(PayrunSnapshotUiState.Ready(ui(rows = emptyList()), offline = true))
        rule.onNodeWithTag("payrunSnapshot.lastUpdated").assertIsDisplayed()
        rule.onNodeWithTag("payrunSnapshot.page").performScrollToNode(hasTestTag("payrunSnapshot.empty"))
        rule.onNodeWithText("Nobody to show for this period.").assertIsDisplayed()
    }

    @Test fun noRulesAndNoPayOfferTryAgain() {
        show(PayrunSnapshotUiState.RulesUnavailable)
        rule.onNodeWithTag("payrunSnapshot.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("payrunSnapshot.retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun payThatCannotBeReadOffersTryAgain() {
        show(PayrunSnapshotUiState.Stopped("Could not load pay details, so this report cannot be built yet. Try again."))
        rule.onNodeWithTag("payrunSnapshot.stopped").assertIsDisplayed()
        rule.onNodeWithTag("payrunSnapshot.stoppedRetry").performClick()
        assertEquals(1, retries)
    }

    private val stopped = "Could not load overtime, price work and expense records and timesheets for Jo Lee, Al Lee, so this report cannot be built yet. Try again."

    /** Known issue #570: something could not be read, so there are no figures, only why (the rulebook's words) and Try again. */
    @Test fun aReadThatFailedSaysWhyAndShowsNoFigures() {
        show(PayrunSnapshotUiState.Stopped(stopped))
        rule.onNodeWithTag("payrunSnapshot.stopped").assertTextEquals(stopped)
        rule.onNodeWithTag("payrunSnapshot.periods").assertDoesNotExist()
        rule.onNodeWithTag("payrunSnapshot.lastUpdated").assertDoesNotExist()
        rule.onNodeWithTag("payrunSnapshot.stoppedRetry").performClick()
        assertEquals(1, retries)
    }

    @Test fun aReadThatFailedStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            PayrunSnapshotContent(PayrunSnapshotUiState.Stopped(stopped), onClose = {}, onRetry = { retries++ }, onPick = {}, onCustom = { _, _ -> }, onOpen = {})
        }) {
            rule.onNodeWithTag("payrunSnapshot.stopped").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("payrunSnapshot.stoppedRetry").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, retries)
    }
}
