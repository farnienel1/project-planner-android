package us.projectplanner.android.ui.jobactive

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import us.projectplanner.android.data.JobActiveUsersPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.rulebook.JobActiveUser
import us.projectplanner.android.rulebook.JobActiveUserDay
import us.projectplanner.android.rulebook.JobActiveUsers
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

/** A job's Active users and one person's days, as the owner taps them (iOS `ProjectActiveOperativesView`). */
@RunWith(AndroidJUnit4::class)
class JobActiveUsersContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun user(id: String, kind: String, name: String, subtitle: String, initials: String, days: List<JobActiveUserDay>, hours: String) = JobActiveUser(
        id, kind, name, subtitle, initials, bookingCount = days.size, days = days.map { it.dayKey }.distinct().size, hoursText = hours,
        firstDayKey = days.last().dayKey, lastDayKey = days.first().dayKey, dayRows = days,
    )

    // The rulebook's answer for three bookings, a manager, a firm and an unknown id (node, 1.161.0).
    private val al = user(
        "op-op-al", "operative", "Al Op", "Operative", "AO",
        listOf(JobActiveUserDay("b2", "2026-12-08", "14", "07:30–20:00"), JobActiveUserDay("b1", "2026-06-01", "8", "FULL DAY")), "22",
    )
    private val jo = user("staff-u-jo", "staff", "Jo Hall", "Manager / staff", "JH", listOf(JobActiveUserDay("m1", "2026-12-07", "8", "FULL DAY")), "8")
    private val firm = user("sub-f-1", "subcontractor", "Steele Roofing", "Roofer", "SR", listOf(JobActiveUserDay("s1", "2026-12-08", "4", "AM")), "4")
    private val unknown = user("op-6a9632ba-1111", "operative", "Unknown person · 6A9632BA", "Not linked to a person", "UP", listOf(JobActiveUserDay("b3", "2026-12-09", "4", "AM")), "4")
    private val page = JobActiveUsersPage(
        SiteJob("JOB-1", "projects", "P-104", "High Street"), found = true, allowed = true,
        users = JobActiveUsers(listOf(al, jo, firm, unknown)), complete = true,
    )
    private val nobody = page.copy(users = JobActiveUsers(emptyList()))

    private val opened = mutableListOf<String>()

    private fun show(page: JobActiveUsersPage, offline: Boolean = false) =
        rule.setContent { JobActiveUsersContent(PageState.Ready(page, offline), onBack = {}, onOpen = { opened += it }) }

    @Test fun everyoneBookedOnTheJobWithTheirDaysAndHours() {
        show(page)
        rule.onNodeWithTag("projectActiveOperatives.title").assertTextEquals("Active users")
        rule.onNodeWithText("P-104").assertIsDisplayed()
        rule.onNodeWithTag("projectActiveOperatives.heading").assertTextEquals("High Street")
        rule.onNodeWithTag("projectActiveOperatives.headingNote").assertTextEquals("4 users previously booked on this job")
        rule.onNodeWithText("Al Op").assertIsDisplayed()
        rule.onNodeWithText("2 days · 22h").assertIsDisplayed()
        rule.onNodeWithText("1 Jun 2026 – 8 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("Manager / staff").assertIsDisplayed()
        rule.onNodeWithText("1 day · 8h").assertIsDisplayed()
        // The rulebook's row for an id nobody goes by is in the same list.
        rule.onNodeWithTag("projectActiveOperatives.page").performScrollToNode(hasTestTag("projectActiveOperatives.row.op-6a9632ba-1111"))
        rule.onNodeWithText("Unknown person · 6A9632BA").assertIsDisplayed()
        rule.onNodeWithTag("projectActiveOperatives.page").performScrollToNode(hasTestTag("projectActiveOperatives.row.op-op-al"))
        rule.onNodeWithTag("projectActiveOperatives.row.op-op-al").performClick()
        assertEquals(listOf("op-op-al"), opened)
    }

    @Test fun onePersonIsSingular() {
        show(page.copy(users = JobActiveUsers(listOf(jo))))
        rule.onNodeWithTag("projectActiveOperatives.headingNote").assertTextEquals("1 user previously booked on this job")
    }

    @Test fun nobodyBooked() {
        show(nobody)
        rule.onNodeWithText("No booking history").assertIsDisplayed()
        rule.onNodeWithText("Operatives, staff and subcontractors booked onto High Street will appear here.").assertIsDisplayed()
        rule.onNodeWithTag("projectActiveOperatives.headingNote").assertTextEquals("0 users previously booked on this job")
    }

    @Test fun offlineNothingIsNeverNobodyBooked() {
        show(nobody.copy(complete = false), offline = true)
        rule.onNodeWithTag("projectActiveOperatives.notLoaded").assertIsDisplayed()
        rule.onNodeWithTag("projectActiveOperatives.lastUpdated").assertIsDisplayed()
        rule.onNodeWithText("No booking history").assertDoesNotExist()
        rule.onNodeWithTag("projectActiveOperatives.headingNote").assertDoesNotExist()
    }

    @Test fun offlineThePeopleKnownShowWithoutACount() {
        show(page.copy(complete = false), offline = true)
        rule.onNodeWithText("Al Op").assertIsDisplayed()
        rule.onNodeWithTag("projectActiveOperatives.headingNote").assertDoesNotExist()
    }

    @Test fun notAllowedShowsWhoItIsForAndNoList() {
        show(page.copy(allowed = false, users = null))
        rule.onNodeWithTag("projectActiveOperatives.unavailable").assertTextEquals("This list is for admins, and for managers assigned to this job.")
        rule.onNodeWithTag("projectActiveOperatives.headingNote").assertDoesNotExist()
    }

    @Test fun aJobThatIsNotThereSaysSo() {
        show(page.copy(found = false, allowed = false, users = null))
        rule.onNodeWithTag("projectActiveOperatives.unavailable").assertTextEquals("This job is not available.")
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { JobActiveUsersContent(PageState.RulesUnavailable, onBack = {}) }
        rule.onNodeWithTag("projectActiveOperatives.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("No booking history").assertDoesNotExist()
    }

    @Test fun onePersonsDaysNewestFirst() {
        rule.setContent { JobActiveUserContent(PageState.Ready(page), "op-op-al", onBack = {}) }
        rule.onNodeWithTag("projectActiveOperative.title").assertTextEquals("Al Op")
        rule.onNodeWithText("Total hours").assertIsDisplayed()
        rule.onNodeWithText("22h").assertIsDisplayed()
        rule.onNodeWithText("Days booked").assertIsDisplayed()
        rule.onNodeWithText("P-104 · High Street").assertIsDisplayed()
        rule.onNodeWithText("Day by day").assertIsDisplayed()
        rule.onNodeWithTag("projectActiveOperative.page").performScrollToNode(hasTestTag("projectActiveOperative.day.b2"))
        rule.onNodeWithText("Tuesday, 8 December 2026").assertIsDisplayed()
        rule.onNodeWithText("07:30–20:00").assertIsDisplayed()
        rule.onNodeWithText("14h").assertIsDisplayed()
        rule.onNodeWithTag("projectActiveOperative.page").performScrollToNode(hasTestTag("projectActiveOperative.day.b1"))
        rule.onNodeWithText("Monday, 1 June 2026").assertIsDisplayed()
    }

    /** One booking id may stand in both booking collections: both days are listed, and the page stays open. */
    @Test fun oneBookingIdInBothCollectionsIsTwoDays() {
        val twice = user(
            "op-op-al", "operative", "Al Op", "Operative", "AO",
            listOf(JobActiveUserDay("b1", "2026-12-08", "4", "AM"), JobActiveUserDay("b1", "2026-06-01", "8", "FULL DAY")), "12",
        )
        rule.setContent { JobActiveUserContent(PageState.Ready(page.copy(users = JobActiveUsers(listOf(twice)))), "op-op-al", onBack = {}) }
        for (day in listOf("Tuesday, 8 December 2026", "Monday, 1 June 2026")) {
            rule.onNodeWithTag("projectActiveOperative.page").performScrollToNode(hasText(day))
            rule.onNodeWithText(day).assertIsDisplayed()
        }
    }

    @Test fun someoneNoLongerBookedSaysSo() {
        rule.setContent { JobActiveUserContent(PageState.Ready(page), "op-gone", onBack = {}) }
        rule.onNodeWithTag("projectActiveOperative.empty").assertTextEquals("No bookings recorded.")
    }

    @Test fun someoneNotLoadedYetIsNotNobody() {
        rule.setContent { JobActiveUserContent(PageState.Ready(nobody.copy(complete = false), offline = true), "op-op-al", onBack = {}) }
        rule.onNodeWithTag("projectActiveOperative.empty").assertTextEquals("The bookings for this job haven't loaded yet. They appear when you're back online.")
    }

    @Test fun theListUnderPhoneConditions() {
        rule.showUnderEachCondition(content = { JobActiveUsersContent(PageState.Ready(page), onBack = {}) }) { condition ->
            rule.onNodeWithTag("projectActiveOperatives.heading").assertUsable()
            for (id in listOf("op-op-al", "staff-u-jo", "sub-f-1", "op-6a9632ba-1111")) {
                val tag = "projectActiveOperatives.row.$id"
                rule.onNodeWithTag("projectActiveOperatives.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            rule.onNodeWithTag("projectActiveOperatives.page").performScrollToNode(hasTestTag("projectActiveOperatives.row.op-op-al"))
            if (condition.dark) rule.onNodeWithText("Al Op", useUnmergedTree = true).assertStandsOutInDark()
        }
    }

    @Test fun onePersonsDaysUnderPhoneConditions() {
        rule.showUnderEachCondition(content = { JobActiveUserContent(PageState.Ready(page), "op-op-al", onBack = {}) }) { _ ->
            for (tag in listOf("projectActiveOperative.summary", "projectActiveOperative.day.b2", "projectActiveOperative.day.b1")) {
                rule.onNodeWithTag("projectActiveOperative.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }
}
