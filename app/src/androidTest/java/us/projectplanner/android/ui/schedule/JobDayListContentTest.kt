package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.QueuedBookingChange
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.booking.PendingChangeUi
import us.projectplanner.android.ui.showUnderEachCondition

/** The job page's day list under the grid (A29; iOS `ProjectDetailView.schedulingDayCard`). */
@RunWith(AndroidJUnit4::class)
class JobDayListContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")

    private val manager = JobDayRowUi("managerSiteBookings/m1", "mia", "Mia Manager", BookingCollection.MANAGER_SCHEDULE, "08:00–16:30", "8h", overtime = false, pending = false, opens = false)
    private val labour = JobDayRowUi("bookings/l1", "ollie", "Ollie Op", BookingCollection.LABOUR, "07:30–18:00", "11h (8h + 2h × 1.5)", overtime = true, pending = true, opens = true)
    private val firm = JobDayRowUi("subcontractorBookings/s1", "sub:f1", "Steele Roofing", BookingCollection.SUBCONTRACTOR, "07:30–16:00", null, overtime = false, pending = false, opens = false)

    private fun ui(pendingLabel: String? = "Pending sync") = JobSchedulingUi.Ready(
        jobNumber = "C1", siteName = "One", smallWorks = false, todayKey = "2026-12-08", weekStartKey = "2026-12-07", dayKeys = week,
        people = emptyList(), subcontractors = emptyList(),
        legend = listOf("Standard"),
        offline = false,
        days = week.map { d -> if (d == "2026-12-08") JobDayUi(d, true, "Tue · 8 Dec · Today", "3 booked", "+2h OT (x1.5)", listOf(manager, labour, firm))
            else JobDayUi(d, false, d, "No bookings", null, emptyList()) },
        pendingLabel = pendingLabel,
    )

    private val today = "jobgrid.dayList.2026-12-08"

    private fun scrollTo(tag: String) = rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag(tag))

    @Test fun todayIsOpenWithItsBookingsInOrder() {
        rule.setContent { JobSchedulingContent(ui(), onClose = {}, onShift = {}) }
        scrollTo("jobgrid.dayList")
        scrollTo("$today.row.managerSiteBookings/m1")
        rule.onNodeWithText("Tue · 8 Dec · Today").assertIsDisplayed()
        rule.onNodeWithText("Mia Manager").assertIsDisplayed()
        scrollTo("$today.row.bookings/l1")
        rule.onNodeWithText("11h (8h + 2h × 1.5)").assertIsDisplayed()
        rule.onNodeWithText("07:30–18:00").assertIsDisplayed()
        scrollTo("$today.row.subcontractorBookings/s1")
        rule.onNodeWithText("Steele Roofing").assertIsDisplayed()
    }

    @Test fun aPendingRowShowsTheRulebooksWords() {
        rule.setContent { JobSchedulingContent(ui(), onClose = {}, onShift = {}) }
        // The mark is inside the row's clickable (the row opens Edit booking), which merges it: its tag is only in the
        // unmerged tree, so scroll to the row.
        scrollTo("$today.row.bookings/l1")
        rule.onNodeWithTag("$today.row.bookings/l1.pendingSync", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Pending sync").assertIsDisplayed()
    }

    /** Known issue #53: under the mark, what the queued change will do; the row's own times stay the last synced ones. */
    @Test fun aPendingRowSaysWhatItChangesTo() {
        val changed = labour.copy(change = PendingChangeUi(QueuedBookingChange.Kind.EDIT, "Tue 8 Dec · C1 One · 07:00–15:00"))
        val ui = ui().let { u -> u.copy(days = u.days.map { d -> d.copy(rows = d.rows.map { if (it.key == labour.key) changed else it }) }) }
        rule.showUnderEachCondition(content = { JobSchedulingContent(ui, onClose = {}, onShift = {}) }) { condition ->
            scrollTo("$today.row.bookings/l1")
            val words = rule.onNodeWithTag("$today.row.bookings/l1.pendingSync.change", useUnmergedTree = true)
            words.assertTextEquals("Changes to: Tue 8 Dec · C1 One · 07:00–15:00").assertTextNotCut()
            if (condition.dark) words.assertStandsOutInDark()
            rule.onNodeWithText("07:30–18:00", useUnmergedTree = true).assertExists()
        }
    }

    @Test fun noRulebookWordsMeansNoMark() {
        rule.setContent { JobSchedulingContent(ui(pendingLabel = null), onClose = {}, onShift = {}) }
        scrollTo("$today.row.bookings/l1")
        rule.onNodeWithTag("$today.row.bookings/l1.pendingSync").assertDoesNotExist()
    }

    @Test fun anEditableRowOpensItsBookingAndOthersDoNothing() {
        val taps = mutableListOf<Triple<String, String, String>>()
        rule.setContent { JobSchedulingContent(ui(), onClose = {}, onShift = {}, onDayRow = { r, d, k -> taps += Triple(r, d, k) }) }
        scrollTo("$today.row.bookings/l1")
        rule.onNodeWithTag("$today.row.bookings/l1").performClick()
        scrollTo("$today.row.managerSiteBookings/m1")
        rule.onNodeWithTag("$today.row.managerSiteBookings/m1").performClick()
        assertEquals(listOf(Triple("ollie", "2026-12-08", "bookings/l1")), taps)
    }

    @Test fun aReloadKeepsTheOpenDays() {
        var shown by mutableStateOf<JobSchedulingUi>(ui())
        rule.setContent { JobSchedulingContent(shown, onClose = {}, onShift = {}) }
        scrollTo("$today.header")
        rule.onNodeWithTag("$today.header").performClick()
        rule.onNodeWithTag("$today.row.bookings/l1").assertDoesNotExist()
        // The same week passes through Loading (a reload): today stays closed.
        rule.runOnIdle { shown = JobSchedulingUi.Loading }
        rule.waitForIdle()
        rule.runOnIdle { shown = ui() }
        scrollTo("$today.header")
        rule.onNodeWithTag("$today.row.bookings/l1").assertDoesNotExist()
    }

    @Test fun aClosedDayOpensAndTodayCloses() {
        rule.setContent { JobSchedulingContent(ui(), onClose = {}, onShift = {}) }
        scrollTo("jobgrid.dayList.2026-12-09.header")
        // The count is inside the header's clickable, which merges it: its tag is only in the unmerged tree.
        rule.onNodeWithTag("jobgrid.dayList.2026-12-09.count", useUnmergedTree = true).assertIsDisplayed()
        scrollTo("$today.header")
        rule.onNodeWithTag("$today.header").performClick()
        rule.onNodeWithTag("$today.row.bookings/l1").assertDoesNotExist()
        rule.onNodeWithTag("$today.header").performClick()
        scrollTo("$today.row.bookings/l1")
        rule.onNodeWithTag("$today.row.bookings/l1").assertIsDisplayed()
    }
}
