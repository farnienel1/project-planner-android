package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.HoursChoices
import us.projectplanner.android.data.HoursGlance
import us.projectplanner.android.data.HoursPreview
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCountsAs
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WeekendExample
import us.projectplanner.android.data.WeekendHours
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.TYPED_TEXT_NO_ANSWER_MS
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** Working hours & overtime as an admin edits it (parity A72; known issues #742 and #73 (4)). */
@RunWith(AndroidJUnit4::class)
class WorkingHoursPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val policy = Json.parseToJsonElement(
        """{"standardDayStart":"07:45","standardDayEnd":"16:00","breakWindowStart":"12:00","breakWindowEnd":"12:30","unpaidBreakMinutes":30,
            "breakPaid":false,"weekdayOutsideStandardMultiplier":1.5,
            "saturday":{"allHoursAtMultiplierMode":false,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":7,"outsideWindowMultiplier":2,"allHoursMultiplier":2},
            "sunday":{"sameAsSaturday":true}}""",
    ).jsonObject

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

    private fun base(policy: JsonObject) = OrgSettingsEditBase(
        organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()), company = CompanyDraft(), currencyCode = "GBP",
        policy = policy, scheduleOptions = ScheduleOptionsDraft(), cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
    )

    private val preview = HoursPreview(
        error = null, paidDayLine = "07:45–16:00 with a 30-minute lunch is 7.75 paid hours.", saturday = "Saturday summary.", sunday = "Sunday summary.",
        glance = HoursGlance("7.75", "7", "7"), dayRateNote = "The weekday note.",
        weekend = mapOf("saturday" to WeekendHours("Lunch break on Saturday", "The same as your weekday lunch.", paid = false, JsonPrimitive(30), "12:00", "12:30", "The Saturday note.")),
        choices = HoursChoices(listOf("07:00", "07:30", "08:00", "16:00"), listOf("11:30", "11:45", "12:00", "12:30"), listOf(0, 15, 30, 45)),
        offStep = setOf("standardDayStart"),
        countsAs = mapOf("saturday" to WeekendCountsAs("Same as Monday–Friday", "Counts as", sameAsWeekday = false, "7")),
        examples = mapOf("saturday" to WeekendExample("07:30", "13:00", listOf(WeekendExample.Line("Standard hours", "7h", false), WeekendExample.Line("Total", "7h", true)), null)),
    )

    private val fields = mutableListOf<Pair<List<String>, String>>()
    private val asked = mutableListOf<String>()

    private fun page(policy: JsonObject = this.policy, edit: OrgEditState = OrgEditState(hoursPreview = preview), onBack: () -> Unit = {}): @Composable () -> Unit = {
        OrgSettingsEditContent(
            OrgSection.Hours, settings.copy(edit = base(policy)),
            edit.copy(mayEdit = true, gates = mapOf(OrgSettingsSave.Hours to ActionGate.Enabled)),
            OrgEditActions(
                hoursField = { path, value -> fields += path to (value as JsonPrimitive).content },
                sundaySameAsSaturday = { asked += "sunday:$it" },
                weekendSameAsWeekday = { day, on -> asked += "same:$day:$on" },
                weekendCountsAsStep = { day, up -> asked += "step:$day:$up" },
                openSchedule = { asked += "openSchedule" },
                scheduleHours = { asked += "schedule" },
                discard = { asked += "discard" },
            ),
            onBack = onBack,
        )
    }

    private val list = "orgSettings.hours.page"
    private fun tag(name: String) = "orgSettings.hours.$name"

    private fun reach(name: String) = rule.run {
        onNodeWithTag(list).performScrollToNode(hasTestTag(tag(name)))
        onNodeWithTag(tag(name)).performScrollTo()
    }

    /** #742: as the iPhone, the page goes back once the hours are saved or scheduled; an earlier visit's save never closes it. */
    @Test fun savedHoursGoBackToThePageBefore() {
        var edit by mutableStateOf(OrgEditState(hoursPreview = preview, hoursSaves = 1))
        var backs = 0
        rule.setContent { page(edit = edit, onBack = { backs++ })() }
        rule.waitForIdle()
        assertEquals("opened again after an earlier save", 0, backs)
        rule.runOnIdle { edit = edit.copy(hoursSaves = 2) }
        rule.waitForIdle()
        assertEquals(1, backs)
    }

    /** #742: times and lengths are picked from the list, not typed; one off the step stays as "(saved)" and heads its list. */
    @Test fun timesAndTheLunchLengthArePicked() {
        val content = page()
        rule.setContentWithoutKeyboard { content() }
        reach("dayStarts").assert(hasText("07:45 (saved)", substring = true)).performClick()
        rule.onNodeWithTag(tag("dayStarts.saved")).assertIsDisplayed()
        rule.onNodeWithTag(tag("dayStarts.08:00")).performScrollTo().performClick()
        reach("breakMinutes").assert(hasText("30 min", substring = true)).performClick()
        rule.onNodeWithTag(tag("breakMinutes.45")).performScrollTo().performClick()
        reach("breakPaid.1").performClick()
        reach("overtime").performTextReplacement("1.75")
        assertEquals(
            listOf(
                listOf("standardDayStart") to "08:00", listOf("unpaidBreakMinutes") to "45", listOf("breakPaid") to "true",
                listOf("weekdayOutsideStandardMultiplier") to "1.75",
            ),
            fields,
        )
    }

    /** TalkBack says the rate after the box's label, as it stands while it is typed. */
    @Test fun aRateIsSaidWithItsLabel() {
        val content = page()
        rule.setContentWithoutKeyboard { content() }
        reach("overtime").assertContentDescriptionEquals("Overtime multiplier, 1.5").performTextReplacement("1.75")
        reach("overtime").assertContentDescriptionEquals("Overtime multiplier, 1.75")
    }

    /** Typed back to 1.5 while a colleague saved 2: the box stays for the next key, and shows the 2 once it is left. Fails without the fix. */
    @Test fun aRateTypedBackTakesNoColleaguesRateWhileItIsTypedIn() {
        val field = "weekdayOutsideStandardMultiplier"
        var stored by mutableStateOf(policy)
        var draft by mutableStateOf<JsonObject?>(null)
        rule.setContentWithoutKeyboard {
            OrgSettingsEditContent(
                OrgSection.Hours, settings.copy(edit = base(stored)), OrgEditState(hoursPreview = preview, mayEdit = true, hours = draft),
                // As the editor does: back to what it was opened with, there is no draft and the page has what is stored.
                OrgEditActions(hoursField = { _, value -> draft = JsonObject(policy + (field to value)).takeIf { it != policy } }), onBack = {},
            )
        }
        val box = reach("overtime").requestFocus()
        // As typed, not as the number it stands for.
        box.performTextReplacement("1.")
        rule.waitForIdle()
        box.assertContentDescriptionEquals("Overtime multiplier, 1.")
        rule.runOnIdle { stored = JsonObject(policy + (field to JsonPrimitive(2))) }
        box.performTextReplacement("1.5")
        rule.waitForIdle()
        box.assertContentDescriptionEquals("Overtime multiplier, 1.5")
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS + 500)
        box.assertContentDescriptionEquals("Overtime multiplier, 2")
    }

    /** Clear right after a rate was typed: the box shows the saved one at once. Fails without the fix: the typed one stayed for a while. */
    @Test fun clearPutsTheTypedRateBackAtOnce() {
        val field = "weekdayOutsideStandardMultiplier"
        var draft by mutableStateOf<JsonObject?>(null)
        rule.setContentWithoutKeyboard {
            OrgSettingsEditContent(
                OrgSection.Hours, settings.copy(edit = base(policy)), OrgEditState(hoursPreview = preview, mayEdit = true, hours = draft),
                OrgEditActions(hoursField = { _, value -> draft = JsonObject(policy + (field to value)) }, discard = { draft = null }), onBack = {},
            )
        }
        reach("overtime").requestFocus().performTextReplacement("1.75")
        rule.waitForIdle()
        reach("clear").performClick()
        rule.waitForIdle()
        reach("overtime").assertContentDescriptionEquals("Overtime multiplier, 1.5")
    }

    @Test fun aWeekendLunchShowsTheWeekdayOneUntilItHasItsOwnAndIsPicked() {
        val content = page()
        rule.setContent { content() }
        for ((name, shown) in listOf("breakMinutes" to "30 min", "breakStart" to "12:00", "breakEnd" to "12:30")) {
            reach("saturday.$name").assert(hasText(shown, substring = true))
        }
        reach("saturday.breakPaid.1").assertIsSelected()
        reach("saturday.breakPaid.0").performClick()
        reach("saturday.breakMinutes").performClick()
        rule.onNodeWithTag(tag("saturday.breakMinutes.45")).performScrollTo().performClick()
        reach("saturday.breakStart").performClick()
        rule.onNodeWithTag(tag("saturday.breakStart.11:30")).performScrollTo().performClick()
        assertEquals(
            listOf(listOf("saturday", "breakPaid") to "true", listOf("saturday", "breakMinutes") to "45", listOf("saturday", "breakWindowStart") to "11:30"),
            fields,
        )
        rule.onAllNodesWithTag(tag("sunday.breakStart")).assertCountEquals(0)
    }

    /** "Same setup as Saturday" is one press of its own: it copies Saturday's rules, not only the flag. */
    @Test fun sameSetupAsSaturdayAsksForTheCopy() {
        val content = page()
        rule.setContent { content() }
        reach("sunday.same").performClick()
        assertEquals(listOf("sunday:false"), asked)
        assertEquals(emptyList<Pair<List<String>, String>>(), fields)
    }

    /** No answer from the rulebook is said, never a box that is simply not there. */
    @Test fun aBoxWithNoAnswerSaysSo() {
        val words = rule.activity.getString(R.string.engine_failed)
        var edit by mutableStateOf(OrgEditState(hoursPreview = preview.copy(countsAs = emptyMap())))
        rule.setContent { page(edit = edit)() }
        reach("saturday.countsAs.unanswered").assertTextEquals(words)
        rule.onAllNodesWithTag(tag("saturday.countsAs")).assertCountEquals(0)
        edit = OrgEditState(hoursPreview = null, hoursUnanswered = true)
        rule.waitForIdle()
        reach("rulesUnavailable").assertTextEquals(words)
    }

    /** #73 (4): the switch and the − / + ask the rulebook; with the switch on there is no number to change. */
    @Test fun sameAsMondayToFridayAndCountsAsAskTheRulebook() {
        val content = page()
        rule.setContent { content() }
        rule.onNodeWithTag(list).performScrollToNode(hasTestTag(tag("saturday.countsAs")))
        rule.textOf(tag("saturday.countsAs")).assertTextEquals("7h")
        reach("saturday.sameAsWeekday").assertIsOff().performClick()
        reach("saturday.countsAs.less").performClick()
        reach("saturday.countsAs.more").performClick()
        assertEquals(listOf("same:saturday:true", "step:saturday:false", "step:saturday:true"), asked)
    }

    @Test fun withTheSwitchOnThereIsNoNumberToChange() {
        val on = preview.copy(countsAs = mapOf("saturday" to WeekendCountsAs("Same as Monday–Friday", "Counts as", sameAsWeekday = true, "7.75")))
        val content = page(edit = OrgEditState(hoursPreview = on))
        rule.setContent { content() }
        reach("saturday.sameAsWeekday").assertIsOn()
        rule.onAllNodesWithTag(tag("saturday.countsAs")).assertCountEquals(0)
    }

    @Test fun everyHourAtOneRateHasNoWindow() {
        val all = JsonObject(policy + ("saturday" to JsonObject((policy["saturday"] as JsonObject) + ("allHoursAtMultiplierMode" to JsonPrimitive(true)))))
        val content = page(policy = all)
        rule.setContent { content() }
        reach("saturday.allNote").assertTextEquals("No fixed window — whatever hours are booked on a Saturday are paid at 2x.")
        rule.onAllNodesWithTag(tag("saturday.start")).assertCountEquals(0)
        reach("saturday.allHours.1").performClick()
        assertEquals(listOf(listOf("saturday", "allHoursAtMultiplierMode") to "false"), fields)
    }

    /** What the rulebook refuses is said once something changed, and neither Save nor Schedule can be pressed. */
    @Test fun aRefusedDraftCannotBeSavedOrScheduled() {
        val refused = OrgEditState(hours = JsonObject(policy + ("standardDayEnd" to JsonPrimitive("07:00"))), hoursPreview = preview.copy(error = "The day must end after it starts."))
        val content = page(edit = refused)
        rule.setContent { content() }
        reach("schedule").assertIsNotEnabled()
        rule.textOf(tag("error")).assertTextEquals("The day must end after it starts.")
        reach("clear").assertIsEnabled().performClick()
        assertEquals(listOf("discard"), asked)
    }

    /** #742: the scheduled date comes from the calendar, shown as words, never typed. */
    @Test fun aLaterDateIsPickedNotTyped() {
        val content = page(edit = OrgEditState(hoursPreview = preview, hoursFrom = "2027-01-04", firstScheduleDay = "2026-12-25"))
        rule.setContent { content() }
        reach("schedule").assertIsEnabled().performClick()
        rule.onNodeWithTag(tag("scheduleDate")).assert(hasText("4 Jan 2027", substring = true)).performClick()
        rule.onNodeWithTag(tag("scheduleDate.ok")).assertIsDisplayed().performClick()
        rule.onNodeWithTag(tag("scheduleConfirm")).assertIsEnabled().performClick()
        assertEquals(listOf("openSchedule", "schedule"), asked)
    }

    private val changed = OrgEditState(hours = JsonObject(policy + ("standardDayEnd" to JsonPrimitive("17:00"))), hoursPreview = preview, hoursFrom = "2027-01-04", firstScheduleDay = "2026-12-25")

    /** Known issue #1546: Android ended the app over the question and the changed hours went with it, so the question does too. */
    @Test fun theQuestionAboutChangedHoursGoesWithThem() {
        val app = AppEnded<OrgEditState>(rule) { edit -> page(edit = edit ?: OrgEditState(hoursPreview = preview))() }
        app.open(changed)
        rule.onNodeWithTag(tag("save")).performClick()
        rule.onNodeWithTag(tag("applyFromToday")).assertExists()
        app.end()
        rule.onNodeWithTag(tag("applyFromToday")).assertDoesNotExist()
        // Changed again, it waits for Save.
        app.open(changed)
        rule.onNodeWithTag(tag("applyFromToday")).assertDoesNotExist()
        rule.onNodeWithTag(tag("save")).performClick()
        rule.onNodeWithTag(tag("scheduleForLaterDate")).performClick()
        rule.onNodeWithTag(tag("scheduleConfirm")).assertExists()
        // The hours in use would have been scheduled in place of the changed ones.
        app.end()
        rule.onNodeWithTag(tag("scheduleConfirm")).assertDoesNotExist()
    }

    /** "Schedule change" with nothing changed is about the hours in use, which are still there. */
    @Test fun theDayAskedForHoursAsTheyAreStays() {
        val app = AppEnded<OrgEditState>(rule) { edit -> page(edit = edit ?: OrgEditState(hoursPreview = preview))() }
        reach("schedule").performClick()
        rule.onNodeWithTag(tag("scheduleConfirm")).assertExists()
        app.end()
        rule.onNodeWithTag(tag("scheduleConfirm")).assertExists()
    }

    /** The day hours start to count takes its room from "Effective from" only as far as its words allow. */
    @Test fun theScheduledDayFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = page(edit = OrgEditState(hoursPreview = preview, hoursFrom = "2027-09-28"))) {
            reach("schedule").performClick()
            rule.assertTextsNotCut(tag("scheduleDate"))
            rule.onNodeWithTag(tag("scheduleDate")).assertHeightIsAtLeast(48.dp)
        }
    }

    @Test fun theBoxesUnderEachCondition() {
        rule.showUnderEachCondition(content = page()) { condition ->
            for (name in listOf("dayStarts", "breakPaid.0", "breakMinutes", "saturday.sameAsWeekday", "saturday.countsAs.less", "saturday.breakPaid.1", "schedule")) reach(name).assertUsable()
            for (name in listOf("dayStarts.value", "paidDayLine", "dayRateNote", "saturday.countsAs", "saturday.dayRateNote", "saturday.preview", "applies")) {
                rule.onNodeWithTag(list).performScrollToNode(hasTestTag(tag(name.removeSuffix(".value"))))
                rule.textOf(tag(name)).assertTextNotCut()
                if (condition.dark) rule.textOf(tag(name)).assertStandsOutInDark()
            }
        }
    }
}
