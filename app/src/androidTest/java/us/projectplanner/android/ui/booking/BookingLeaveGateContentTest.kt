package us.projectplanner.android.ui.booking

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.LeaveClashRow

/**
 * "Check these days" (known issue #56; iOS `BookingConflictSheet`), driven by a real [BookingLeaveGate] with hand-made
 * rows that stand in for `bookingLeaveConflicts` answers. The heading and labels are the rulebook's words.
 */
@RunWith(AndroidJUnit4::class)
class BookingLeaveGateContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val heading = "Some selected days clash. Tick to confirm, or ✕ to drop that day."
    private val approved = LeaveClashRow("op-1|2026-12-09|annual_leave", "Ollie Op", "Wed 9 Dec", "Annual leave booked", "AM", pending = false)
    private val pending = LeaveClashRow("u-2|2026-12-09|annual_leave", "Mia Manager", "Wed 9 Dec", "Annual leave requested", "FULL DAY", pending = true)

    private var saves = 0

    private fun show(rows: List<LeaveClashRow>): BookingLeaveGate {
        val gate = BookingLeaveGate()
        gate.ask(heading, rows, "Already booked") { saves++ }
        rule.setContent {
            val ui by gate.ui.collectAsState()
            ui?.let { shown ->
                LeaveGateContent(
                    shown,
                    onDecide = { row, decision -> gate.decide(shown.id, row, decision) },
                    onBook = { gate.book(shown.id) },
                    onCancel = { gate.cancel(shown.id) },
                )
            }
        }
        return gate
    }

    @Test fun showsTheRulebooksHeadingAndEachRow() {
        show(listOf(approved, pending))
        rule.onNodeWithText("Check these days").assertExists()
        rule.onNodeWithTag("leaveGate.heading").assertTextEquals(heading)
        rule.onNodeWithText("Already booked").assertExists()
        rule.onNodeWithText("Annual leave").assertExists()
        rule.onNodeWithTag("leaveGate.row.${approved.id}.title").assertTextEquals("Ollie Op · Wed 9 Dec")
        rule.onNodeWithTag("leaveGate.row.${approved.id}.detail").assertTextEquals("Annual leave booked · AM")
        rule.onNodeWithTag("leaveGate.row.${pending.id}.detail").assertTextEquals("Annual leave requested · Full day")
        rule.onNodeWithTag("leaveGate.book").assertIsNotEnabled()
    }

    /** A booking moved to another job: the other booking is an orange row in the rulebook's words, with ✓ and ✕ only. */
    @Test fun anotherBookingIsARowOfItsOwn() {
        val booked = LeaveClashRow("op-1|2026-12-09|double_booking", "Ollie Op", "Wed 9 Dec", "Already booked · 11:00–14:00 · J200 Low Rd", "", pending = false, booked = true)
        val gate = show(listOf(booked, approved))
        rule.onNodeWithTag("leaveGate.row.${booked.id}.detail").assertTextEquals("Already booked · 11:00–14:00 · J200 Low Rd")
        rule.onNodeWithTag("leaveGate.row.${booked.id}.replace").assertDoesNotExist()
        rule.onNodeWithTag("leaveGate.row.${booked.id}.confirm").performClick()
        rule.onNodeWithTag("leaveGate.row.${approved.id}.confirm").performClick()
        rule.onNodeWithTag("leaveGate.book").assertIsEnabled().performClick()
        assertNull(gate.ui.value)
        assertEquals(1, saves)
    }

    @Test fun bookIsEnabledOnlyWhenEveryRowIsAnswered() {
        show(listOf(approved, pending))
        rule.onNodeWithTag("leaveGate.row.${approved.id}.confirm").performClick()
        rule.onNodeWithTag("leaveGate.book").assertIsNotEnabled()
        rule.onNodeWithTag("leaveGate.row.${pending.id}.confirm").performClick()
        rule.onNodeWithTag("leaveGate.book").assertIsEnabled()
        rule.onNodeWithTag("leaveGate.row.${approved.id}.detail").assertTextEquals("Annual leave booked · AM · confirmed")
    }

    @Test fun tickingAndBookingSavesOnce() {
        val gate = show(listOf(approved))
        rule.onNodeWithTag("leaveGate.row.${approved.id}.confirm").performClick()
        rule.onNodeWithTag("leaveGate.row.${approved.id}.confirm").assertIsSelected()
        rule.onNodeWithTag("leaveGate.book").performClick()
        rule.waitForIdle()
        assertEquals(1, saves)
        assertNull(gate.ui.value)
    }

    @Test fun droppingTheDaySavesNothing() {
        val gate = show(listOf(approved))
        rule.onNodeWithTag("leaveGate.row.${approved.id}.drop").performClick()
        rule.onNodeWithTag("leaveGate.row.${approved.id}.detail").assertTextEquals("Annual leave booked · AM · day dropped")
        rule.onNodeWithTag("leaveGate.book").performClick()
        rule.waitForIdle()
        assertEquals(0, saves)
        assertNull(gate.ui.value)
    }

    @Test fun cancelSavesNothing() {
        val gate = show(listOf(approved))
        rule.onNodeWithTag("leaveGate.row.${approved.id}.confirm").performClick()
        rule.onNodeWithTag("leaveGate.cancel").performClick()
        rule.waitForIdle()
        assertEquals(0, saves)
        assertNull(gate.ui.value)
    }

    @Test fun theChoicesAreNamedAndAtLeast48dp() {
        show(listOf(approved))
        rule.onNodeWithContentDescription("Drop Wed 9 Dec for Ollie Op").assertExists()
        rule.onNodeWithContentDescription("Confirm Wed 9 Dec for Ollie Op").assertExists()
        rule.onNodeWithTag("leaveGate.row.${approved.id}.drop").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("leaveGate.row.${approved.id}.confirm").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    /** The question is drawn as every other "Check these days" (iOS's one `BookingConflictSheet`): no Replace on leave. */
    @Test fun leaveRowsNeverOfferReplace() {
        show(listOf(approved, pending))
        rule.onNodeWithTag("leaveGate.row.${approved.id}.replace").assertDoesNotExist()
        rule.onNodeWithTag("leaveGate.row.${pending.id}.replace").assertDoesNotExist()
    }

    @Test fun staysUsableUnderEachCondition() {
        val gate = BookingLeaveGate()
        gate.ask(heading, listOf(approved, pending), "Already booked") {}
        val shown = gate.ui.value!!
        val dropped = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            LeaveGateContent(shown, onDecide = { row, decision -> if (decision == LeaveDecision.DROP) dropped += row }, onBook = {}, onCancel = {})
        }) { condition ->
            rule.onNodeWithTag("leaveGate.row.${approved.id}").assertUsable()
            rule.onNodeWithTag("leaveGate.row.${pending.id}.confirm").assertUsable()
            rule.onNodeWithTag("leaveGate.row.${pending.id}.drop").assertUsable().performClick()
            rule.assertTextsNotCut("leaveGate")
            if (condition.dark) {
                rule.textOf("leaveGate.row.${approved.id}.title").scrollIntoReach().assertStandsOutInDark()
                rule.textOf("leaveGate.row.${pending.id}.detail").scrollIntoReach().assertStandsOutInDark()
            }
        }
        assertEquals(List(PhoneCondition.entries.size) { pending.id }, dropped)
    }
}
