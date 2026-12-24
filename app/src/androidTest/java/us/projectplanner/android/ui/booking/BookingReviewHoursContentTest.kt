package us.projectplanner.android.ui.booking

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** ⚙ on a timesheet's labour line (iOS `TimesheetPayrollLineEditHoursSheet`): the hours editor over one stored booking. */
@RunWith(AndroidJUnit4::class)
class BookingReviewHoursContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val presses = mutableListOf<String>()
    private val actions = BookingEditorActions(onCancel = { presses += "cancel" }, onSave = { presses += "save" }, onCloseRefusal = { presses += "read" })
    private val note = "Saving changes the booking itself, so scheduling, daily overview and the weekly report show the new hours. You can keep reviewing; the person sees the change when you counter-sign."
    private val hours = BookingEditorUi(
        personName = "", initials = "", subtitle = "", canDelete = false, startText = "07:30", endText = "18:00", startMinutes = 450, endMinutes = 1080,
        glance = Glance(primary = "11 hours", onSiteHours = "10.5h on site", tiles = listOf(Tile("8", "Standard", null, false), Tile("2", "Overtime", "×1.5 → 3h", true))),
        timeline = Timeline(listOf(Segment(450, 960, false), Segment(960, 1080, true)), 720, 750),
        breakCard = BreakCard(on = true, caption = "30 min deducted", removedNote = false),
        breakdown = Breakdown("", listOf(BreakdownRow("total", "Total", emptyList(), "11h"))),
        review = HoursReviewUi("Mon 30 Nov · J-1 · Station Road refurbishment", note, amount = "£350.63"),
    )

    private fun words(tag: String, text: String) = rule.onNode(hasText(text) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true).assertExists()

    @Test fun itNamesTheBookingSaysWhatSavingDoesAndWhatItWouldPay() {
        rule.setContent { BookingHoursEditorContent(hours, actions) }
        rule.onNodeWithTag("bookingEditor.title").assertTextEquals("Edit Hours")
        rule.onNodeWithTag("bookingEditor.subtitle").assertTextEquals("Mon 30 Nov · J-1 · Station Road refurbishment")
        rule.onNodeWithTag("bookingEditor.person").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.delete").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.review.amount").performScrollTo()
        words("bookingEditor.review.amount", "Revised amount (this booking)")
        words("bookingEditor.review.amount", "£350.63")
        rule.onNodeWithTag("bookingEditor.review.note").assertTextEquals(note)
        rule.onNodeWithTag("bookingEditor.saveTop").assertTextEquals("Save to booking")
        rule.onNodeWithTag("bookingEditor.save").assertTextEquals("Save to booking").performClick()
        assertEquals(listOf("save"), presses)
    }

    @Test fun whileItSavesNothingIsPressedTwiceAndARefusalIsRead() {
        var ui by mutableStateOf(hours.copy(review = hours.review!!.copy(saving = true)))
        rule.setContent { BookingHoursEditorContent(ui, actions) }
        rule.onNodeWithTag("bookingEditor.save").assertIsNotEnabled()
        ui = hours.copy(review = hours.review!!.copy(refusal = "You can't change this booking from the timesheet."))
        rule.onNodeWithText("Cannot save these hours").assertExists()
        rule.onNodeWithText("You can't change this booking from the timesheet.").assertExists()
        rule.onNodeWithTag("bookingEditor.review.refusal.ok").performClick()
        assertEquals(listOf("read"), presses)
    }

    @Test fun hoursThatCannotBeSavedShowNoAmount() {
        rule.setContent { BookingHoursEditorContent(hours.copy(review = hours.review!!.copy(amount = null)), actions) }
        rule.onNodeWithTag("bookingEditor.review.amount").performScrollTo()
        words("bookingEditor.review.amount", "—")
    }

    @Test fun theSheetUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookingHoursEditorContent(hours, actions) }) { condition ->
            rule.onNodeWithTag("bookingEditor.cancel").assertUsable()
            rule.assertTextsNotCut("bookingEditor.subtitle")
            rule.onNodeWithTag("bookingEditor.review.amount").performScrollTo()
            rule.assertTextsNotCut("bookingEditor.review.amount")
            rule.assertTextsNotCut("bookingEditor.review.note")
            rule.onNodeWithTag("bookingEditor.save").assertUsable()
            if (condition.dark) rule.textOf("bookingEditor.review.note").assertStandsOutInDark()
        }
    }
}
