package us.projectplanner.android.ui.orgsettings

import us.projectplanner.android.data.NotRead
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsOn
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.assertIsNamedSwitch
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import us.projectplanner.android.data.PayRunChoices
import us.projectplanner.android.data.PayRunsDraft
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffDraft
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.LineManagerReminderWords
import us.projectplanner.android.rulebook.PaymentRunCoverage
import us.projectplanner.android.rulebook.PaymentRunDay
import us.projectplanner.android.data.SheetDeadlineRow
import us.projectplanner.android.data.SheetDeadlineEdit
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrgChoice
import us.projectplanner.android.data.LeaveDefaultsDraft
import us.projectplanner.android.data.LeaveDefaultsBase
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.PaydayPending
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.rulebook.PayrollPolicyHistoryRow
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.data.CoverDraft
import us.projectplanner.android.data.ExcludablePerson
import us.projectplanner.android.data.WarningsDraft
import us.projectplanner.android.data.WarningsPreview
import us.projectplanner.android.data.WeekendCoverDraft
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.assertIsNamedRadioButton
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsFocused

@RunWith(AndroidJUnit4::class)
class OrgSettingsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val settings = OrganisationSettings(
        name = "Acme Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Acme Build", "ACM", "United Kingdom", null, listOf("1 High Street", "London")),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", "8", "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "Saturday: not a working day", "Sunday: not a working day", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", listOf("1st – 15th"), listOf(1 to 15), "Monday", "Sunday", "specific_dates", listOf("20th"), "Friday", "Off", "", null, PAYE_HELP),
    )

    @Test fun theHubOpensASection() {
        val opened = mutableListOf<Pair<String, Map<String, String>>>()
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { r, a -> opened += r to a }) }
        rule.onNodeWithTag("organisationSettingsHub.hero").assertIsDisplayed()
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag("organisationSettingsHub.companyDetails"))
        rule.onNodeWithTag("organisationSettingsHub.companyDetails").performClick()
        assertEquals(Routes.ORGANISATION_SETTINGS_PAGE to mapOf("section" to OrgSection.Company.id), opened.single())
    }

    /** As the iPhone (`ScheduleCoverageFormat.hours`): the rulebook's 7.25, on the hub and on the page. */
    @Test fun aPaidDayKeepsItsQuarterHour() {
        val quarter = settings.copy(hours = settings.hours.copy(paidHours = "7.25"))
        var hub by mutableStateOf(true)
        rule.setContent {
            if (hub) OrgSettingsHubContent(AccountLoad.Ready(quarter), onBack = {}, onOpen = { _, _ -> })
            else OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(quarter), onBack = {})
        }
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasText("7.25h", substring = true))
        hub = false
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.paidHours"))
        rule.onNodeWithText("7.25h").assertIsDisplayed()
    }

    /** The app deletes no company: the button says who to write to, and OK leaves everything as it was. */
    @Test fun deleteOnlyExplains() {
        val explanation = "To delete the organisation entirely, email info@projectplanner.us."
        val opened = mutableListOf<String>()
        var left = 0
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = { left++ }, onOpen = { route, _ -> opened += route }) }
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag("organisationSettingsHub.delete"))
        rule.onNodeWithText(explanation).assertDoesNotExist()
        rule.onNodeWithTag("organisationSettingsHub.delete").performClick()
        rule.onNodeWithText(explanation).assertIsDisplayed()
        rule.onNodeWithTag("organisationSettingsHub.ok").assertIsDisplayed().performClick()
        rule.onNodeWithText(explanation).assertDoesNotExist()
        rule.onNodeWithTag("organisationSettingsHub.ok").assertDoesNotExist()
        // Nothing was deleted: the company's settings are still there, and the button too; no page was opened or left.
        rule.onNodeWithTag("organisationSettingsHub.delete").assertIsDisplayed()
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag("organisationSettingsHub.companyDetails"))
        rule.onNodeWithTag("organisationSettingsHub.companyDetails").assertIsDisplayed()
        assertEquals(emptyList<String>(), opened)
        assertEquals(0, left)
    }

    @Test fun workingHoursShowTheRulebooksPreviews() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(settings), onBack = {}) }
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.saturday"))
        rule.onNodeWithText("Saturday: not a working day").assertIsDisplayed()
    }

    // A72: the Working hours history card, rows as the rulebook's `payrollPolicyHistoryRows` answers them
    // (WorkingHoursHistoryRulesTest), shown to admins only as iOS `showsHistory`.
    private val history = listOf(
        PayrollPolicyHistoryRow(
            "2027-01-04", "Scheduled from 4 Jan 2027", "07:00–16:00 · 30 min unpaid break 12:00–12:30 · 8.5h paid day", "Overtime ×1.5",
            "07:30–13:00 counts as 8h, outside ×2 · 30 min paid break 12:00–12:30", "Every hour ×2 · 30 min paid break 12:00–12:30",
            inEffectToday = false, scheduled = true,
        ),
        PayrollPolicyHistoryRow(
            "1970-01-01", "Before 4 Jan 2027", "07:30–16:00 · 30 min unpaid break 12:00–12:30 · 8h paid day", "Overtime ×1.5",
            "07:30–13:00 counts as 8h, outside ×2 · 30 min paid break 12:00–12:30", "Same as Saturday",
            inEffectToday = true, scheduled = false,
        ),
    )
    private val withHistory = settings.copy(hours = settings.hours.copy(history = history))

    private fun openTheHistory() {
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.history"))
        rule.onNodeWithTag("orgSettings.hours.history.toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.history"))
    }

    /** RULEBOOK §4.3 (1.205.0; owner, 30 Dec 2026): a drop-down, closed when the screen opens. Fails without the fix: every row stood there. */
    @Test fun theWorkingHoursHistoryOpensAndClosesOnATap() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(withHistory), onBack = {}, mayEdit = true) }
        fun state(open: Boolean) {
            rule.onNodeWithTag("orgSettings.hours.history.toggle").assertIsDisplayed().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, if (open) "Open" else "Closed"))
            val row = rule.onNodeWithTag("orgSettings.hours.history.1970-01-01.inEffectToday", useUnmergedTree = true)
            if (open) row.assertExists() else row.assertDoesNotExist()
        }
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.history"))
        rule.onNodeWithText("Working hours history").assertIsDisplayed()
        state(open = false)
        openTheHistory()
        state(open = true)
        rule.onNodeWithTag("orgSettings.hours.history.toggle").performClick()
        state(open = false)
    }

    @Test fun anAdminSeesTheWorkingHoursHistory() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(withHistory), onBack = {}, mayEdit = true) }
        openTheHistory()
        rule.onNodeWithText("Working hours history").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.hours.history.2027-01-04.scheduled", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("Scheduled")
        rule.onNodeWithTag("orgSettings.hours.history.2027-01-04.inEffectToday", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.hours.history.1970-01-01.inEffectToday", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("In effect today")
        rule.onNodeWithText("Scheduled from 4 Jan 2027", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Monday–Friday: 07:00–16:00 · 30 min unpaid break 12:00–12:30 · 8.5h paid day · Overtime ×1.5", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Sunday: Same as Saturday", useUnmergedTree = true).assertIsDisplayed()
    }

    /** The badge stands whole beside its dates or under them: at the largest text the dates took the whole line and left it none. */
    @Test fun theHistoryBadgesFitEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(withHistory), onBack = {}, mayEdit = true)
    }) { _ ->
        openTheHistory()
        rule.onNodeWithTag("orgSettings.hours.history.2027-01-04.scheduled", useUnmergedTree = true).assertTextNotCut()
        rule.onNodeWithTag("orgSettings.hours.history.1970-01-01.inEffectToday", useUnmergedTree = true).assertTextNotCut()
    }

    /** An admin gets this read-only page only when the rulebook gave its editor nothing to start from, and is told so. */
    @Test fun anAdminWhoCannotEditIsToldWhyAndNobodyElseIs() {
        var mayEdit by mutableStateOf<Boolean?>(true)
        rule.setContent { OrgSettingsPageContent(OrgSection.Company, AccountLoad.Ready(settings), onBack = {}, mayEdit = mayEdit) }
        rule.onNodeWithTag("orgSettings.company.editUnavailable").assertIsDisplayed().assertTextEquals("Couldn't load the rules — try again")
        mayEdit = false
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.company.editUnavailable").assertDoesNotExist()
        mayEdit = null
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.company.editUnavailable").assertDoesNotExist()
    }

    @Test fun nobodyButAnAdminSeesTheWorkingHoursHistory() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(withHistory), onBack = {}, mayEdit = false) }
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.sunday"))
        rule.onNodeWithTag("orgSettings.hours.history").assertDoesNotExist()
    }

    @Test fun noHistoryAnswerSaysSoToAnAdmin() {
        val none = settings.copy(hours = settings.hours.copy(history = null))
        rule.setContent { OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(none), onBack = {}, mayEdit = true) }
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.history"))
        rule.onNodeWithTag("orgSettings.hours.history.rulesUnavailable", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun theWorkingHoursEditorShowsTheHistoryToAnAdmin() {
        val base = OrgSettingsEditBase(
            organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()), company = CompanyDraft(), currencyCode = "GBP",
            policy = JsonObject(emptyMap()), scheduleOptions = ScheduleOptionsDraft(), cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
        )
        val admin = withHistory.copy(edit = base)
        val edit = OrgEditState(mayEdit = true)
        assertEquals(true, editable(OrgSection.Hours, admin, edit))
        rule.setContent { OrgSettingsEditContent(OrgSection.Hours, admin, edit, OrgEditActions(), onBack = {}) }
        openTheHistory()
        rule.onNodeWithTag("orgSettings.hours.history.1970-01-01.inEffectToday", useUnmergedTree = true).assertIsDisplayed()
    }

    /** The modes `parseWarningDetection` returns (`parseClashLookaheadMode`), as `OrganisationSettingsData` passes them. */
    @Test fun warningsShowTheRulebooksLookaheadMode() {
        val invoicing = settings.copy(warnings = settings.warnings.copy(mode = "endOfInvoicingPeriod", paymentRun = "1 Dec – 15 Dec"))
        rule.setContent { OrgSettingsPageContent(OrgSection.Warnings, AccountLoad.Ready(invoicing), onBack = {}) }
        rule.onNodeWithText("Invoicing period").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.paymentRun").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.days").assertDoesNotExist()
    }

    @Test fun warningsShowTheWorkingWeekMode() {
        val week = settings.copy(warnings = settings.warnings.copy(mode = "endOfWorkingWeek"))
        rule.setContent { OrgSettingsPageContent(OrgSection.Warnings, AccountLoad.Ready(week), onBack = {}) }
        rule.onNodeWithText("Full week").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.paymentRun").assertDoesNotExist()
    }

    /** The iPhone's words again, now that this phone reminds managers too (A77). The time is chosen on this page by an admin (#73). */
    @Test fun theCutOffSaysManagersAreReminded() {
        rule.setContent { OrgSettingsPageContent(OrgSection.CutOff, AccountLoad.Ready(settings), onBack = {}) }
        rule.onNodeWithText("Managers are reminded daily at 14:00").assertExists()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Company, AccountLoad.RulesUnavailable, onBack = {}) }
        rule.onNodeWithTag("orgSettings.company.rulesUnavailable").assertIsDisplayed()
    }

    private val compliance = us.projectplanner.android.data.CompliancePage(
        title = "Insurance & accreditations", subtitle = "", hubGroup = "Compliance", allowed = true, noAccess = "", viewLabel = "View",
        counts = us.projectplanner.android.data.ComplianceCounts(4, 1, 1, 2), hubSubtitle = "4 documents · 2 need attention", sections = emptyList(),
    )

    @Test fun theComplianceRowOpensInsuranceAndAccreditations() {
        val opened = mutableListOf<String>()
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { r, _ -> opened += r }, compliance = compliance) }
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag("organisationSettingsHub.insuranceAccreditations"))
        rule.onNodeWithText("4 documents · 2 need attention").assertIsDisplayed()
        rule.onNodeWithTag("organisationSettingsHub.complianceAttention", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("2")
        rule.onNodeWithTag("organisationSettingsHub.insuranceAccreditations").performClick()
        assertEquals(listOf(Routes.INSURANCE_ACCREDITATIONS), opened)
    }

    @Test fun noComplianceRowWithoutPermission() {
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { _, _ -> }) }
        rule.onNodeWithTag("organisationSettingsHub.insuranceAccreditations").assertDoesNotExist()
    }

    /**
     * The schedule options' switches are each one switch named by its title (iOS `scheduleToggle(title, isOn:)` in
     * `GeneralAppSettingsView`): TalkBack never reads a bare "Switch, on", and a tap on the words flips it.
     */
    @Test fun theScheduleOptionsSwitchesAreNamedAndTheirWordsFlipThem() {
        val base = OrgSettingsEditBase(
            organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()), company = CompanyDraft(), currencyCode = "GBP",
            policy = JsonObject(emptyMap()), scheduleOptions = ScheduleOptionsDraft(), cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
        )
        val picked = mutableListOf<ScheduleOptionsDraft>()
        rule.setContent {
            OrgSettingsEditContent(OrgSection.Schedule, withHistory.copy(edit = base), OrgEditState(mayEdit = true), OrgEditActions(schedule = { picked += it }), onBack = {})
        }
        rule.onNodeWithTag("orgSettings.schedule.office").assertIsNamedSwitch("Office").assertIsOn()
        rule.onNodeWithTag("orgSettings.schedule.wfh").assertIsNamedSwitch("Working From Home")
        rule.onNodeWithTag("orgSettings.schedule.siteSurvey").assertIsNamedSwitch("Site Survey")
        rule.onNodeWithText("Office", useUnmergedTree = true).performClick()
        assertEquals(listOf(false), picked.map { it.showOffice })
        rule.assertNoUnnamedToggles()
    }

    // MARK: Warnings editor (A74)

    private val warningsBase = OrgSettingsEditBase(
        organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()), company = CompanyDraft(), currencyCode = "GBP",
        policy = JsonObject(emptyMap()), scheduleOptions = ScheduleOptionsDraft(), cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
        warnings = WarningsDraft(mode = "numberOfDays", days = 7, detectClashes = true, includeWeekends = true, excluded = listOf("u2", "gone")),
    )

    /** As the rulebook answers for the draft (`clashScanDays`, `parseWeekendCoverage`, `resolveWeekendCoverageDay`). */
    private val warningsPreview = WarningsPreview(
        firstDay = "2026-12-20", lastDay = "2026-12-26", fallbackNotice = null,
        shown = WeekendCoverDraft(CoverDraft(true), CoverDraft(true)),
        saturday = CoverDraft(true, "07:30", "13:00"), sunday = CoverDraft(true, "07:30", "16:00"),
    )
    private val warningsPeople = AccountLoad.Ready(listOf(
        ExcludablePerson("u2", "Bea Smith", "bea@example.test", setOf("u2", "inv-bea")),
        ExcludablePerson("u3", "Cal Jones", "cal@example.test", setOf("u3")),
    ))
    private val warningsState = OrgEditState(mayEdit = true, warningsPreview = warningsPreview)

    /** Known issue #1554: the save ended while a notice's page covers this one: a tab is shown without a question. */
    @Test fun aSaveThatEndsUnderANoticeLeavesNothingToAskAbout() {
        var unsaved = true
        val tabs = mutableListOf<String>()
        lateinit var nav: Navigator
        val changed = warningsState.copy(warnings = warningsBase.warnings!!.copy(days = 14))
        rule.setContent {
            PageHost(
                selectTab = { tabs += it },
                tabs = { LocalNavigator.current.let { SideEffect { nav = it } } },
                page = { page ->
                    if (page.route == Routes.WARNINGS) Text("Pushed page", Modifier.testTag("pushed"))
                    else OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), changed, OrgEditActions(), onBack = {}, stillUnsaved = { unsaved })
                },
            )
        }
        rule.runOnIdle { nav.open(Routes.SETTINGS) }
        rule.runOnIdle { nav.openPush(Page(Routes.WARNINGS)) }
        rule.onNodeWithTag("pushed").assertIsDisplayed()
        rule.runOnIdle { nav.showTab("Home") }
        rule.onNodeWithTag("mainTab.discard.keep").performClick()
        unsaved = false
        rule.runOnIdle { nav.showTab("Home") }
        rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
        assertEquals(listOf("Home"), tabs)
    }

    /** iOS `onSaved`: opened from the Warnings page, a save goes back to it; a refusal stays, and so does the same page opened from Organisation settings. */
    @Test fun warningsOpenedFromTheWarningsPageClosesOnceSaved() {
        var closed = 0
        val changed = warningsState.copy(gates = mapOf(OrgSettingsSave.Warnings to us.projectplanner.android.data.offline.ActionGate.Enabled), warnings = warningsBase.warnings!!.copy(days = 14))
        var fromWarnings by mutableStateOf(true)
        var edit by mutableStateOf(changed)
        rule.setContent {
            androidx.compose.runtime.key(fromWarnings) {
                OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), edit, OrgEditActions(), onBack = { closed++ }, closesWhenSaved = fromWarnings)
            }
        }
        rule.onNodeWithTag("orgSettings.warnings.save").performClick()
        rule.runOnIdle { edit = changed.copy(notes = mapOf(OrgSettingsSave.Warnings to OrgNote.Failed("No signal"))) }
        rule.waitForIdle()
        assertEquals("a refused save stays", 0, closed)
        val saved = changed.copy(warnings = null, notes = mapOf(OrgSettingsSave.Warnings to OrgNote.Saved))
        rule.runOnIdle { edit = saved }
        rule.waitForIdle()
        rule.waitUntil(5_000) { closed == 1 }
        rule.runOnIdle { fromWarnings = false; edit = changed }
        rule.onNodeWithTag("orgSettings.warnings.save").performClick()
        rule.runOnIdle { edit = saved }
        rule.waitForIdle()
        assertEquals("from Organisation settings it stays, saying so", 1, closed)
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.note"))
        rule.onNodeWithTag("orgSettings.warnings.note").assertTextEquals("Settings saved. Warnings have been updated.")
    }

    /** iOS `WarningCoverageTimeField`: a time is kept as "08:15"; anything else puts the last time back. */
    @Test fun aWeekendTimeThatIsNotOneIsPutBack() {
        val times = mutableListOf<Triple<String, Boolean, String>>()
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState,
                OrgEditActions(coverTime = { day, start, text -> times += Triple(day, start, text) }), onBack = {}, people = warningsPeople,
            )
        }
        val start = "orgSettings.warnings.saturday.coverStart"
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag(start))
        for (wrong in listOf("25:00", "8", "nine", "")) {
            rule.onNodeWithTag(start).performTextReplacement(wrong)
            rule.onNodeWithTag(start).performImeAction()
            rule.onNodeWithTag(start).assertTextContains("07:30")
        }
        assertEquals(emptyList<Triple<String, Boolean, String>>(), times)
        rule.onNodeWithTag(start).performTextReplacement("8:15")
        rule.onNodeWithTag(start).assertContentDescriptionEquals("From, 8:15")
        assertEquals(listOf(Triple("saturday", true, "08:15")), times)
    }

    /** Known issue #980: what is half typed stays when the phone is turned, and leaving the field still puts the last time back. */
    @Test fun aHalfTypedTimeStaysWhenThePhoneIsTurned() {
        val turn = StateRestorationTester(rule)
        turn.setContent {
            OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(), onBack = {}, people = warningsPeople)
        }
        val start = "orgSettings.warnings.saturday.coverStart"
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag(start))
        rule.onNodeWithTag(start).performClick()
        rule.onNodeWithTag(start).performTextReplacement("8:1")
        turn.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag(start))
        rule.onNodeWithTag(start).assertTextContains("8:1").assertIsFocused()
        rule.onNodeWithTag(start).performImeAction()
        rule.onNodeWithTag(start).assertTextContains("07:30")
    }

    @Test fun anAdminEditsTheWarningsAsIos() {
        val admin = settings.copy(edit = warningsBase)
        assertEquals(true, editable(OrgSection.Warnings, admin, warningsState))
        val modes = mutableListOf<String>()
        val days = mutableListOf<Int>()
        val weekends = mutableListOf<Boolean>()
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Warnings, admin, warningsState,
                OrgEditActions(warningsMode = { modes += it }, warningsDays = { days += it }, includeWeekends = { weekends += it }),
                onBack = {}, people = warningsPeople,
            )
        }
        rule.onNodeWithTag("orgSettings.warnings.mode.week").assertIsNamedRadioButton("Full week").performClick()
        assertEquals(listOf("endOfWorkingWeek"), modes)
        rule.onNodeWithTag("orgSettings.warnings.days").assertTextEquals("7")
        rule.onNodeWithTag("orgSettings.warnings.days.plus").performClick()
        assertEquals(listOf(8), days)
        rule.onNodeWithText("Scans 20 Dec 2026 through 26 Dec 2026, today included. Includes clashes, unbooked labour, and materials cut-off in that window.").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.weekends"))
        rule.onNodeWithTag("orgSettings.warnings.weekends").assertIsNamedSwitch("Include weekends in unbooked labour").performClick()
        assertEquals(listOf(false), weekends)
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.saturday.coverEnd"))
        rule.onNodeWithTag("orgSettings.warnings.saturday.coverEnd").assertTextContains("13:00")
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.low"))
        rule.onNodeWithText("Materials not ordered by the 14:00 cut-off, qualification expiry (including already expired), and unverified accounts.", substring = true).assertExists()
        rule.assertNoUnnamedToggles()
    }

    @Test fun noPaymentRunsOffersToSetThemUp() {
        val invoicing = settings.copy(edit = warningsBase.copy(warnings = warningsBase.warnings!!.copy(mode = "endOfInvoicingPeriod")))
        val opened = mutableListOf<OrgSection>()
        rule.setContent {
            OrgSettingsEditContent(OrgSection.Warnings, invoicing, warningsState, OrgEditActions(), onBack = {}, people = warningsPeople, onOpenSection = { opened += it })
        }
        rule.onNodeWithTag("orgSettings.warnings.noRuns").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.setUpPaymentRuns").performClick()
        assertEquals(listOf(OrgSection.PayRuns), opened)
    }

    @Test fun theExclusionListTicksPeopleAndShowsRemovedOnes() {
        val admin = settings.copy(edit = warningsBase)
        val changes = mutableListOf<List<String>>()
        rule.setContent {
            OrgSettingsEditContent(OrgSection.Warnings, admin, warningsState, OrgEditActions(excluded = { changes += it }), onBack = {}, people = warningsPeople)
        }
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.openFullExclusionList"))
        rule.onNodeWithTag("orgSettings.warnings.excludedCount", useUnmergedTree = true).assertTextEquals("2")
        rule.onNodeWithTag("orgSettings.warnings.openFullExclusionList").performClick()
        rule.onNodeWithTag("warningExcludedUsersPicker.removed.gone").assertIsDisplayed()
        rule.onNodeWithTag("warningExcludedUsersPicker.row.u2").performClick()
        rule.onNodeWithTag("warningExcludedUsersPicker.row.u3").performClick()
        assertEquals(listOf(listOf("gone"), listOf("u2", "gone", "u3")), changes)
        rule.assertNoUnnamedToggles()
    }

    /** iOS pushes the full list, so Warnings is still where it was scrolled to on the way back. */
    @Test fun warningsComeBackWhereTheyWereAfterTheExclusionList() {
        rule.setContent {
            Box(Modifier.height(400.dp)) {
                OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(), onBack = {}, people = warningsPeople)
            }
        }
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.openFullExclusionList"))
        rule.onNodeWithTag("orgSettings.warnings.openFullExclusionList").performClick()
        rule.onNodeWithTag("orgSettings.warnings.page").assertDoesNotExist()
        rule.onNodeWithTag("warningExcludedUsersPicker.back").performClick()
        rule.onNodeWithTag("orgSettings.warnings.openFullExclusionList").assertIsDisplayed()
    }

    /** iOS `removedUserDetail` and `excludedUsersPreview`: somebody who has left keeps their name, and is not offered again. */
    @Test fun aRemovedPersonIsShownByName() {
        val left = AccountLoad.Ready(warningsPeople.value + ExcludablePerson("gone", "Dee Hart", "dee@example.test", setOf("gone"), current = false))
        val changes = mutableListOf<List<String>>()
        rule.setContent {
            OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(excluded = { changes += it }), onBack = {}, people = left)
        }
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.openFullExclusionList"))
        rule.onNodeWithTag("orgSettings.warnings.manageExcluded").performClick()
        rule.onNodeWithTag("orgSettings.warnings.row.gone").assertExists()
        rule.onNodeWithTag("orgSettings.warnings.openFullExclusionList").performClick()
        rule.onNodeWithTag("warningExcludedUsersPicker.removed.gone").assertIsDisplayed()
        rule.onNodeWithText("Dee Hart", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("warningExcludedUsersPicker.row.gone").assertDoesNotExist()
        rule.onNodeWithTag("warningExcludedUsersPicker.removed.gone").performClick()
        assertEquals(listOf(listOf("u2")), changes)
    }

    /** As the website: a colleague whose account this person may not see still works here, and is not called removed. */
    @Test fun aColleagueWhoseAccountIsNotShownIsNotCalledRemoved() {
        val people = AccountLoad.Ready(warningsPeople.value + ExcludablePerson("gone", "Unknown person", "", setOf("gone"), current = false, hidden = true))
        rule.setContent {
            OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(), onBack = {}, people = people)
        }
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.openFullExclusionList"))
        rule.onNodeWithTag("orgSettings.warnings.openFullExclusionList").performClick()
        rule.onNodeWithTag("warningExcludedUsersPicker.removed.gone").assertIsDisplayed()
        rule.onNodeWithText("Unknown person", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Works here, but you cannot see their account", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Removed user", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("No longer a current user of this organisation", substring = true).assertDoesNotExist()
    }

    /** A colleague who has not been read yet is not called removed; once everybody was read, whoever is not there is. */
    @Test fun aColleagueWhoWasNotReadIsNotCalledRemoved() {
        val strangers = warningsPeople.value.filter { it.id !in warningsBase.warnings!!.excluded }
        var people by mutableStateOf<AccountLoad<List<ExcludablePerson>>>(AccountLoad.Ready(strangers, missing = NotRead.WAITING))
        rule.setContent {
            OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(), onBack = {}, people = people)
        }
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.manageExcluded"))
        rule.onNodeWithTag("orgSettings.warnings.manageExcluded").performClick()
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.openFullExclusionList"))
        rule.onNodeWithTag("orgSettings.warnings.noneExcluded").assertTextEquals("Not loaded yet")
        rule.onNodeWithTag("orgSettings.warnings.openFullExclusionList").performClick()
        rule.onAllNodesWithText("Not loaded yet", useUnmergedTree = true).assertCountEquals(warningsBase.warnings!!.excluded.size)
        rule.onNodeWithText("Removed user", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("No longer a current user of this organisation", substring = true).assertDoesNotExist()
        people = AccountLoad.Ready(strangers)
        rule.waitForIdle()
        rule.onAllNodesWithText("Not loaded yet", useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Removed user", useUnmergedTree = true).assertCountEquals(warningsBase.warnings!!.excluded.size)
    }

    /** Two people are left out and who they are is not known: never "No users excluded" beside the number 2. */
    @Test fun peopleLeftOutAreNotCalledNobodyWhileTheyAreNotKnown() {
        var people by mutableStateOf<AccountLoad<List<ExcludablePerson>>>(AccountLoad.Loading)
        rule.setContent {
            OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(), onBack = {}, people = people)
        }
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.openFullExclusionList"))
        rule.onNodeWithTag("orgSettings.warnings.manageExcluded").performClick()
        rule.onNodeWithTag("orgSettings.warnings.excludedPeople.loading", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("orgSettings.warnings.noneExcluded").assertDoesNotExist()
        people = AccountLoad.RulesUnavailable
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.warnings.excludedPeople.rulesUnavailable", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("orgSettings.warnings.noneExcluded").assertDoesNotExist()
        people = warningsPeople
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.warnings.row.u2").assertExists()
    }

    /** `activePaymentRunSummary`'s label is a sentence: it wraps beside "Active payment run", or goes under it, and neither is cut. */
    @Test fun theActivePaymentRunFitsEveryPhone() = rule.showUnderEachCondition(content = {
        val invoicing = settings.copy(
            edit = warningsBase.copy(warnings = warningsBase.warnings!!.copy(mode = "endOfInvoicingPeriod")),
            warnings = settings.warnings.copy(paymentRun = ACTIVE_RUN),
        )
        OrgSettingsEditContent(OrgSection.Warnings, invoicing, warningsState, OrgEditActions(), onBack = {}, people = warningsPeople)
    }) { _ ->
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.invoicingSchedule"))
        rule.assertTextsNotCut("orgSettings.warnings.invoicingSchedule")
    }

    @Test fun aNestedWarningSettingsMapKeepsThePageReadOnly() {
        val nested = settings.copy(edit = warningsBase.copy(warnings = null))
        assertEquals(false, editable(OrgSection.Warnings, nested, warningsState))
        assertEquals(false, editable(OrgSection.Warnings, settings.copy(edit = warningsBase), OrgEditState(mayEdit = false)))
    }

    /** iOS: "Hours to cover", then the two times 72 wide, on one line of an ordinary phone (360 dp). */
    @Test fun theHoursToCoverStandBesideTheirWords() {
        rule.setContent {
            OnPhone(1f, dark = false, size = DpSize(360.dp, 740.dp)) {
                OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(), onBack = {}, people = warningsPeople)
            }
        }
        val saturday = "orgSettings.warnings.saturday"
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("$saturday.coverStart"))
        val words = rule.onNodeWithTag("$saturday.coverHours", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val start = rule.onNodeWithTag("$saturday.coverStart").assertContentDescriptionEquals("From, 07:30").getUnclippedBoundsInRoot()
        val end = rule.onNodeWithTag("$saturday.coverEnd").assertContentDescriptionEquals("To, 13:00").getUnclippedBoundsInRoot()
        assertTrue("the times follow the words on the same line: $words, $start", start.left >= words.right && start.top < words.bottom && start.bottom > words.top)
        assertTrue("and each other: $start, $end", end.left > start.right && end.top == start.top)
        assertEquals(72f, (start.right - start.left).value, 1f)
    }

    @Test fun theWarningsEditorFitsEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(OrgSection.Warnings, settings.copy(edit = warningsBase), warningsState, OrgEditActions(), onBack = {}, people = warningsPeople)
    }) { _ ->
        rule.onNodeWithTag("orgSettings.warnings.mode.days").assertUsable()
        rule.assertTextsNotCut("orgSettings.warnings.mode.days")
        rule.onNodeWithTag("orgSettings.warnings.days.plus").assertUsable()
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.saturday.coverStart"))
        rule.onNodeWithTag("orgSettings.warnings.saturday.coverStart").assertUsable()
        // Beside the two times there was room for a letter or two on a small phone.
        rule.onNodeWithTag("orgSettings.warnings.saturday.coverHours", useUnmergedTree = true).assertTextNotCut()
        rule.onNodeWithTag("orgSettings.warnings.page").performScrollToNode(hasTestTag("orgSettings.warnings.high"))
        rule.onNodeWithTag("orgSettings.warnings.high").assertUsable()
        rule.assertTextsNotCut("orgSettings.warnings.high")
    }

    // MARK: Payment runs: how you run pay (A76, 1.146.0 P116)

    private val payRunsBase = warningsBase.copy(payRuns = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5")))
    /** As the rulebook answers (`payRunChoices`): checked against the real engine in OrganisationSettingsRulesTest. */
    private val payChoices = PayRunChoices(
        weekdays = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday").map { OrgChoice(it, it.replaceFirstChar(Char::uppercase)) },
        reminderDays = listOf(1, 2, 3),
        monthDays = (1..31).map { day -> OrgChoice("$day", "$day" + when (day) { 1, 21, 31 -> "st"; 2, 22 -> "nd"; 3, 23 -> "rd"; else -> "th" }) },
        reminder = LineManagerReminderWords(
            "Line manager sign-off reminder", "Days before payday",
            "At 08:00 on this day, each line manager gets one reminder listing the timesheets of that payment run still waiting for their sign-off. " +
                "Admins get one for people with no line manager. Nobody is reminded when nothing is waiting.",
            "Admins are also reminded about people with no line manager, and about any timesheet still not signed off 24 hours before payday.",
        ),
        payeLabel = "Set PAYE payday", payeDays = (1..31).toList(), payeShortMonthNotes = (29..31).associateWith { SHORT_MONTHS },
    )
    private val payRunsState = OrgEditState(mayEdit = true, payChoices = payChoices)

    @Test fun howYouRunPayOffersBothModesAsIos() {
        val picked = mutableListOf<String>()
        rule.setContent {
            OrgSettingsEditContent(OrgSection.PayRuns, settings.copy(edit = payRunsBase), payRunsState, OrgEditActions(payRunMode = { picked += it }), onBack = {})
        }
        // "At a glance" comes first (iOS `atAGlanceCard`), so the two ways are brought into view.
        rule.onNodeWithTag("orgSettings.payRuns.page").performScrollToNode(hasTestTag("orgSettings.payRuns.mode.date_ranges"))
        rule.onNodeWithTag("orgSettings.payRuns.mode.date_ranges").assertIsNamedRadioButton("Set payment run date ranges").assertIsSelected()
        rule.onNodeWithText("Two runs a month on fixed days of the month.").assertIsDisplayed()
        rule.onNodeWithText("e.g. 1st–15th and 16th–31st").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.payRuns.page").performScrollToNode(hasTestTag("orgSettings.payRuns.mode.recurring_timeframe"))
        rule.onNodeWithTag("orgSettings.payRuns.mode.recurring_timeframe").assertIsNamedRadioButton("Choose recurring timeframe").assertIsNotSelected()
        rule.onNodeWithText("A weekly run, paid in arrears for the previous week.").assertIsDisplayed()
        rule.onNodeWithText("e.g. Monday to Sunday, paid Friday").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.payRuns.mode.recurring_timeframe").performClick()
        assertEquals(listOf("recurring_timeframe"), picked)
        rule.assertNoUnnamedToggles()
    }

    /** The rulebook's words for two runs and for a weekly one (`paymentRunGlanceLines`, `paymentRunScheduleRows`). */
    private val runLines = listOf("Run 1: work from the 1st–15th, paid on the 20th", "Run 2: work from the 16th–31st, pay date not set")
    private val weekWords = "In arrears: Wednesday to Wednesday (of the previous week)"
    private val weekLines = listOf("Weekly in arrears: work Wednesday to Wednesday", "Paid on the Wednesday after the week ends")

    /** Review of #372 (M3): iOS `atAGlanceCard` on the edit page, from the unsaved choices (`paymentRunGlanceLines`, `activePaymentRunSummary`). */
    @Test fun atAGlanceShowsTheDraftsCurrentRun() {
        var glance by mutableStateOf<PayRunGlance?>(PayRunGlance.Current("Mon 29 Dec – Sun 4 Jan · paid Fri 9 Jan", runLines))
        rule.setContent {
            OrgSettingsEditContent(OrgSection.PayRuns, settings.copy(edit = payRunsBase), payRunsState.copy(payRunGlance = glance), OrgEditActions(), onBack = {})
        }
        // iOS `atAGlanceCard`: its title and what to set first are in the card.
        rule.onNodeWithText("At a glance").assertIsDisplayed()
        rule.onNodeWithText("Set your pay periods first, then the pay day. Warnings can use the end of the pay period for detection.").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.payRuns.current").assertTextEquals("Current run: Mon 29 Dec – Sun 4 Jan · paid Fri 9 Jan")
        rule.onNodeWithTag("orgSettings.payRuns.glance.0").assertTextEquals(runLines[0])
        rule.onNodeWithTag("orgSettings.payRuns.glance.1").assertTextEquals(runLines[1])
        glance = PayRunGlance.NotConfigured
        rule.onNodeWithTag("orgSettings.payRuns.glance.0").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.payRuns.current").assertTextEquals("No payment runs are set up for this company.")
        glance = PayRunGlance.RulesUnavailable
        rule.onNodeWithTag("orgSettings.payRuns.current").assertTextEquals("Couldn't load the rules — try again")
    }

    @Test fun aSetPeriodShowsItsDaysAndItsPayDay() {
        val recurring = payRunsBase.copy(payRuns = payRunsBase.payRuns!!.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date"))
        rule.setContent {
            OrgSettingsEditContent(OrgSection.PayRuns, settings.copy(edit = recurring), payRunsState.copy(payRunWeek = weekWords), OrgEditActions(), onBack = {})
        }
        rule.onNodeWithTag("orgSettings.payRuns.mode.recurring_timeframe").assertIsSelected()
        rule.onNodeWithTag("orgSettings.payRuns.start").assertExists()
        rule.onNodeWithTag("orgSettings.payRuns.week").assertTextEquals(weekWords)
        rule.onNodeWithTag("orgSettings.payRuns.run.0.start").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.payRuns.page").performScrollToNode(hasTestTag("orgSettings.payRuns.payDay"))
        rule.onNodeWithTag("orgSettings.payRuns.payDay").assertExists()
        rule.onNodeWithTag("orgSettings.payRuns.payDate.0").assertDoesNotExist()
    }

    @Test fun whileSavingTheModeCannotBeChosen() {
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.PayRuns, settings.copy(edit = payRunsBase), payRunsState.copy(saving = us.projectplanner.android.data.OrgSettingsSave.PayRuns),
                OrgEditActions(), onBack = {},
            )
        }
        rule.onNodeWithTag("orgSettings.payRuns.mode.recurring_timeframe").assertIsNotEnabled()
    }

    @Test fun howYouRunPayFitsEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(
            OrgSection.PayRuns, settings.copy(edit = payRunsBase),
            payRunsState.copy(payRunGlance = PayRunGlance.Current("Mon 29 Dec – Sun 4 Jan · paid Fri 9 Jan")), OrgEditActions(), onBack = {},
        )
    }) { _ ->
        rule.onNodeWithTag("orgSettings.payRuns.current").assertUsable()
        rule.assertTextsNotCut("orgSettings.payRuns.current")
        // At the largest text the two ways start below the fold, so the list has not drawn them yet.
        rule.onNodeWithTag("orgSettings.payRuns.page").performScrollToNode(hasTestTag("orgSettings.payRuns.mode.date_ranges"))
        rule.onNodeWithTag("orgSettings.payRuns.mode.date_ranges").assertUsable()
        rule.assertTextsNotCut("orgSettings.payRuns.mode.date_ranges")
        rule.onNodeWithTag("orgSettings.payRuns.page").performScrollToNode(hasTestTag("orgSettings.payRuns.mode.recurring_timeframe"))
        rule.onNodeWithTag("orgSettings.payRuns.mode.recurring_timeframe").assertUsable()
        rule.assertTextsNotCut("orgSettings.payRuns.mode.recurring_timeframe")
    }

    // MARK: Payment runs: the iPhone's steps, menus and PAYE card (A76)

    private fun payPage(edit: OrgEditState = payRunsState, runs: PayRunsDraft = payRunsBase.payRuns!!, view: PayRunsView = settings.payRuns, actions: OrgEditActions = OrgEditActions()): @Composable () -> Unit = {
        OrgSettingsEditContent(OrgSection.PayRuns, settings.copy(edit = payRunsBase.copy(payRuns = runs), payRuns = view), edit, actions, onBack = {})
    }

    /** iOS `numberedStep` 1 to 7: each title with what it is for; step 5's words are the rulebook's. */
    @Test fun everyStepSaysWhatItIsFor() {
        var runs by mutableStateOf(payRunsBase.payRuns!!)
        rule.setContent { payPage(runs = runs)() }
        fun step(n: Int, vararg words: String) {
            scrollPay("orgSettings.payRuns.step.$n")
            rule.onNodeWithTag("orgSettings.payRuns.step.$n").assertTextEquals("$n", *words)
        }
        step(1, "How you run pay", "Pick how your pay periods are set up.")
        step(2, "Pay periods", "Both runs together must cover days 1–31 with no gaps or overlaps, e.g. run 1: 1–15, run 2: 16–31.")
        step(3, "Pay day", "When operatives are paid for each run.")
        step(4, "Timesheet reminders", "One reminder per payment run. Changing the payment day refreshes these times unless you have customised that row.")
        step(5, payChoices.reminder.label, payChoices.reminder.help)
        step(6, "Note to operatives", "Shown on operative timesheet pages. Add anything specific, e.g. submit price work by Thursday.")
        step(7, "PAYE payday", PAYE_HELP)
        runs = runs.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date")
        step(2, "Pay periods", "The working week each payment covers.")
    }

    /** iOS `paymentRunRangeRow` / `monthDayMenuRow`: the days are picked from a menu, never typed. */
    @Test fun theDaysOfARunAndOfAPaymentArePickedFromAMenu() {
        val drafts = mutableListOf<PayRunsDraft>()
        val dates = mutableListOf<Pair<Int, String>>()
        val runs = payRunsBase.payRuns!!.copy(paymentDates = listOf("20", ""))
        rule.setContent(payPage(runs = runs, actions = OrgEditActions(payRuns = { drafts += it }, paymentDate = { i, day -> dates += i to day })))
        scrollPay("orgSettings.payRuns.run.1.end")
        rule.onNodeWithTag("orgSettings.payRuns.run.0.end").assertTextEquals("End day", "15th").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.run.0.end.14").performScrollTo().assertTextEquals("14th").performClick()
        assertEquals(listOf("1" to "14", "16" to "31"), drafts.single().ranges)
        scrollPay("orgSettings.payRuns.payDate.1")
        rule.onNodeWithTag("orgSettings.payRuns.payDate.0").assertTextEquals("Payment date 1", "20th")
        rule.onNodeWithTag("orgSettings.payRuns.payDate.1").assertTextEquals("Payment date 2", "Select").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.payDate.1.5").performScrollTo().performClick()
        assertEquals(listOf(1 to "5"), dates)
    }

    @Test fun aWeeklyPayDayReadsEveryFriday() {
        val picked = mutableListOf<String>()
        val weekly = payRunsBase.payRuns!!.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date")
        rule.setContent(payPage(runs = weekly, actions = OrgEditActions(recurringPayDay = { picked += it })))
        scrollPay("orgSettings.payRuns.payDay")
        rule.onNodeWithTag("orgSettings.payRuns.payDay").assertTextEquals("Recurring payment date", "Every Friday").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.payDay.thursday").assertTextEquals("Every Thursday").performClick()
        assertEquals(listOf("thursday"), picked)
    }

    /** iOS `paymentDateModePicker`: both choices show; the one the run mode does not use cannot be picked. */
    @Test fun stepThreeOffersThePaymentDateTheRunModeUses() {
        val picked = mutableListOf<String>()
        var runs by mutableStateOf(payRunsBase.payRuns!!.copy(payDateMode = "recurring_date"))
        rule.setContent { payPage(runs = runs, actions = OrgEditActions(payDateMode = { picked += it }))() }
        val specific = "orgSettings.payRuns.dateMode.specific_dates"
        val recurring = "orgSettings.payRuns.dateMode.recurring_date"
        scrollPay(specific)
        rule.onNodeWithTag(recurring).assertIsNamedRadioButton("Recurring payment date").assertIsNotEnabled()
        rule.onNodeWithTag(specific).assertIsNamedRadioButton("Set payment date/s").assertIsNotSelected().performClick()
        assertEquals(listOf("specific_dates"), picked)
        rule.runOnIdle { runs = payRunsBase.payRuns!!.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date") }
        scrollPay(specific)
        rule.onNodeWithTag(specific).assertIsNotEnabled()
        rule.onNodeWithTag(recurring).assertIsEnabled().assertIsSelected()
    }

    /** iOS `lineManagerReminderSection`: the days, the rulebook's summary and its note to admins. */
    @Test fun theReminderCardHasTheRulebooksWords() {
        rule.setContent(payPage(payRunsState.copy(reminderSummary = "Sent at 08:00, 2 days before payday.")))
        scrollPay("orgSettings.payRuns.reminderNote")
        rule.onNodeWithTag("orgSettings.payRuns.reminder").assertTextEquals("Days before payday", "2 days")
        rule.onNodeWithTag("orgSettings.payRuns.reminderSummary").assertTextEquals("Sent at 08:00, 2 days before payday.")
        rule.onNodeWithTag("orgSettings.payRuns.reminderNote").assertTextEquals(payChoices.reminder.adminNote)
    }

    /** iOS `payePaydaySection`: the banner while none is set, a tap on a day, and the way back until Save. */
    @Test fun aPaydayIsPickedOnTheGridAndCanBeDropped() {
        val saved = payRunsBase.payRuns!!.copy(payePayday = "25")
        var edit by mutableStateOf(payRunsState)
        var runs by mutableStateOf(payRunsBase.payRuns!!)
        var view by mutableStateOf(settings.payRuns.copy(payeBanner = PAYE_BANNER))
        rule.setContent { payPage(edit, runs, view, OrgEditActions(payRuns = { edit = edit.copy(payRuns = it) }))() }
        scrollPay("orgSettings.payRuns.paye")
        rule.onNodeWithTag("orgSettings.payRuns.paye.banner").assertTextEquals(PAYE_BANNER)
        rule.onNodeWithTag("orgSettings.payRuns.paye.payrun").assertTextEquals("No PAYE payday set.")
        rule.onNodeWithTag("orgSettings.payRuns.paye").assertTextEquals("Set PAYE payday", "Not set")
        rule.onNodeWithTag("orgSettings.payRuns.paye.next").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.payRuns.paye.28").performScrollTo().assertIsNotSelected().performClick()
        rule.onNodeWithTag("orgSettings.payRuns.paye.28").assertIsSelected()
        rule.onNodeWithTag("orgSettings.payRuns.paye").assertTextEquals("Set PAYE payday", "Day 28")
        rule.onNodeWithTag("orgSettings.payRuns.paye.next").performScrollTo().assertTextEquals("Press Save to apply it from the next PAYE payrun.")
        rule.onNodeWithTag("orgSettings.payRuns.paye.drop").performScrollTo().assertTextEquals("Clear — leave Not set").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.paye").assertTextEquals("Set PAYE payday", "Not set")

        rule.runOnIdle { runs = saved; edit = payRunsState; view = settings.payRuns.copy(paye = "PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec") }
        rule.onNodeWithTag("orgSettings.payRuns.paye.banner").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.payRuns.paye.payrun").assertTextEquals("PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec")
        rule.onNodeWithTag("orgSettings.payRuns.paye.25").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("orgSettings.payRuns.paye.1").performScrollTo().performClick()
        rule.onNodeWithTag("orgSettings.payRuns.paye.drop").performScrollTo().assertTextEquals("Keep Day 25").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.paye.drop").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.payRuns.paye.25").assertIsSelected()
    }

    /** The month strip from a letter for each day, as `paymentRunMonthCoverage` answers (its real answers: OrganisationSettingsRulesTest). */
    private fun strip(days: String, text: String, complete: Boolean = false) = PayRunStrip.Days(
        PaymentRunCoverage(days.mapIndexed { i, c -> PaymentRunDay(i + 1, mapOf('1' to "one", '2' to "two", 'b' to "both", '-' to "none").getValue(c)) }, text, complete),
    )
    private val wholeMonth = strip("1111111111111112222222222222222", "✓ Every day covered once", complete = true)
    private val brokenMonth = strip("11111111bb2222222222-----------", "11 days not covered · 2 days in both runs")

    /** iOS `PaymentRunMonthStrip`: each day in its run's colour, then the rulebook's words, which TalkBack reads instead of the days. */
    @Test fun theMonthStripShowsWhichRunEachDayIsIn() {
        var edit by mutableStateOf(payRunsState.copy(payRunStrip = wholeMonth))
        rule.setContent { payPage(edit)() }
        fun day(name: String) = rule.onNodeWithTag("orgSettings.payRuns.strip.$name", useUnmergedTree = true)
        // Above the number, which stands in the middle.
        fun fill(name: String): Color = day(name).captureToImage().toPixelMap().let { it[it.width / 2, it.height / 8] }
        scrollPay("orgSettings.payRuns.strip.text")
        rule.onNodeWithTag("orgSettings.payRuns.strip.text").assertTextEquals("✓ Every day covered once")
        for (name in listOf("1.one", "15.one", "16.two", "31.two")) day(name).assertExists()
        rule.onNodeWithTag("orgSettings.payRuns.strip.1.one").assertDoesNotExist()

        rule.runOnIdle { edit = edit.copy(payRunStrip = brokenMonth) }
        scrollPay("orgSettings.payRuns.strip.text")
        rule.onNodeWithTag("orgSettings.payRuns.strip.text").assertTextEquals("11 days not covered · 2 days in both runs")
        for (name in listOf("9.both", "10.both", "20.two", "21.none", "31.none")) day(name).assertExists()
        assertEquals("one run, one colour", fill("1.one"), fill("8.one"))
        assertEquals("a colour for each of run 1, run 2 and both", 3, setOf(fill("8.one"), fill("9.both"), fill("11.two")).size)
    }

    /** No answer yet, none at all, and a weekly run: the days stay usable, and an old strip never stands under a week. */
    @Test fun withoutAStripTheRunsAreStillPicked() {
        var edit by mutableStateOf(payRunsState)
        var runs by mutableStateOf(payRunsBase.payRuns!!)
        rule.setContent { payPage(edit, runs)() }
        scrollPay("orgSettings.payRuns.run.1")
        rule.onNodeWithTag("orgSettings.payRuns.strip").assertDoesNotExist()
        rule.runOnIdle { edit = edit.copy(payRunStrip = PayRunStrip.RulesUnavailable) }
        scrollPay("orgSettings.payRuns.strip.noRules")
        rule.onNodeWithTag("orgSettings.payRuns.strip.noRules").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("orgSettings.payRuns.run.1.end").assertIsEnabled()
        rule.runOnIdle { edit = edit.copy(payRunStrip = wholeMonth); runs = runs.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date") }
        scrollPay("orgSettings.payRuns.end")
        rule.onNodeWithTag("orgSettings.payRuns.strip").assertDoesNotExist()
    }

    /** iOS `payePaydaySection`: a change still to start under the payrun, and what a late payday means in a short month. */
    @Test fun aPaydayToComeAndAShortMonthAreSaid() {
        var edit by mutableStateOf(payRunsState)
        var runs by mutableStateOf(payRunsBase.payRuns!!.copy(payePayday = "25"))
        var view by mutableStateOf(settings.payRuns.copy(paye = "PAYE payrun: 17 Nov – 16 Dec · paid 16 Dec", payePending = PaydayPending("25th", "17 Dec")))
        rule.setContent { payPage(edit, runs, view, OrgEditActions(payRuns = { edit = edit.copy(payRuns = it) }))() }
        scrollPay("orgSettings.payRuns.paye")
        rule.onNodeWithTag("orgSettings.payRuns.paye.pending").assertTextEquals("Changes to the 25th from 17 Dec.")
        rule.onNodeWithTag("orgSettings.payRuns.paye.shortMonths").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.payRuns.paye.31").performScrollTo().performClick()
        rule.onNodeWithTag("orgSettings.payRuns.paye.shortMonths").performScrollTo().assertTextEquals(SHORT_MONTHS)
        rule.onNodeWithTag("orgSettings.payRuns.paye.28").performScrollTo().performClick()
        rule.onNodeWithTag("orgSettings.payRuns.paye.shortMonths").assertDoesNotExist()
        // A saved payday has the line too, with nothing to save.
        rule.runOnIdle { edit = payRunsState; runs = runs.copy(payePayday = "31"); view = view.copy(payePending = null) }
        rule.onNodeWithTag("orgSettings.payRuns.paye.pending").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.payRuns.paye.shortMonths").performScrollTo().assertTextEquals(SHORT_MONTHS)
        rule.onNodeWithTag("orgSettings.payRuns.paye.next").assertDoesNotExist()
    }

    /** iOS `inlineValidationError`: said while the choices are changed, and only until a save has said something itself. */
    @Test fun whatStopsASaveIsSaidOnThePage() {
        val refused = "Payment run 2 must end on day 31 so all days of the month are covered."
        var edit by mutableStateOf(payRunsState.copy(payRunCheck = PayRunCheck.Refused(refused)))
        rule.setContent { payPage(edit)() }
        scrollPay("orgSettings.payRuns.check")
        // TalkBack reads the words out when they come or change.
        val readOut = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        rule.onNodeWithTag("orgSettings.payRuns.check").assertTextEquals(refused).assert(readOut)
        rule.runOnIdle { edit = edit.copy(payRunCheck = PayRunCheck.RulesUnavailable) }
        rule.onNodeWithTag("orgSettings.payRuns.check").assertTextEquals("Couldn't load the rules — try again").assert(readOut)
        rule.runOnIdle { edit = edit.copy(notes = mapOf(OrgSettingsSave.PayRuns to OrgNote.Failed(refused))) }
        rule.onNodeWithTag("orgSettings.payRuns.check").assertDoesNotExist()
    }

    /** No choices or words from the rulebook: every card that needs them says so, and nothing is guessed. */
    @Test fun withoutTheRulebooksChoicesTheCardsSaySo() {
        rule.setContent(payPage(payRunsState.copy(payChoices = null)))
        for (card in listOf("periods", "payDay", "reminder", "paye")) {
            scrollPay("orgSettings.payRuns.$card.noRules")
            rule.onNodeWithTag("orgSettings.payRuns.$card.noRules").assertTextEquals("Couldn't load the rules — try again")
        }
    }

    @Test fun thePaymentRunsPageFitsEveryPhone() = rule.showUnderEachCondition(content = {
        payPage(
            payRunsState.copy(
                payRuns = payRunsBase.payRuns!!.copy(payePayday = "31"), payRunStrip = brokenMonth, payRunGlance = PayRunGlance.Current("Wed 16 Dec – Thu 31 Dec · paid Wed 20 Jan", runLines),
                reminderSummary = "Sent at 08:00, 2 days before payday.", payRunCheck = PayRunCheck.Refused("Payment runs must not overlap — run 2 should start the day after run 1 ends (e.g. 1–15 then 16–31)."),
            ),
            view = settings.payRuns.copy(payeBanner = PAYE_BANNER, paye = "PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec", payePending = PaydayPending("31st", "26 Dec")),
        )()
    }) {
        val steps = (1..7).map { "step.$it" }
        for (part in steps + listOf("glance.0", "glance.1", "current", "run.0", "run.1", "strip", "strip.text", "payDate.0", "reminder", "reminderSummary", "reminderNote", "paye", "paye.banner", "paye.payrun", "paye.pending", "paye.1", "paye.28", "paye.31", "paye.drop", "paye.shortMonths", "paye.next", "check")) {
            val tag = "orgSettings.payRuns.$part"
            scrollPay(tag)
            rule.onNodeWithTag(tag).assertUsable()
            rule.assertTextsNotCut(tag)
        }
        for (box in listOf("run.0.start", "run.0.end", "dateMode", "dateMode.specific_dates", "payDate.1")) {
            scrollPay("orgSettings.payRuns.$box")
            rule.onNodeWithTag("orgSettings.payRuns.$box").assertUsable()
        }
    }

    @Test fun aWeeklyRunsRowsFitEveryPhone() = rule.showUnderEachCondition(content = {
        payPage(payRunsState.copy(payRunWeek = weekWords, payRunGlance = PayRunGlance.Current("Wed 23 Dec – Wed 30 Dec · paid Wed 6 Jan", weekLines)), payRunsBase.payRuns!!.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date", recurringStart = "wednesday", recurringEnd = "wednesday", recurringPayDay = "wednesday"))()
    }) {
        for (row in listOf("glance.0", "glance.1", "start", "end", "week", "payDay")) {
            scrollPay("orgSettings.payRuns.$row")
            rule.onNodeWithTag("orgSettings.payRuns.$row").assertUsable()
            rule.assertTextsNotCut("orgSettings.payRuns.$row")
        }
    }

    // MARK: Annual leave and the cut-off time (A73, A75)

    private val leaveBase = warningsBase.copy(
        cutOff = CutOffDraft(on = true, minutes = 14 * 60),
        leave = LeaveDefaultsBase(
            LeaveDefaultsDraft("28", 1, 12, carriesOver = true, maxCarry = "", regionId = "GB-ENG-WLS"),
            regions = listOf(OrgChoice("GB-ENG-WLS", "England & Wales"), OrgChoice("GB-SCT", "Scotland")), savedRegionTitle = "England & Wales", suggestedMaxCarry = "5",
        ),
    )

    /**
     * iOS `SettingsStickySaveBar`: what Save does, above it, until something is changed; then that it would be lost; and
     * "Saving…" on the button. Not while the server has not answered (the page's amber note says that), and not on
     * Working hours and Currency, whose Save on the iPhone is their own.
     */
    @Test fun theBarSaysWhatSaveDoesAsIos() {
        val base = leaveBase.copy(payRuns = payRunsBase.payRuns)
        val clean = payRunsState.copy(warningsPreview = warningsPreview)
        val changed = mapOf(
            OrgSection.Company to clean.copy(company = base.company.copy(name = "Acme Two")),
            OrgSection.Schedule to clean.copy(schedule = base.scheduleOptions.copy(customItems = listOf("Yard"))),
            OrgSection.CutOff to clean.copy(cutOff = base.cutOff.copy(saturday = true)),
            OrgSection.PayRuns to clean.copy(payRuns = base.payRuns!!.copy(note = "Send price work by Thursday")),
            OrgSection.Warnings to clean.copy(warnings = base.warnings!!.copy(days = 14)),
            OrgSection.Leave to clean.copy(leave = base.leave!!.draft.copy(days = "30")),
        )
        var shown by mutableStateOf(OrgSection.Company to clean)
        rule.setContent {
            val (section, edit) = shown
            androidx.compose.runtime.key(section) { OrgSettingsEditContent(section, settings.copy(edit = base), edit, OrgEditActions(), onBack = {}) }
        }
        for ((section, edit) in changed) {
            val save = "orgSettings.${section.id}.save"
            rule.runOnIdle { shown = section to clean }
            rule.onNodeWithTag("$save.sentence").assertTextEquals("Changes are only saved when you press Save.")
            rule.runOnIdle { shown = section to edit }
            rule.onNodeWithTag("$save.sentence").assertTextEquals("Save your changes, or they will be lost if you leave.")
            rule.runOnIdle { shown = section to edit.copy(saving = section.save) }
            rule.onNodeWithTag(save).assertTextEquals("Saving…")
            rule.runOnIdle { shown = section to edit.copy(saving = section.save, notes = mapOf(section.save to OrgNote.WaitingForServer(red = false))) }
            rule.onNodeWithTag("$save.sentence").assertDoesNotExist()
        }
        for (section in listOf(OrgSection.Hours, OrgSection.Currency)) {
            rule.runOnIdle { shown = section to clean }
            rule.onNodeWithTag("orgSettings.${section.id}.save.sentence").assertDoesNotExist()
        }
    }

    /** iOS `MyScheduleGeneralOptionsView`: "Schedule options were not saved." and why; what was added stays. */
    @Test fun refusedScheduleOptionsSaySoAndKeepWhatWasAdded() {
        val edit = OrgEditState(mayEdit = true, schedule = leaveBase.scheduleOptions.copy(customItems = listOf("Yard")), notes = mapOf(OrgSettingsSave.Schedule to OrgNote.Failed("No signal")))
        rule.showUnderEachCondition(content = {
            OrgSettingsEditContent(OrgSection.Schedule, settings.copy(edit = leaveBase), edit, OrgEditActions(), onBack = {})
        }) { _ ->
            rule.onNodeWithTag("orgSettings.schedule.note").assertIsDisplayed().assertTextEquals("Schedule options were not saved. No signal").assertTextNotCut()
            rule.onNodeWithTag("orgSettings.schedule.save.sentence").assertTextNotCut()
            rule.onNodeWithTag("orgSettings.schedule.page").performScrollToNode(hasText("Yard"))
        }
    }

    /** Known issue #942: these pages say nothing once saved, as the iPhone's; a refused save still gives its reason. */
    @Test fun aSavedPageOnlyGreysItsSave() {
        var section by mutableStateOf(OrgSection.Leave)
        var note by mutableStateOf<OrgNote>(OrgNote.Saved)
        rule.setContent {
            OrgSettingsEditContent(section, settings.copy(edit = leaveBase), OrgEditState(mayEdit = true, notes = mapOf(section.save to note)), OrgEditActions(), onBack = {})
        }
        for (page in listOf(OrgSection.Leave, OrgSection.CutOff, OrgSection.Schedule)) {
            section = page
            note = OrgNote.Saved
            rule.waitForIdle()
            rule.onNodeWithTag("orgSettings.${page.id}.save").assertIsNotEnabled()
            repeat(4) { rule.onNodeWithTag("orgSettings.${page.id}.page").performTouchInput { swipeUp() } }
            rule.onNodeWithTag("orgSettings.${page.id}.note").assertDoesNotExist()
            note = OrgNote.NotAllowed
            rule.waitForIdle()
            // Over Save, so also from the top of the page.
            repeat(4) { rule.onNodeWithTag("orgSettings.${page.id}.page").performTouchInput { swipeDown() } }
            rule.onNodeWithTag("orgSettings.${page.id}.note").assertIsDisplayed()
        }
    }

    /** Known issue #880 (c), iOS `HStack`: "Starts" and "Ends" beside each other; under each other where large text needs the width. */
    @Test fun theLeaveYearsMonthsStandSideBySide() {
        rule.showUnderEachCondition(content = {
            OrgSettingsEditContent(OrgSection.Leave, settings.copy(edit = leaveBase), OrgEditState(mayEdit = true), OrgEditActions(), onBack = {})
        }) { condition ->
            scrollLeave("orgSettings.leave.start")
            scrollLeave("orgSettings.leave.end")
            val (start, end) = listOf("start", "end").map { rule.onNodeWithTag("orgSettings.leave.$it").assertUsable().fetchSemanticsNode().boundsInRoot }
            rule.assertTextsNotCut("orgSettings.leave.start")
            rule.assertTextsNotCut("orgSettings.leave.end")
            if (condition.fontScale > 1.3f) assertTrue("one under the other", end.top >= start.bottom)
            else assertTrue("side by side", end.left >= start.right && end.top == start.top)
        }
    }

    /** Known issue #963 (2): a row that is only a line has no "—" at its end. */
    @Test fun aReadOnlyLineHasNoDash() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Currency, AccountLoad.Ready(settings), onBack = {}) }
        rule.onNodeWithTag("orgSettings.currency.option").assertIsDisplayed()
        rule.onNodeWithText("—", useUnmergedTree = true).assertDoesNotExist()
    }

    private fun scrollLeave(tag: String) = rule.onNodeWithTag("orgSettings.leave.page").performScrollToNode(hasTestTag(tag))

    @Test fun anAdminEditsTheLeaveDefaultsAsIos() {
        val admin = settings.copy(edit = leaveBase)
        assertEquals(true, editable(OrgSection.Leave, admin, OrgEditState(mayEdit = true)))
        assertEquals(false, editable(OrgSection.Leave, settings.copy(edit = leaveBase.copy(leave = null)), OrgEditState(mayEdit = true)))
        val drafts = mutableListOf<LeaveDefaultsDraft>()
        val months = mutableListOf<String>()
        rule.setContentWithoutKeyboard {
            OrgSettingsEditContent(
                OrgSection.Leave, admin, OrgEditState(mayEdit = true),
                OrgEditActions(leave = { drafts += it }, leaveStart = { months += "start $it" }, leaveEnd = { months += "end $it" }), onBack = {},
            )
        }
        rule.onNodeWithText("Applied when adding new manager / operative users.").assertExists()
        rule.onNodeWithTag("orgSettings.leave.days").performTextReplacement("27.5")
        assertEquals("27.5", drafts.last().days)
        scrollLeave("orgSettings.leave.start")
        rule.onNodeWithTag("orgSettings.leave.start").performClick()
        rule.onNodeWithTag("orgSettings.leave.start.4").performClick()
        scrollLeave("orgSettings.leave.end")
        rule.onNodeWithTag("orgSettings.leave.end").performClick()
        rule.onNodeWithTag("orgSettings.leave.end.3").performClick()
        assertEquals(listOf("start 4", "end 3"), months)
        scrollLeave("orgSettings.leave.year")
        rule.onNodeWithText("Leave year: 1 January – end of December").assertIsDisplayed()
        scrollLeave("orgSettings.leave.carryMax")
        rule.onNodeWithTag("orgSettings.leave.carry").performClick()
        assertEquals(false, drafts.last().carriesOver)
        scrollLeave("orgSettings.leave.regionCurrent")
        rule.onNodeWithText("Syncs with the web app and applies organisation-wide.").assertExists()
        rule.onNodeWithText("Currently set to England & Wales").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.leave.region").performClick()
        rule.onNodeWithTag("orgSettings.leave.region.GB-SCT").performClick()
        assertEquals("GB-SCT", drafts.last().regionId)
    }

    /** iOS `TextField("e.g. 25")` with "days" after it, and the usual limit in the empty "Most days carried over" box. */
    @Test fun theLeaveBoxesShowTheirExamplesAndDays() {
        var draft by mutableStateOf(leaveBase.leave!!.draft)
        rule.setContentWithoutKeyboard {
            OrgSettingsEditContent(OrgSection.Leave, settings.copy(edit = leaveBase), OrgEditState(mayEdit = true, leave = draft), OrgEditActions(leave = { draft = it }), onBack = {})
        }
        scrollLeave("orgSettings.leave.days")
        rule.onNodeWithText("days", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.leave.days").performTextReplacement("")
        rule.onNodeWithTag("orgSettings.leave.days").performClick()
        rule.onNodeWithText("e.g. 25", useUnmergedTree = true).assertIsDisplayed()
        scrollLeave("orgSettings.leave.carryMax")
        rule.onNodeWithTag("orgSettings.leave.carryMax").performClick()
        rule.onNodeWithText("5", useUnmergedTree = true).assertIsDisplayed()
    }

    /**
     * The limit was blank, 5 is typed, somebody else saves 3 and the 5 is deleted: the box stays blank for the next key, and shows
     * the 3 once it is left.
     */
    @Test fun aBoxTypedBackTakesNoOtherWordsWhileItIsTypedIn() {
        val opened = leaveBase.leave!!.draft
        var stored by mutableStateOf(opened)
        var draft by mutableStateOf<LeaveDefaultsDraft?>(null)
        val limits = mutableListOf<String>()
        rule.setContentWithoutKeyboard {
            OrgSettingsEditContent(
                OrgSection.Leave, settings.copy(edit = leaveBase.copy(leave = leaveBase.leave!!.copy(draft = stored))), OrgEditState(mayEdit = true, leave = draft),
                // As the editor does: back to what it was opened with, there is no draft and the page has what is stored.
                OrgEditActions(leave = { limits += it.maxCarry; draft = it.takeIf { typed -> typed.maxCarry != opened.maxCarry } }), onBack = {},
            )
        }
        scrollLeave("orgSettings.leave.carryMax")
        val box = rule.onNodeWithTag("orgSettings.leave.carryMax")
        box.requestFocus()
        box.performTextInput("5")
        rule.runOnIdle { stored = opened.copy(maxCarry = "3") }
        box.performTextReplacement("")
        rule.waitForIdle()
        box.performTextInput("7")
        assertEquals(listOf("5", "", "7"), limits)
        box.performTextReplacement("")
        scrollLeave("orgSettings.leave.days")
        rule.onNodeWithTag("orgSettings.leave.days").requestFocus()
        scrollLeave("orgSettings.leave.carryMax")
        box.assertTextContains("3")
    }

    /** The rulebook's sentence for days it refuses (P678), whole on every phone, with what was typed still in the box. */
    @Test fun leaveDaysThatAreRefusedAreExplained() {
        val refused = "Enter a valid annual leave allowance (a positive number of days, up to 365)."
        val edit = OrgEditState(mayEdit = true, leave = leaveBase.leave!!.draft.copy(days = "400"), notes = mapOf(OrgSettingsSave.Leave to OrgNote.Failed(refused)))
        rule.showUnderEachCondition(content = {
            OrgSettingsEditContent(OrgSection.Leave, settings.copy(edit = leaveBase), edit, OrgEditActions(), onBack = {})
        }) {
            // Over Save, which stays: in sight beside the box it is about.
            rule.onNodeWithText(refused).assertIsDisplayed().assertTextNotCut()
            scrollLeave("orgSettings.leave.days")
            rule.onNodeWithTag("orgSettings.leave.days").assertTextContains("400")
        }
    }

    @Test fun theLeaveDefaultsFitEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(OrgSection.Leave, settings.copy(edit = leaveBase), OrgEditState(mayEdit = true), OrgEditActions(), onBack = {})
    }) {
        listOf("days", "start", "end", "carry", "carryMax", "region").forEach { name ->
            scrollLeave("orgSettings.leave.$name")
            rule.onNodeWithTag("orgSettings.leave.$name").assertUsable()
            if (name in listOf("start", "end", "region")) rule.assertTextsNotCut("orgSettings.leave.$name")
        }
    }

    @Test fun theCutOffPageFitsEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(
            OrgSection.CutOff, settings.copy(edit = leaveBase), OrgEditState(mayEdit = true, cutOffTimes = listOf(OrgChoice("840", "14:00"))), OrgEditActions(), onBack = {},
        )
    }) {
        listOf("toggle", "time", "footer", "saturday", "sunday").forEach { name ->
            val tag = "orgSettings.cutOff.$name"
            rule.onNodeWithTag("orgSettings.cutOff.page").performScrollToNode(hasTestTag(tag))
            if (name == "footer") rule.onNodeWithTag(tag).assertIsDisplayed() else rule.onNodeWithTag(tag).assertUsable()
            rule.assertTextsNotCut(tag)
        }
    }

    @Test fun theScheduleOptionsFitEveryPhone() = rule.showUnderEachCondition(content = {
        val options = ScheduleOptionsDraft(customItems = listOf("Collecting materials from the yard"))
        OrgSettingsEditContent(OrgSection.Schedule, settings.copy(edit = leaveBase.copy(scheduleOptions = options)), OrgEditState(mayEdit = true), OrgEditActions(), onBack = {})
    }) {
        rule.onNodeWithTag("orgSettings.schedule.addItem").assertUsable()
        listOf("intro", "office", "wfh", "siteSurvey", "custom.0", "custom.0.remove").forEach { name ->
            val tag = "orgSettings.schedule.$name"
            rule.onNodeWithTag("orgSettings.schedule.page").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).assertUsable()
            if (name != "custom.0.remove") rule.assertTextsNotCut(tag)
        }
    }

    /** The iPhone's knob is white in dark mode too; Material's own is black. */
    @Test fun aSwitchThatIsOnHasAWhiteKnobInDarkMode() = rule.showUnderEachCondition(PhoneCondition.entries.filter { it.dark }, content = {
        OrgSettingsEditContent(OrgSection.Schedule, settings.copy(edit = leaveBase), OrgEditState(mayEdit = true), OrgEditActions(), onBack = {})
    }) {
        rule.onNodeWithTag("orgSettings.schedule.page").performScrollToNode(hasTestTag("orgSettings.schedule.office"))
        val row = rule.onNodeWithTag("orgSettings.schedule.office").captureToImage()
        val pixels = row.toPixelMap()
        // The knob is 24 across, at the end of the switch, which ends 16 from the row's end.
        val dp = rule.activity.resources.displayMetrics.density
        assertEquals(Color.White, pixels[(row.width - (16 + 16) * dp).toInt(), row.height / 2])
    }

    /** iOS `MyScheduleGeneralOptionsView`: "+" opens "Add My Schedule Item"; Cancel forgets the name, Add hands it over. */
    @Test fun aScheduleItemIsAddedThroughThePopUp() {
        var state by mutableStateOf(OrgEditState(mayEdit = true))
        var added = 0
        rule.setContentWithoutKeyboard {
            OrgSettingsEditContent(
                OrgSection.Schedule, settings.copy(edit = leaveBase), state,
                OrgEditActions(newItem = { state = state.copy(newItem = it) }, addItem = { added++ }), onBack = {},
            )
        }
        rule.onNodeWithText("My Schedule: Add or remove admin/manager", substring = true).assertIsDisplayed()
        rule.onNodeWithText("CUSTOM ITEMS").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.schedule.newItem").assertDoesNotExist()
        rule.onNodeWithTag("orgSettings.schedule.addItem").performClick()
        rule.onNodeWithText("Create an extra booking option for admin/manager My Schedule.").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.schedule.add").assertIsNotEnabled()
        rule.onNodeWithTag("orgSettings.schedule.newItem").performTextReplacement("Yard")
        rule.onNodeWithTag("orgSettings.schedule.addItemCancel").performClick()
        assertEquals("", state.newItem)
        assertEquals(0, added)
        rule.onNodeWithTag("orgSettings.schedule.addItem").performClick()
        rule.onNodeWithTag("orgSettings.schedule.newItem").performTextReplacement("Training")
        rule.onNodeWithTag("orgSettings.schedule.add").performClick()
        assertEquals(1, added)
        assertEquals("Training", state.newItem)
        rule.onNodeWithTag("orgSettings.schedule.newItem").assertDoesNotExist()
    }

    @Test fun theCutOffTimeIsChosenFromTheList() {
        val drafts = mutableListOf<CutOffDraft>()
        val edit = OrgEditState(mayEdit = true, cutOffTimes = listOf(OrgChoice("570", "09:30"), OrgChoice("840", "14:00")))
        var state by mutableStateOf(edit)
        rule.setContent { OrgSettingsEditContent(OrgSection.CutOff, settings.copy(edit = leaveBase), state, OrgEditActions(cutOff = { drafts += it }), onBack = {}) }
        rule.onNodeWithText("Managers are reminded daily at 14:00").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.cutOff.saturday").assertTextEquals("Include Saturday", "Send the reminder on Saturdays")
        rule.onNodeWithTag("orgSettings.cutOff.sunday").assertTextEquals("Include Sunday", "Send the reminder on Sundays")
        rule.onNodeWithTag("orgSettings.cutOff.time").performClick()
        rule.onNodeWithTag("orgSettings.cutOff.time.570").performClick()
        assertEquals(CutOffDraft(on = true, minutes = 570), drafts.single())
        state = edit.copy(cutOff = drafts.single())
        rule.onNodeWithText("Managers are reminded daily at 09:30").assertIsDisplayed()
        // Off, there is nothing to choose.
        state = edit.copy(cutOff = CutOffDraft(on = false, minutes = 840))
        rule.onNodeWithTag("orgSettings.cutOff.time").assertIsNotEnabled()
        rule.onNodeWithTag("orgSettings.cutOff.saturday").assertIsNotEnabled()
        rule.onNodeWithText("Turn on the notification to choose a time").assertIsDisplayed()
    }

    // MARK: Timesheet reminders (A76)

    private val deadlineRows = listOf(
        SheetDeadlineRow("20th", 19, "", 17 * 60, "17:00", 17, "", 8 * 60, "08:00", customised = true, preview = "Timesheets need to be submitted by close of play on the 19th for payment on the 20th."),
        SheetDeadlineRow(null, 0, "", 17 * 60, "17:00", 0, "", 8 * 60, "08:00", customised = false, preview = ""),
    )

    private fun scrollPay(tag: String) = rule.onNodeWithTag("orgSettings.payRuns.page").performScrollToNode(hasTestTag(tag))

    @Test fun anAdminSetsTheTimesheetDeadlines() {
        val edits = mutableListOf<Any>()
        val state = payRunsState.copy(deadlines = Answered(deadlineRows), cutOffTimes = listOf(OrgChoice("570", "09:30"), OrgChoice("1020", "17:00")))
        rule.setContent {
            OrgSettingsEditContent(OrgSection.PayRuns, settings.copy(edit = payRunsBase), state, OrgEditActions(deadline = { i, e -> edits += i to e }, deadlineReset = { edits += it }), onBack = {})
        }
        scrollPay("orgSettings.payRuns.deadline.0.preview")
        rule.onNodeWithTag("orgSettings.payRuns.deadline.0.paid").assertTextEquals("Paid on the 20th")
        rule.onNodeWithTag("orgSettings.payRuns.deadline.0.day").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.deadline.0.day.2").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.deadline.0.time").performClick()
        rule.onNodeWithTag("orgSettings.payRuns.deadline.0.time.570").performClick()
        scrollPay("orgSettings.payRuns.deadline.0.reset")
        rule.onNodeWithTag("orgSettings.payRuns.deadline.0.reset").performClick()
        assertEquals(listOf<Any>(0 to SheetDeadlineEdit(deadlineDay = 2), 0 to SheetDeadlineEdit(deadlineMinutes = 570), 0), edits)
        // The second run has no payment date yet: nothing to choose, and why.
        scrollPay("orgSettings.payRuns.deadline.1.day")
        rule.onNodeWithTag("orgSettings.payRuns.deadline.1.day").assertIsNotEnabled()
        rule.onNodeWithTag("orgSettings.payRuns.deadline.1.paid").assertTextEquals("Set a payment date above")
    }

    @Test fun noDeadlineAnswerSaysSo() {
        rule.setContent { OrgSettingsEditContent(OrgSection.PayRuns, settings.copy(edit = payRunsBase), payRunsState.copy(deadlines = Answered(null)), OrgEditActions(), onBack = {}) }
        scrollPay("orgSettings.payRuns.deadlines.empty")
        rule.onNodeWithTag("orgSettings.payRuns.deadlines.empty").assertTextEquals("Couldn't load the rules — try again")
    }

    /** The rulebook's own words (`timesheetSubmissionNoticeCopy`, `monthDayOrdinal`, "Wednesday"), at their longest. */
    private val monthlyDeadlines = deadlineRows.map { row ->
        if (row.paidOn == null) row else row.copy(
            deadlineMinutes = 1005, deadlineTime = "16:45", preview = "Timesheets need to be submitted by 16:45 on the 19th for payment on the 20th.",
        )
    }
    private val weeklyDeadlines = listOf(
        SheetDeadlineRow("Wednesday", 0, "wednesday", 17 * 60, "17:00", 0, "wednesday", 8 * 60, "08:00", customised = true, preview = "Please issue timesheets for the previous payment run by close of play Wednesday, to be paid on Wednesday."),
    )

    private fun deadlinesFit(runs: PayRunsDraft, rows: List<SheetDeadlineRow>) = rule.showUnderEachCondition(content = {
        payPage(payRunsState.copy(deadlines = Answered(rows)), runs)()
    }) {
        rows.forEachIndexed { index, row ->
            val names = listOf("paid", "day", "time", "notifyDay", "notifyTime") + listOfNotNull("preview".takeIf { row.preview.isNotEmpty() }, "reset".takeIf { row.customised })
            for (name in names) {
                val tag = "orgSettings.payRuns.deadline.$index.$name"
                scrollPay(tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun theDeadlinesFitEveryPhone() = deadlinesFit(payRunsBase.payRuns!!, monthlyDeadlines)

    @Test fun theWeeklyDeadlineFitsEveryPhone() = deadlinesFit(payRunsBase.payRuns!!.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date", recurringPayDay = "wednesday"), weeklyDeadlines)

    /** Known issue #792: the working hours history has a Try again under its words. */
    @Test fun aHistoryWithNoAnswerHasATryAgain() {
        var asks = 0
        val none = settings.copy(hours = settings.hours.copy(history = null))
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) { OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(none), onBack = {}, mayEdit = true) }
        }
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.history"))
        rule.onNodeWithTag("orgSettings.hours.history.retry", useUnmergedTree = true).performScrollTo().performClick()
        assertEquals(1, asks)
    }
}

/** The rulebook's `PAYE_PAYDAY_HELP`, `payePaydayShortMonthNote` and `PAYE_PAYDAY_MISSING_BANNER`, word for word: a shorter stand-in hides a text that does not fit. */
private const val PAYE_HELP = "The day of the month PAYE staff are paid. A payday of the 29th–31st is the last day of shorter months; paydays never move off weekends. A change applies from the next payrun."
private const val SHORT_MONTHS = "In shorter months the payday is the last day of the month."
/** As the rulebook's `paymentRunLabel` writes one. */
private const val ACTIVE_RUN = "Tue 1 Dec – Tue 15 Dec · paid Mon 21 Dec"
private const val PAYE_BANNER = "No PAYE payday is set. Set it in Settings → Payment runs and timesheets so PAYE overtime, price work and expenses can use payruns."
