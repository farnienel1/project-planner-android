package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.CompanyChoices
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyChoice
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrgChoice
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition

/** Company details' office postcode: typed through `postcodeInputValue` (iOS `UKPostcodeText.inputValue`). */
@RunWith(AndroidJUnit4::class)
class OrgSettingsCompanyPostcodeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val base = OrgSettingsEditBase(
        organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()),
        company = CompanyDraft(name = "Acme", hasOfficeAddress = true, line1 = "1 High St", city = "Leeds", postcode = "LS1 1AA", countryCode = "GB"),
        currencyCode = "GBP", policy = JsonObject(emptyMap()), scheduleOptions = ScheduleOptionsDraft(),
        cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
    )

    private val settings = OrganisationSettings(
        name = "Acme Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Acme Build", "ACM", "United Kingdom", null, listOf("1 High Street", "London")),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", "8", "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "Saturday: not a working day", "Sunday: not a working day", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", listOf("1st – 15th"), listOf(1 to 15), "Monday", "Sunday", "specific_dates", listOf("20th"), "Friday", "Off", "", null, "PAYE help"),
    ).copy(edit = base)

    @Test fun typingThePostcodeGoesThroughTheRulebook() {
        val typed = mutableListOf<String>()
        val drafts = mutableListOf<CompanyDraft>()
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings, OrgEditState(mayEdit = true),
                OrgEditActions(company = { drafts += it }, companyPostcode = { typed += it }), onBack = {},
            )
        }
        rule.onNodeWithTag("orgSettings.company.page").performScrollToNode(hasTestTag("orgSettings.company.postcode"))
        rule.onNodeWithTag("orgSettings.company.postcode").performTextInput("x")
        assertEquals(1, typed.size)
        assertEquals(emptyList<CompanyDraft>(), drafts)
    }

    /** iOS `handleAbbreviationTyping`: what is typed goes to the rulebook, never straight into the draft. */
    @Test fun typingTheAbbreviationGoesThroughTheRulebook() {
        val typed = mutableListOf<String>()
        val drafts = mutableListOf<CompanyDraft>()
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings, OrgEditState(mayEdit = true),
                OrgEditActions(company = { drafts += it }, companyAbbreviation = { typed += it }), onBack = {},
            )
        }
        rule.onNodeWithTag("orgSettings.company.abbreviation").performTextInput("a")
        assertEquals(listOf("a"), typed)
        assertEquals(emptyList<CompanyDraft>(), drafts)
    }

    /** What the rulebook makes of the words shows while the box is typed in, each time the same is typed. */
    @Test fun theAbbreviationIsShownAsTheRulebookWritesIt() {
        val start = base.company.copy(abbreviation = "ACM")
        var edit by mutableStateOf(OrgEditState(mayEdit = true))
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings.copy(edit = base.copy(company = start)), edit,
                OrgEditActions(companyAbbreviation = { edit = edit.copy(company = start, abbreviationShown = it to it.take(3).uppercase()) }), onBack = {},
            )
        }
        val box = rule.onNodeWithTag("orgSettings.company.abbreviation")
        box.requestFocus()
        for (typed in listOf("ACMe", "ACMe", "rac")) {
            box.performTextReplacement(typed)
            rule.waitForIdle()
            box.assertTextContains(typed.take(3).uppercase())
        }
    }

    /** iOS `showAbbreviationLimitToast`: the message shows when more is typed than is kept, then goes. */
    @Test fun aFourthCharacterSaysOnlyThree() {
        var edit by mutableStateOf(OrgEditState(mayEdit = true))
        rule.setContent { OrgSettingsEditContent(OrgSection.Company, settings, edit, OrgEditActions(), onBack = {}) }
        rule.onNodeWithTag("orgSettings.company.abbreviationLimit").assertDoesNotExist()
        rule.mainClock.autoAdvance = false
        // With the clock held still, the change is handed over at once instead of on the next idle.
        rule.runOnIdle { edit = edit.copy(abbreviationLimits = 1); Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithTag("orgSettings.company.abbreviationLimit").assertTextEquals("Only 3 characters for the abbreviation")
        rule.mainClock.advanceTimeBy(1_500)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("orgSettings.company.abbreviationLimit").assertDoesNotExist()
    }

    /** iOS `regionBlocksSave`: a new country with no region picked: the prompt is red and Save is off. */
    @Test fun aCountryWithNoRegionTurnsThePromptRedAndSaveOff() {
        val prompt = "Choose a region"
        val choices = CompanyChoices(listOf(OrgChoice("GB", "United Kingdom"), OrgChoice("IE", "Ireland")), listOf(OrgChoice("IE", "Ireland")), prompt, regionBlocksSave = true)
        val changed = OrgEditState(mayEdit = true, gates = mapOf(OrgSettingsSave.Company to ActionGate.Enabled), company = base.company.copy(countryCode = "IE", regionId = ""), companyChoices = choices)
        var edit by mutableStateOf(changed)
        rule.setContent { OrgSettingsEditContent(OrgSection.Company, settings, edit, OrgEditActions(), onBack = {}) }
        rule.onNodeWithTag("orgSettings.company.save").assertIsNotEnabled()
        rule.onNodeWithTag("orgSettings.company.page").performScrollToNode(hasTestTag("orgSettings.company.regionPrompt"))
        assertEquals(PPInk.RedText, promptColour())
        edit = changed.copy(companyChoices = choices.copy(regionBlocksSave = false))
        rule.onNodeWithTag("orgSettings.company.save").assertIsEnabled()
        assertEquals(PPInk.Ink2, promptColour())
    }

    /** iOS: a country with no bank-holiday calendar shows this sentence alone. */
    @Test fun aCountryWithNoCalendarShowsOnlyTheSentence() {
        val choices = CompanyChoices(listOf(OrgChoice("GB", "United Kingdom")), emptyList(), null, regionBlocksSave = false)
        rule.setContent { OrgSettingsEditContent(OrgSection.Company, settings, OrgEditState(mayEdit = true, companyChoices = choices), OrgEditActions(), onBack = {}) }
        rule.onNodeWithTag("orgSettings.company.page").performScrollToNode(hasTestTag("orgSettings.company.region"))
        rule.onNodeWithTag("orgSettings.company.region").assertTextEquals("No bank-holiday calendar is listed for this country.")
    }

    /** iOS: "Map default: Dublin, Ireland" under Country, only while there is no office address (P837). */
    @Test fun withoutAnOfficeAddressTheMapDefaultIsNamed() {
        val choices = CompanyChoices(listOf(OrgChoice("IE", "Ireland")), listOf(OrgChoice("IE", "Ireland")), null, mapDefault = "Map default: Dublin, Ireland")
        val without = OrgEditState(mayEdit = true, company = base.company.copy(countryCode = "IE", hasOfficeAddress = false), companyChoices = choices)
        var edit by mutableStateOf(without)
        rule.setContent { OrgSettingsEditContent(OrgSection.Company, settings, edit, OrgEditActions(), onBack = {}) }
        rule.onNodeWithTag("orgSettings.company.page").performScrollToNode(hasTestTag("orgSettings.company.mapDefault"))
        rule.onNodeWithTag("orgSettings.company.mapDefault").assertTextEquals("Map default: Dublin, Ireland")
        edit = without.copy(company = base.company)
        rule.waitForIdle()
        rule.onNodeWithTag("orgSettings.company.mapDefault").assertDoesNotExist()
    }

    // MARK: After a save (iOS `dismiss()`)

    /** iOS `CompanyDetailsEditView.save`: "Saved." for 0.6 s, then the page closes. */
    @Test fun companyDetailsClosesOnceItIsSaved() {
        var closed = 0
        val changed = OrgEditState(mayEdit = true, gates = mapOf(OrgSettingsSave.Company to ActionGate.Enabled), company = base.company.copy(name = "Acme Two"))
        var edit by mutableStateOf(changed)
        rule.setContent { OrgSettingsEditContent(OrgSection.Company, settings, edit, OrgEditActions(), onBack = { closed++ }) }
        rule.onNodeWithTag("orgSettings.company.save").performClick()
        rule.waitForIdle()
        assertEquals("not before the answer", 0, closed)
        edit = changed.copy(notes = mapOf(OrgSettingsSave.Company to OrgNote.Failed("No signal")))
        rule.waitForIdle()
        assertEquals("a refused save stays", 0, closed)
        edit = changed.copy(company = null, notes = mapOf(OrgSettingsSave.Company to OrgNote.Saved))
        rule.waitForIdle()
        rule.waitUntil(5_000) { closed == 1 }
    }

    /** Known issue #128: a save the server has not answered yet keeps the page open; its late "Saved." closes it. */
    @Test fun aSaveStillWaitingForTheServerKeepsThePageOpen() {
        var closed = 0
        val changed = OrgEditState(mayEdit = true, gates = mapOf(OrgSettingsSave.Company to ActionGate.Enabled), company = base.company.copy(name = "Acme Two"))
        var edit by mutableStateOf(changed)
        rule.setContent { OrgSettingsEditContent(OrgSection.Company, settings, edit, OrgEditActions(), onBack = { closed++ }) }
        rule.onNodeWithTag("orgSettings.company.save").performClick()
        edit = changed.copy(saving = OrgSettingsSave.Company, notes = mapOf(OrgSettingsSave.Company to OrgNote.WaitingForServer(red = false)))
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals("no answer yet", 0, closed)
        edit = changed.copy(company = null, notes = mapOf(OrgSettingsSave.Company to OrgNote.Saved))
        rule.waitForIdle()
        rule.waitUntil(5_000) { closed == 1 }
    }

    /** Something typed while "Saved." is being read is not lost: the page stays open with it. */
    @Test fun typingWhileSavedIsReadKeepsThePageOpen() {
        var closed = 0
        val changed = OrgEditState(mayEdit = true, gates = mapOf(OrgSettingsSave.Company to ActionGate.Enabled), company = base.company.copy(name = "Acme Two"))
        var edit by mutableStateOf(changed)
        rule.setContent { OrgSettingsEditContent(OrgSection.Company, settings, edit, OrgEditActions(), onBack = { closed++ }) }
        rule.onNodeWithTag("orgSettings.company.save").performClick()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        // With the clock held still, each change is handed over at once instead of on the next idle.
        rule.runOnIdle { edit = changed.copy(company = null, notes = mapOf(OrgSettingsSave.Company to OrgNote.Saved)); Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(300)
        // The note is still there: it is what was typed that keeps the page open.
        rule.runOnIdle { edit = changed.copy(company = base.company.copy(name = "Acme Three"), notes = mapOf(OrgSettingsSave.Company to OrgNote.Saved)); Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(2_000)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(0, closed)
        rule.onNodeWithTag("orgSettings.company.save").assertIsEnabled()
    }

    /** A "Saved." left on the page by an earlier save closes nothing. */
    @Test fun anOldSavedNoteDoesNotCloseThePage() {
        var closed = 0
        val saved = OrgEditState(mayEdit = true, notes = mapOf(OrgSettingsSave.Currency to OrgNote.Saved), currencies = currencies)
        rule.setContent { OrgSettingsEditContent(OrgSection.Currency, settings, saved, OrgEditActions(), onBack = { closed++ }) }
        rule.waitForIdle()
        assertEquals(0, closed)
    }

    private val currencies = listOf(CurrencyChoice("GBP", "British pound", "£", "£1,250.00"), CurrencyChoice("EUR", "Euro", "€", "€1,250.00"))

    /** iOS `OrganisationCurrencyView`: one menu, the sentence under it, and the page closes once it is saved. */
    @Test fun theCurrencyIsPickedFromOneMenuAndThePageClosesOnceSaved() {
        val picked = mutableListOf<String>()
        var closed = 0
        val first = OrgEditState(mayEdit = true, gates = mapOf(OrgSettingsSave.Currency to ActionGate.Enabled), currencies = currencies)
        var edit by mutableStateOf(first)
        rule.setContent { OrgSettingsEditContent(OrgSection.Currency, settings, edit, OrgEditActions(currency = { picked += it }), onBack = { closed++ }) }
        rule.onNodeWithText("ORGANISATION CURRENCY").assertExists()
        // The row says the value after its title; TalkBack does not say it again (known issue #1332).
        rule.onNode(hasText("£ GBP — British pound"), useUnmergedTree = true).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        rule.onNodeWithTag("orgSettings.currency.option").assertTextEquals("£ GBP — British pound").assertContentDescriptionEquals("Currency, £ GBP — British pound").performClick()
        rule.onNodeWithTag("orgSettings.currency.option.EUR").performClick()
        assertEquals(listOf("EUR"), picked)
        rule.onNodeWithTag("orgSettings.currency.footer").assertTextEquals("Used for rates, reports, and invoicing defaults. Country and address are set in Company details.")
        edit = first.copy(currency = "EUR")
        // iOS: "Save currency" at the end of the page itself (known issue #73).
        rule.onNodeWithTag("orgSettings.currency.page").performScrollToNode(hasTestTag("orgSettings.currency.save"))
        rule.onNodeWithTag("orgSettings.currency.save").assertTextEquals("Save currency").performClick()
        edit = first.copy(notes = mapOf(OrgSettingsSave.Currency to OrgNote.Saved))
        rule.waitUntil(5_000) { closed == 1 }
    }

    @Test fun theCurrencyMenuFitsEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(OrgSection.Currency, settings, OrgEditState(mayEdit = true, currencies = currencies), OrgEditActions(), onBack = {})
    }) { _ -> rule.onNodeWithTag("orgSettings.currency.option").assertUsable() }

    private fun promptColour(): Color {
        val laid = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag("orgSettings.company.regionPrompt").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
        return laid.single().layoutInput.style.color
    }

    /** iOS `CompanyDetailsEditView`: the company's name, the abbreviation, then the office and country, each with its title and note. */
    @Test fun thePageReadsAsTheIphones() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(OrgSection.Company, settings, OrgEditState(mayEdit = true), OrgEditActions(), onBack = {})
    }) { _ ->
        listOf(
            // Section titles are shown in capitals, as the iPhone's.
            "COMPANY NAME", "ABBREVIATION FOR SITE AUDITS AND TOOLBOX TALKS", "Shown on site audit and toolbox talk headers. Maximum 3 characters.", "OFFICE & COUNTRY",
            "Country is always required. Changing it asks for that country's bank holidays (also under Organisation → Annual leave); leave already booked is not recounted. If there is no office address, the site map centres on the capital (London for the UK).",
        ).forEach { words ->
            rule.onNodeWithTag("orgSettings.company.page").performScrollToNode(hasText(words))
            rule.onNodeWithText(words).assertUsable().assertTextNotCut()
        }
    }

    @Test fun thePostcodeFieldFitsEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(OrgSection.Company, settings, OrgEditState(mayEdit = true), OrgEditActions(), onBack = {})
    }) { _ ->
        rule.onNodeWithTag("orgSettings.company.page").performScrollToNode(hasTestTag("orgSettings.company.postcode"))
        rule.onNodeWithTag("orgSettings.company.postcode").assertUsable()
    }
}
