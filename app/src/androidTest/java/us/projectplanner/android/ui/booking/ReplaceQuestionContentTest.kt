package us.projectplanner.android.ui.booking

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.ReplaceSignedQuestion
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/** The question before a Replace of a booking on a signed timesheet (`bookingReplaceSignedTimesheetQuestion`, 1.190.0). */
@RunWith(AndroidJUnit4::class)
class ReplaceQuestionContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val question = ReplaceSignedQuestion(
        "This day is on a signed timesheet. If it has not been exported, it goes back to the person to review and sign again. An exported timesheet does not change.\n\nReplace the booking anyway?",
        "OK", "Cancel", "Not replaced — nothing was saved.",
    )

    @Test fun itsTwoButtonsAnswerIt() {
        val answers = mutableListOf<Boolean>()
        rule.setContent { ReplaceQuestion(question) { answers += it } }
        rule.onNodeWithTag("booking.replaceQuestion.message").assertTextEquals(question.message)
        rule.onNodeWithTag("booking.replaceQuestion.ok").assertTextEquals("OK").performClick()
        rule.onNodeWithTag("booking.replaceQuestion.cancel").assertTextEquals("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(listOf(true, false), answers)
    }

    @Test fun itReadsUnderEachPhoneCondition() = rule.showUnderEachCondition(content = { ReplaceQuestion(question) {} }) {
        rule.assertTextsNotCut("booking.replaceQuestion")
        for (button in listOf("ok", "cancel")) rule.onNodeWithTag("booking.replaceQuestion.$button").assertUsable()
    }
}
