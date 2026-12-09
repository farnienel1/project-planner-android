package us.projectplanner.android.ui.booking

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Edit booking as the job grid (inline START / FINISH wheels) and the subcontractor editor ("Operatives on site", a solid
 * bar, the offline-greyed trash) show it, for hand-made states. Every figure and label stands in for a rulebook answer.
 */
@RunWith(AndroidJUnit4::class)
class BookingEditorGridAndFirmContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val presses = mutableListOf<String>()

    private val actions = BookingEditorActions(
        onDelete = { presses += "delete" },
        onSave = { presses += "save" },
        onStart = { presses += "start:$it" },
        onEnd = { presses += "end:$it" },
        onToggleContact = { presses += "contact:$it" },
    )

    private val grid = BookingEditorUi(
        personName = "Mia Manager",
        initials = "MM",
        subtitle = "Wed 9 Dec · C1 One",
        canDelete = true,
        startText = "08:00",
        endText = "16:30",
        startMinutes = 480,
        endMinutes = 990,
        timeline = Timeline(listOf(Segment(480, 960, false), Segment(960, 990, true)), 720, 750),
        legendShowsBreak = true,
        breakCard = BreakCard(on = true, caption = "30 mins deducted 12:00–12:30", removedNote = false),
        inlineWheels = true,
    )

    private val firm = BookingEditorUi(
        personName = "Acme Sparks",
        initials = "AS",
        subtitle = "Wed 9 Dec",
        canDelete = true,
        startText = "07:30",
        endText = "16:00",
        startMinutes = 450,
        endMinutes = 960,
        timeline = Timeline(listOf(Segment(450, 960, false)), null, null),
        solidTimeline = true,
        people = PeopleSectionUi(
            "Acme Sparks",
            listOf(PeopleRowUi("c-ann", "Ann Spark", "ann@example.test", true), PeopleRowUi("c-bob", "Bob Wire", "", false)),
        ),
    )

    private fun show(ui: BookingEditorUi) = rule.setContent { BookingHoursEditorContent(ui, actions) }

    @Test fun theGridShowsStartAndFinishWheelsOpen() {
        show(grid)
        rule.onNodeWithTag("bookingEditor.inlineHours").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("FINISH").assertExists()
        rule.onNodeWithTag("bookingEditor.inline.start.value").assertTextEquals("08:00")
        rule.onNodeWithTag("bookingEditor.inline.end.value").assertTextEquals("16:30")
        // No tiles: the wheels are always open.
        rule.onNodeWithTag("bookingEditor.startTile").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.start.minute.15").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.end.minute.45").performScrollTo().performClick()
        // 08:00 → 08:15 (495); 16:30 → 16:45 (1005).
        assertEquals(listOf("start:495", "end:1005"), presses)
    }

    @Test fun theFirmsEditorShowsItsPeopleAndTicks() {
        show(firm)
        rule.onNodeWithTag("bookingEditor.people").assertIsDisplayed()
        rule.onNodeWithText("Operatives on site").assertIsDisplayed()
        rule.onNodeWithText("Select who from Acme Sparks is booked. Leave none selected for firm-wide attendance.").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.people.c-ann").assertIsSelected()
        rule.onNodeWithTag("bookingEditor.people.c-bob").assertIsNotSelected().performClick()
        assertEquals(listOf("contact:c-bob"), presses)
    }

    @Test fun theFirmsEditorHasAPlainSaveAndNoLegendRateOrBreak() {
        show(firm)
        rule.onNodeWithTag("bookingEditor.person").assertTextEquals("Acme Sparks")
        rule.onNodeWithTag("bookingEditor.subtitle").assertTextEquals("Wed 9 Dec")
        rule.onNodeWithTag("bookingEditor.timeline").assertExists()
        rule.onNodeWithText("Overtime").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.breakCard").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.rateCard").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.glance").assertDoesNotExist()
        // Q21 (suggested): no "This user is PAYE and is not paid hourly." line for a firm.
        rule.onNodeWithText("This user is PAYE and is not paid hourly.").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.save").assertTextEquals("Save").performClick()
        assertEquals(listOf("save"), presses)
    }

    @Test fun offlineTheTrashIsGreyedOutWithTheRulebooksMessage() {
        show(firm.copy(deleteDisabledReason = "Connect to the internet to change this"))
        rule.onNodeWithTag("bookingEditor.delete").assertIsNotEnabled()
        rule.onNodeWithTag("bookingEditor.deleteDisabled").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
        assertEquals(emptyList<String>(), presses)
    }
}
