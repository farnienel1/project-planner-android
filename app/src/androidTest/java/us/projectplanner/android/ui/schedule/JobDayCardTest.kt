package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.SmallPhoneLargeFont

/**
 * One day card of the job page's day list (iOS `ProjectDetailView.schedulingDayCard`) on its own. `JobDayListContentTest`
 * covers the list inside the job page; this covers the card's header for TalkBack, each kind of row, and large text.
 */
@RunWith(AndroidJUnit4::class)
class JobDayCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val manager = JobDayRowUi("managerSiteBookings/m1", "mia", "Mia Manager", BookingCollection.MANAGER_SCHEDULE, "08:00–16:30", "8h", overtime = false, pending = false, opens = false)
    private val labour = JobDayRowUi("bookings/l1", "ollie", "Ollie Op", BookingCollection.LABOUR, "07:30–18:00", "11h (8h + 2h × 1.5)", overtime = true, pending = true, opens = true)
    private val firm = JobDayRowUi("subcontractorBookings/s1", "sub:f1", "Steele Roofing", BookingCollection.SUBCONTRACTOR, "07:30–16:00", null, overtime = false, pending = false, opens = false)

    private val tag = "jobgrid.dayList.2026-12-08"
    private val toggles = mutableListOf<Boolean>()
    private val rows = mutableListOf<String>()

    private fun show(day: JobDayUi, startOpen: Boolean = true, pendingLabel: String? = "Pending sync", largeFont: Boolean = false) = rule.setContent {
        val card = @Composable {
            var open by remember { mutableStateOf(startOpen) }
            Column {
                JobDayCard(day, open, pendingLabel, onToggle = { toggles += !open; open = !open }, onRow = { rows += it.key })
            }
        }
        if (largeFont) SmallPhoneLargeFont(card) else card()
    }

    private fun today(vararg r: JobDayRowUi) = JobDayUi("2026-12-08", true, "Tue · 8 Dec · Today", "${r.size} booked", "+2h OT (x1.5)", r.toList())

    private fun clickLabel(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().config[SemanticsActions.OnClick].label

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.first()
    }

    /**
     * True when some of the text can't be seen: a line ends in "…", a line is wider than the text's box, or the lines
     * are taller than it. (Not `hasVisualOverflow`: a one-line text that may ellipsise lays out its paragraph at the
     * full width it was offered, so that reads as overflowing even when every letter shows. For the same reason a
     * right-aligned line is measured by its own width, not by where it ends in that wider paragraph.)
     */
    private fun overflows(node: SemanticsNodeInteraction): Boolean = layout(node).let { l ->
        l.didOverflowHeight || (0 until l.lineCount).any { l.isLineEllipsized(it) || l.getLineRight(it) - l.getLineLeft(it) > l.size.width + 0.5f }
    }

    /** What the text's layout came to, for a failure message. */
    private fun describe(node: SemanticsNodeInteraction): String = layout(node).let {
        "bounds ${node.getUnclippedBoundsInRoot()}, size ${it.size}, paragraph ${it.multiParagraph.width} × ${it.multiParagraph.height}, " +
            "lines ${it.lineCount}, ellipsised ${it.isLineEllipsized(0)}, overflow width ${it.didOverflowWidth} height ${it.didOverflowHeight}, " +
            "constraints ${it.layoutInput.constraints}, font scale ${it.layoutInput.density.fontScale}"
    }

    @Test fun anOpenDayShowsEachRowWithItsKindTimesAndHours() {
        show(today(manager, labour, firm))
        rule.onNodeWithText("Tue · 8 Dec · Today", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Mia Manager", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Manager schedule", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("08:00–16:30", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Labour", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("$tag.row.bookings/l1.hours", useUnmergedTree = true).assertIsDisplayed()
        // The labour row has a change still on this phone: the chip shows the rulebook's words.
        rule.onNodeWithTag("$tag.row.bookings/l1.pendingSync", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Pending sync", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("$tag.row.managerSiteBookings/m1.pendingSync", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Sub contractor", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("07:30–16:00", useUnmergedTree = true).assertIsDisplayed()
        // A firm's row has its times and no hours chip.
        rule.onNodeWithTag("$tag.row.subcontractorBookings/s1.hours", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("$tag.count", useUnmergedTree = true).assertTextEquals("3 booked")
        rule.onNodeWithTag("$tag.overtime", useUnmergedTree = true).assertTextEquals("+2h OT (x1.5)")
    }

    @Test fun bookingsMadeTogetherStandUnderTheirHeader() {
        val first = labour.copy(key = "bookings/l2", name = "Bob Builder", groupHeader = "Group booking · 2 people")
        show(today(first, labour))
        val header = rule.onNodeWithTag("$tag.group.bookings/l2", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Group booking · 2 people", useUnmergedTree = true).assertIsDisplayed()
        // Only the group's first row has it, above that row; it is not a button (iOS's "Edit group" is not built).
        rule.onNodeWithTag("$tag.group.bookings/l1", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(header.getUnclippedBoundsInRoot().bottom <= rule.onNodeWithTag("$tag.row.bookings/l2").getUnclippedBoundsInRoot().top)
        header.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        rule.onNodeWithTag("$tag.row.bookings/l1").performClick()
        assertEquals(listOf("bookings/l1"), rows)
    }

    /** The widest words a row can have still leave the name room beside them, and nothing is cut off. */
    @Test fun theLongestTimesAndHoursLeaveTheNameRoom() {
        show(today(labour.copy(times = "07:30–18:00 · no break")))
        val name = rule.onNodeWithText("Ollie Op", useUnmergedTree = true).assertIsDisplayed()
        assertFalse("The name is cut off: ${describe(name)}", overflows(name))
        val hours = rule.onNodeWithTag("$tag.row.bookings/l1.hours", useUnmergedTree = true).assertIsDisplayed()
        assertFalse("The hours are cut off: ${describe(hours)}", overflows(hours))
    }

    @Test fun aFirmsBookingShowsThePeopleItNamesUnderTheFirm() {
        show(today(firm.copy(people = listOf("Sam Steele", "Ann Steele"))))
        val name = rule.onNodeWithText("Steele Roofing", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        val sam = rule.onNodeWithText("Sam Steele", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        val ann = rule.onNodeWithText("Ann Steele", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$name $sam $ann", name.bottom <= sam.top && sam.bottom <= ann.top)
    }

    @Test fun theHeaderIsAButtonThatSaysWhetherItShowsOrHidesTheBookings() {
        show(today(labour))
        val header = rule.onNodeWithTag("$tag.header").assert(hasRole(Role.Button))
        assertEquals("Hide the day's bookings", clickLabel(header))
        header.performClick()
        assertEquals(listOf(false), toggles)
        rule.onNodeWithTag("$tag.row.bookings/l1").assertDoesNotExist()
        assertEquals("Show the day's bookings", clickLabel(rule.onNodeWithTag("$tag.header")))
        rule.onNodeWithTag("$tag.header").performClick()
        rule.onNodeWithTag("$tag.row.bookings/l1").assertIsDisplayed()
    }

    @Test fun aDayWithNoBookingsSaysSo() {
        show(JobDayUi("2026-12-09", false, "Wed · 9 Dec", "No bookings", null, emptyList()), startOpen = false)
        rule.onNodeWithText("Wed · 9 Dec", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.dayList.2026-12-09.count", useUnmergedTree = true).assertTextEquals("No bookings")
        rule.onNodeWithTag("jobgrid.dayList.2026-12-09.overtime", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun onlyARowThatOpensIsAButtonAndItOpensItsBooking() {
        show(today(manager, labour))
        rule.onNodeWithTag("$tag.row.bookings/l1").assert(hasRole(Role.Button)).performClick()
        rule.onNodeWithTag("$tag.row.managerSiteBookings/m1").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        assertEquals(listOf("bookings/l1"), rows)
    }

    @Test fun aPendingRowShowsTheChipOnlyWithTheRulebooksWords() {
        show(today(labour), pendingLabel = null)
        rule.onNodeWithTag("$tag.row.bookings/l1.pendingSync", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun atTwiceTheFontSizeARowsNameAndHoursAreNotCutOffAndItStillOpens() {
        show(today(labour), largeFont = true)
        val name = rule.onNodeWithText("Ollie Op", useUnmergedTree = true).assertIsDisplayed()
        val hours = rule.onNodeWithTag("$tag.row.bookings/l1.hours", useUnmergedTree = true).assertIsDisplayed()
        assertFalse("The name is cut off: ${describe(name)}", overflows(name))
        assertFalse("The hours are cut off: ${describe(hours)}", overflows(hours))
        val title = rule.onNodeWithText("Tue · 8 Dec · Today", useUnmergedTree = true).assertIsDisplayed()
        assertFalse("The day is cut off: ${describe(title)}", overflows(title))
        val overtime = rule.onNodeWithTag("$tag.overtime", useUnmergedTree = true).assertIsDisplayed()
        assertFalse("The overtime is cut off: ${describe(overtime)}", overflows(overtime))
        val n = name.getUnclippedBoundsInRoot()
        val h = hours.getUnclippedBoundsInRoot()
        assertTrue("The name ($n) and the hours ($h) overlap", n.right <= h.left || n.bottom <= h.top)
        rule.onNodeWithTag("$tag.header").assertIsDisplayed()
        rule.onNodeWithTag("$tag.row.bookings/l1").assertIsDisplayed().performClick()
        assertEquals(listOf("bookings/l1"), rows)
    }
}
