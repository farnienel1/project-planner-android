package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.HoursGlance
import us.projectplanner.android.data.HoursPreview
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrganisationHubPeople
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.OwnerLine
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.RoleCounts
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WeekendHours
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** The hub's owner line, role counts and "Since" (parity A70), and Working hours' two pictures of the draft (A72). */
@RunWith(AndroidJUnit4::class)
class OrgHubPeopleContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = OrganisationSettings(
        name = "Acme Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Acme Build", "ACM", "United Kingdom", null, emptyList()),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", 8.0, "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "", "", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office", "Yard"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", listOf("1st – 15th"), listOf(1 to 15), "Monday", "Sunday", "specific_dates", listOf("20th"), "Friday", "Off", "", null, ""),
    )
    private val people = OrganisationHubPeople(AccountLoad.Ready(OwnerLine("Ann Boss", isYou = true)), AccountLoad.Ready(RoleCounts(1, 3, 12)), "2026-10-04")
    private val page = "organisationSettingsHub.page"

    @androidx.compose.runtime.Composable
    private fun Hub(people: OrganisationHubPeople) = OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { _, _ -> }, people = people)

    @Test fun theHubNamesTheOwnerAndCountsTheRoles() {
        rule.setContent { Hub(people) }
        rule.onNodeWithTag("organisationSettingsHub.ownerName", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("Ann Boss · you")
        rule.onNodeWithTag("organisationSettingsHub.since").assertTextEquals("Since Oct '26")
        rule.onNodeWithTag(page).performScrollToNode(hasTestTag("organisationSettingsHub.calendarBadgeClock"))
        rule.onNodeWithText("2 location options in My Schedule", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(page).performScrollToNode(hasTestTag("organisationSettingsHub.person3Fill"))
        rule.onNodeWithText("1 admin · 3 managers · 12 ops", useUnmergedTree = true).assertExists()
    }

    @Test fun whileThePeopleLoadNothingIsClaimed() {
        rule.setContent { Hub(OrganisationHubPeople()) }
        rule.onAllNodesWithTag("organisationSettingsHub.owner").assertCountEquals(0)
        rule.onNodeWithTag(page).performScrollToNode(hasTestTag("organisationSettingsHub.person3Fill"))
        rule.onAllNodesWithTag("organisationSettingsHub.since").assertCountEquals(0)
    }

    @Test fun theOwnerLineIsWholeAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val long = people.copy(owner = AccountLoad.Ready(OwnerLine("Alexandra Featherstonehaugh-Cholmondeley", isYou = true)))
        rule.showUnderEachCondition(content = { Hub(long) }) { _ ->
            rule.textOf("organisationSettingsHub.ownerName").assertTextNotCut()
            rule.textOf("organisationSettingsHub.since").assertTextNotCut()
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
            Surface(color = PPInk.Page) { LazyColumn(Modifier.testTag("list")) { workingHoursPictures(policy, HoursGlance(8.0, 8.0, 8.0), "hours") } }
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
        rule.setContent { LazyColumn { workingHoursPictures(half, HoursGlance(8.0, 8.0, 8.0), "hours") } }
        rule.onNodeWithTag("hours.timeline.invalid", useUnmergedTree = true).assertTextEquals("Enter valid 24h times to see the day.")
        rule.textOf("hours.glance.weekday").assertTextEquals("7–16:00 · — paid · OT 1.5x")
    }

    private fun hoursEditor(policy: JsonObject, fields: MutableList<Pair<List<String>, String>>): @androidx.compose.runtime.Composable () -> Unit {
        val base = OrgSettingsEditBase(
            organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()), company = CompanyDraft(), currencyCode = "GBP",
            policy = policy, scheduleOptions = ScheduleOptionsDraft(), cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
        )
        val saturday = WeekendHours("Lunch break on Saturday", "12:00–12:30, 30 min — the same as your weekday lunch.", paid = false, JsonPrimitive(30), "12:00", "12:30", "On a day rate, a booking that covers 07:30–13:00 is paid one full day.")
        val edit = OrgEditState(mayEdit = true, hoursPreview = HoursPreview(null, null, null, null, HoursGlance(8.0, 8.0, 8.0), "The weekday note.", mapOf("saturday" to saturday)))
        return { OrgSettingsEditContent(OrgSection.Hours, settings.copy(edit = base), edit, OrgEditActions(hoursField = { path, value -> fields += path to (value as JsonPrimitive).content }), onBack = {}) }
    }

    private val hoursPage = "orgSettings.hours.page"

    @Test fun aWeekendLunchShowsTheWeekdayOneUntilItHasItsOwnAndIsTyped() {
        val fields = mutableListOf<Pair<List<String>, String>>()
        val content = hoursEditor(policy, fields)
        rule.setContent { content() }
        for ((tag, shown) in listOf("breakMinutes" to "30", "breakStart" to "12:00", "breakEnd" to "12:30")) {
            rule.onNodeWithTag(hoursPage).performScrollToNode(hasTestTag("orgSettings.hours.saturday.$tag"))
            rule.onNodeWithTag("orgSettings.hours.saturday.$tag").performScrollTo().assert(hasText(shown))
        }
        rule.onNodeWithTag("orgSettings.hours.saturday.breakPaid").performScrollTo().assertIsOff().performClick()
        rule.onNodeWithTag("orgSettings.hours.saturday.breakMinutes").performScrollTo().performTextReplacement("45")
        rule.onNodeWithTag("orgSettings.hours.saturday.breakStart").performScrollTo().performTextReplacement("11:30")
        assertEquals(
            listOf(listOf("saturday", "breakPaid") to "true", listOf("saturday", "breakMinutes") to "45", listOf("saturday", "breakWindowStart") to "11:30"),
            fields,
        )
        rule.onNodeWithTag("orgSettings.hours.sunday.breakStart").assertDoesNotExist()
    }

    @Test fun theWeekendLunchAndTheDayRateNotesUnderEachCondition() {
        rule.showUnderEachCondition(content = hoursEditor(policy, mutableListOf())) { condition ->
            for (tag in listOf("dayRateNote", "saturday.breakPaid", "saturday.dayRateNote")) {
                rule.onNodeWithTag(hoursPage).performScrollToNode(hasTestTag("orgSettings.hours.$tag"))
                if (tag == "saturday.breakPaid") rule.onNodeWithTag("orgSettings.hours.$tag").performScrollTo().assertUsable()
                else {
                    rule.textOf("orgSettings.hours.$tag").assertTextNotCut()
                    if (condition.dark) rule.textOf("orgSettings.hours.$tag").assertStandsOutInDark()
                }
            }
        }
    }
}
