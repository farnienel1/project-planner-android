package us.projectplanner.android.ui.booking

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * Edit booking as the job grid (inline START / FINISH wheels) and the subcontractor editor (a solid bar, the offline-greyed
 * trash, "Operatives on site") show it, for hand-made states. Every figure and label stands in for a rulebook answer.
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
        onPerson = { presses += "person:$it" },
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

    /** Only FINISH has 24:00, and only for a finish that is 24:00 already (`midnightFinish`). */
    @Test fun theGridsFinishWheelOffersMidnightOnlyWhenItIsTheFinish() {
        var ui by mutableStateOf(grid)
        rule.setContent { BookingHoursEditorContent(ui, actions) }
        rule.onNodeWithTag("bookingEditor.end.hour.24").assertDoesNotExist()
        ui = grid.copy(endText = "24:00", endMinutes = 24 * 60, midnightFinish = true)
        rule.onNodeWithTag("bookingEditor.end.hour.24").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.start.hour.24").assertDoesNotExist()
        assertEquals(listOf("end:1440"), presses)
    }

    /** The PAYE line of a labour booking whose person is PAYE that day. */
    @Test fun aPayePersonsBookingSaysSo() {
        show(grid.copy(payeNote = "This user is PAYE and is not paid hourly."))
        rule.onNodeWithTag("bookingEditor.payeNote").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("This user is PAYE and is not paid hourly.").assertIsDisplayed()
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
        // A person's line, never a firm's (RULEBOOK §25).
        rule.onNodeWithTag("bookingEditor.payeNote").assertDoesNotExist()
        // The firm is not loaded, or lists nobody: no section, as the iPhone.
        rule.onNodeWithText("Operatives on site").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.save").assertTextEquals("Save").performClick()
        assertEquals(listOf("save"), presses)
    }

    private val steeles = OnSite("Acme Sparks", listOf(
        OnSitePerson("c1", "Sam Steele", "sam.steele@acmesparks.test", picked = true),
        OnSitePerson("c2", "Ann Steele", null, picked = false),
    ))

    /** "Operatives on site" under every phone condition: whole words, usable rows, ticks spoken as on or off. */
    @Test fun theFirmsPeopleAreTickedAndTapped() {
        rule.showUnderEachCondition(content = { BookingHoursEditorContent(firm.copy(onSite = steeles), actions) }) { condition ->
            presses.clear()
            rule.onNodeWithText("Operatives on site").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Select who from Acme Sparks is booked. Leave none selected for firm-wide attendance.").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("subcontractorBookingEdit.row.c1.bookedOperativesSection").performScrollTo().assertUsable().assertIsOn().performClick()
            rule.onNodeWithTag("subcontractorBookingEdit.row.c2.bookedOperativesSection").performScrollTo().assertUsable().assertIsOff().performClick()
            // The email is one line at most, as on the iPhone, so at large text it may end in "…".
            rule.assertTextsNotCut("subcontractorBookingEdit.bookedOperativesSection", except = hasText("sam.steele@acmesparks.test"))
            assertEquals("$condition", listOf("person:c1", "person:c2"), presses)
        }
    }

    /** Known issue #492 (6): the people stay in sight while the hours scroll, and a long list leaves room for the hours. */
    @Test fun theFirmsPeopleStayAboveTheHours() {
        var ui by mutableStateOf(firm.copy(onSite = steeles))
        rule.setContent { OnPhone(1f, dark = false, size = SmallPhoneSize) { BookingHoursEditorContent(ui, actions) } }
        val person = "subcontractorBookingEdit.row.c1.bookedOperativesSection"
        fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
        val before = top(person)
        assertTrue("above the header", before < top("bookingEditor.title"))
        rule.onNodeWithTag("bookingEditor.timeline").performScrollTo().assertIsDisplayed()
        assertEquals(before, top(person), 0.5f)
        rule.onNodeWithTag(person).assertIsDisplayed()
        ui = firm.copy(onSite = OnSite("Acme Sparks", (1..30).map { OnSitePerson("p$it", "Person $it", null, picked = false) }))
        rule.onNodeWithTag("subcontractorBookingEdit.row.p30.bookedOperativesSection").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.timeline").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.save").assertIsDisplayed()
    }

    @Test fun offlineTheTrashIsGreyedOutWithTheRulebooksMessage() {
        show(firm.copy(deleteDisabledReason = "Connect to the internet to change this"))
        rule.onNodeWithTag("bookingEditor.delete").assertIsNotEnabled()
        rule.onNodeWithTag("bookingEditor.deleteDisabled").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
        assertEquals(emptyList<String>(), presses)
    }
}
