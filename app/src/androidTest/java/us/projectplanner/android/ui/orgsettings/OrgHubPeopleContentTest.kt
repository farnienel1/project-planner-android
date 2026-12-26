package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.HoursGlance
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrganisationHubPeople
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.OwnerLine
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** The hub's owner line and "Since" (parity A70), and Working hours' two pictures of the draft (A72). */
@RunWith(AndroidJUnit4::class)
class OrgHubPeopleContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = OrganisationSettings(
        name = "Acme Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Acme Build", "ACM", "United Kingdom", null, emptyList()),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", "8", "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "", "", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office", "Yard"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", listOf("1st – 15th"), listOf(1 to 15), "Monday", "Sunday", "specific_dates", listOf("20th"), "Friday", "Off", "", null, ""),
    )
    private val people = OrganisationHubPeople(AccountLoad.Ready(OwnerLine("Ann Boss", isYou = true)), "2026-10-04")
    private val page = "organisationSettingsHub.page"

    @androidx.compose.runtime.Composable
    private fun Hub(people: OrganisationHubPeople) = OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { _, _ -> }, people = people)

    @Test fun theHubNamesTheOwnerAndSince() {
        rule.setContent { Hub(people) }
        rule.onNodeWithTag("organisationSettingsHub.ownerName", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("Ann Boss · you")
        rule.onNodeWithTag("organisationSettingsHub.since").assertTextEquals("Since Oct '26")
        rule.onNodeWithTag(page).performScrollToNode(hasTestTag("organisationSettingsHub.calendarBadgeClock"))
        rule.onNodeWithText("2 location options in My Schedule", useUnmergedTree = true).assertExists()
    }

    @Test fun whileThePeopleLoadNothingIsClaimed() {
        rule.setContent { Hub(OrganisationHubPeople()) }
        rule.onAllNodesWithTag("organisationSettingsHub.owner").assertCountEquals(0)
        rule.onNodeWithTag(page).performScrollToNode(hasTestTag("organisationSettingsHub.person3Fill"))
        rule.onAllNodesWithTag("organisationSettingsHub.since").assertCountEquals(0)
    }

    private val countsRow = "organisationSettingsHub.person3Fill"

    /** Under "Roles & permissions": the rulebook's words; nothing while the roster loads, and said when the rules don't answer. */
    @Test fun theRolesRowCountsThePeople() {
        var counts by mutableStateOf<AccountLoad<String>>(AccountLoad.Loading)
        rule.setContent { Hub(people.copy(roleCounts = counts)) }
        rule.onNodeWithTag(page).performScrollToNode(hasTestTag(countsRow))
        rule.onNodeWithTag(countsRow).assertTextEquals("Roles & permissions")
        counts = AccountLoad.Ready("1 admin · 3 managers · 12 ops")
        rule.onNodeWithTag(countsRow).assertTextEquals("Roles & permissions", "1 admin · 3 managers · 12 ops")
        counts = AccountLoad.RulesUnavailable
        rule.onNodeWithTag(countsRow).assertTextEquals("Roles & permissions", "Couldn't load the rules — try again")
    }

    @Test fun theRoleCountsAreWholeAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val text = "12 admins · 134 managers · 1208 ops"
        rule.showUnderEachCondition(content = { Hub(people.copy(roleCounts = AccountLoad.Ready(text))) }) { condition ->
            rule.onNodeWithTag(page).performScrollToNode(hasTestTag(countsRow))
            val line = rule.onNodeWithText(text, useUnmergedTree = true)
            line.performScrollTo().assertIsDisplayed().assertTextNotCut()
            if (condition.dark) line.assertStandsOutInDark()
        }
    }

    /** The second name has a surname wider than the line at the largest text: drawn smaller, never split mid-word (#471 (6)). */
    @Test fun theOwnerLineIsWholeAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var name by mutableStateOf("Alexandra Papadopoulos Montgomery")
        rule.showUnderEachCondition(content = { Hub(people.copy(owner = AccountLoad.Ready(OwnerLine(name, isYou = true)))) }) { _ ->
            for (owner in listOf("Alexandra Papadopoulos Montgomery", "Alexandra Featherstonehaugh-Cholmondeley")) {
                name = owner
                rule.waitForIdle()
                rule.textOf("organisationSettingsHub.ownerName").assertTextNotCut()
                rule.textOf("organisationSettingsHub.since").assertTextNotCut()
            }
        }
    }

    private val policy = Json.parseToJsonElement(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,
        "saturday":{"allHoursAtMultiplierMode":false,"definedWindowStart":"07:30","definedWindowEnd":"13:00","outsideWindowMultiplier":2,"breakPaid":false},"sunday":{"sameAsSaturday":true}}""",
    ).jsonObject

    @Test fun theWeekAndTheDayFollowTheDraftUnderEachCondition() {
        val lines = mapOf(
            "hours.timeline.day" to "Standard day 07:30–16:00",
            "hours.timeline.break" to "Unpaid break 30 min (12:00–12:30)",
            "hours.timeline.overtime" to "Overtime ×1.5",
            "hours.glance.weekday" to "07:30–16:00 · 8h paid · OT 1.5x",
            "hours.glance.saturday" to "07:30–13:00 · 8h flat · 2x · unpaid lunch",
            "hours.glance.sunday" to "Same as Saturday",
        )
        rule.showUnderEachCondition(content = {
            Surface(color = PPInk.Page) { LazyColumn(Modifier.testTag("list")) { workingHoursPictures(policy, HoursGlance("8", "8", "8"), "hours") } }
        }) { condition ->
            for ((tag, text) in lines) {
                rule.onNodeWithTag("list").performScrollToNode(hasTestTag(tag.substringBeforeLast('.')))
                rule.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo()
                rule.textOf(tag).assertTextEquals(text)
                rule.textOf(tag).assertTextNotCut()
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }

    @Test fun aHalfTypedTimeAsksForAWholeOne() {
        val half = JsonObject(policy + ("standardDayStart" to JsonPrimitive("7")))
        rule.setContent { LazyColumn { workingHoursPictures(half, HoursGlance("8", "8", "8"), "hours") } }
        rule.onNodeWithTag("hours.timeline.invalid", useUnmergedTree = true).assertTextEquals("Enter valid 24h times to see the day.")
        rule.textOf("hours.glance.weekday").assertTextEquals("7–16:00 · — paid · OT 1.5x")
    }
}
