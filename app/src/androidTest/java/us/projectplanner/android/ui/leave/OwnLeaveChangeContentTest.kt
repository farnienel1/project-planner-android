package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.LeaveChangeResult
import us.projectplanner.android.rulebook.OwnLeaveRemoveCopy
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.data.LeaveDayColours

/**
 * My leave's own changes (web P57): "Request cancellation" where `ownLeaveRowAction` offers it (P272, iOS
 * `HolidayRowView`), the slot
 * editor a half day opens (iOS `HalfDayHolidayBookingEditorSheet`), a self-booker's "Remove" with "Remove this
 * booking?" (1.133.0, P300), and their alerts and toast.
 */
@RunWith(AndroidJUnit4::class)
class OwnLeaveChangeContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val approved = LeaveListRow("h1", "Mon 21 Dec", "AM", "approved", "Approved", "green")

    private fun ready(upcoming: List<LeaveListRow> = listOf(approved)) = LeaveUi.Ready(
        page = LeavePage.Mine, teamVisible = false, waitingCount = 0, monthTitle = "December 2026", leadingBlanks = 1,
        days = (1..31).map { d -> LeaveDayCell("2026-12-%02d".format(d), d, if (d == 21) "approvedHalf" else "none", isToday = false, isWeekend = false, recordId = if (d == 21) "h1" else null, colours = LeaveDayColours(if (d == 21) "approvedHalf" else "none", "selected")) },
        teamHero = null, upcoming = upcoming, requests = emptyList(), waiting = emptyList(), team = TeamListUi(),
        teamEmptyMessage = "", teamMonthTitle = "December 2026", teamLeadingBlanks = 1, teamDays = emptyList(), offline = false,
    )

    private val asked = mutableListOf<String>()

    private fun show(ui: LeaveUi, changes: LeaveChangesUi = LeaveChangesUi()) = rule.setContent {
        AnnualLeaveContent(
            ui, onPage = {}, onMonth = {},
            changes = changes,
            changeActions = LeaveChangeActions(
                onRequestCancellation = { asked += "cancel:$it" },
                onSlot = { asked += "slot:$it" },
                onSave = { asked += "save" },
                onCloseEditor = { asked += "close" },
                onMessageShown = { asked += "shown" },
                onRemove = { id, dates -> asked += "remove:$id:$dates" },
                onConfirmRemove = { asked += "confirmRemove" },
                onKeep = { asked += "keep" },
            ),
        )
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("leave.screen").performScrollToNode(hasTestTag(tag))

    /** A row the rulebook does not offer it to shows no "Request cancellation". */
    @Test fun aRowNotOfferedItShowsNoCancellationButton() {
        show(ready())
        scrollTo("leave.upcoming.h1")
        rule.onNodeWithTag("leave.upcoming.h1.requestCancellation").assertDoesNotExist()
        rule.onNodeWithText("Request cancellation").assertDoesNotExist()
    }

    /** P272: `ownLeaveRowAction` answered `requestCancellation` ([LeaveListRow.canRequestCancellation]): the button asks. */
    @Test fun aRowOfferedItAsksToCancel() {
        show(ready(listOf(approved.copy(canRequestCancellation = true))))
        scrollTo("leave.upcoming.h1.requestCancellation")
        rule.onNodeWithTag("leave.upcoming.h1.requestCancellation").assertIsDisplayed().performClick()
        assertEquals(listOf("cancel:h1"), asked)
    }

    @Test fun theSlotEditorShowsTheIPhonesWordsAndPicks() {
        show(ready(), LeaveChangesUi(editor = SlotEditorUi("h1", "AM")))
        rule.onNodeWithText("Update booking").assertIsDisplayed()
        rule.onNodeWithText("Choose full day, AM, or PM. Full days appear solid green on the calendar; half days are orange until you switch to a full day.").assertIsDisplayed()
        rule.onNodeWithTag("halfDayHolidayBookingEditor.slot.AM").assertIsSelected()
        rule.onNodeWithTag("halfDayHolidayBookingEditor.slot.FULL DAY").performClick()
        rule.onNodeWithTag("halfDayHolidayBookingEditor.save").performClick()
        rule.onNodeWithTag("halfDayHolidayBookingEditor.cancel").performClick()
        assertEquals(listOf("slot:FULL DAY", "save", "close"), asked)
    }

    @Test fun aRefusalShowsTheRulebooksWords() {
        val words = "In Jan 2026 – Dec 2026 you have 0 days of annual leave left; changing to FULL DAY would need 0.5 more days than you have available."
        show(ready(), LeaveChangesUi(message = LeaveChangeMessage.Error(words)))
        rule.onNodeWithText(words).assertIsDisplayed()
        rule.onNodeWithTag("leave.change.ok").performClick()
        assertEquals(listOf("shown"), asked)
    }

    @Test fun noAnswerSaysTheRulesCouldNotBeLoaded() {
        show(ready(), LeaveChangesUi(message = LeaveChangeMessage.Error(null)))
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    /** The iPhone's words while the figures are on their way: the rules are not to blame. */
    @Test fun figuresStillLoadingAreSaid() {
        show(ready(), LeaveChangesUi(message = OwnLeaveChanges.errorFor(LeaveChangeResult.FiguresLoading)))
        rule.onNodeWithText("Your annual leave figures are still loading. Try again in a moment.").assertIsDisplayed()
    }

    @Test fun aSavedSlotSaysLeaveUpdated() {
        show(ready(), LeaveChangesUi(message = LeaveChangeMessage.Updated))
        rule.onNodeWithTag("leave.change.toast").assertIsDisplayed()
        rule.onNodeWithText("Leave updated.").assertIsDisplayed()
    }

    // MARK: - Remove (rulebook 1.133.0, P300; iOS `HolidayRowView` "Remove", `OwnLeaveRemoveConfirmation`)

    /** The 1.133.0 pack's `OWN_LEAVE_REMOVE_COPY`. */
    private val copy = OwnLeaveRemoveCopy("Remove this booking?", "Remove", "Keep it", "Annual leave removed.")

    @Test fun aRowOfferedRemoveAsksFirst() {
        show(ready(listOf(approved.copy(canRemove = true))))
        scrollTo("leave.upcoming.h1.remove")
        rule.onNodeWithTag("leave.upcoming.h1.requestCancellation").assertDoesNotExist()
        rule.onNodeWithTag("leave.upcoming.h1.remove").assertUsable().performClick()
        assertEquals(listOf("remove:h1:Mon 21 Dec"), asked)
    }

    @Test fun aRowNotOfferedRemoveShowsNone() {
        show(ready())
        scrollTo("leave.upcoming.h1")
        rule.onNodeWithTag("leave.upcoming.h1.remove").assertDoesNotExist()
    }

    @Test fun theRemoveAlertUsesTheRulebooksWords() {
        show(ready(listOf(approved.copy(canRemove = true))), LeaveChangesUi(confirmRemove = RemoveConfirmUi("h1", "Mon 21 Dec", copy)))
        rule.onNodeWithText("Remove this booking?").assertIsDisplayed()
        rule.onNodeWithTag("leave.removeOwn.dates").assertIsDisplayed()
        rule.onNodeWithTag("leave.removeOwn.keep").assertUsable().performClick()
        rule.onNodeWithTag("leave.removeOwn.confirm").assertUsable().performClick()
        assertEquals(listOf("keep", "confirmRemove"), asked)
    }

    @Test fun aRemovalSaysTheRulebooksOutcome() {
        show(ready(), LeaveChangesUi(message = LeaveChangeMessage.Removal("Annual leave removed.")))
        rule.onNodeWithTag("leave.change.toast").assertIsDisplayed()
        rule.onNodeWithText("Annual leave removed.").assertIsDisplayed()
    }

    /** Launch checklist 6.7: the Remove button and its alert at the largest text, in dark mode and on a small phone. */
    @Test fun removeStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            AnnualLeaveContent(ready(listOf(approved.copy(canRemove = true))), onPage = {}, onMonth = {})
        }) { condition ->
            scrollTo("leave.upcoming.h1.remove")
            rule.onNodeWithTag("leave.upcoming.h1.remove").assertUsable().assertTextNotCut()
            if (condition.dark) rule.textOf("leave.upcoming.h1.remove").assertStandsOutInDark()
        }
    }

    @Test fun theRemoveAlertStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            AnnualLeaveContent(ready(), onPage = {}, onMonth = {}, changes = LeaveChangesUi(confirmRemove = RemoveConfirmUi("h1", "Mon 21 Dec", copy)))
        }) { _ ->
            rule.onNodeWithTag("leave.removeOwn.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("leave.removeOwn.confirm").assertUsable()
            rule.onNodeWithTag("leave.removeOwn.keep").assertUsable()
        }
    }
}
