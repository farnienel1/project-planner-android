package us.projectplanner.android.ui.orgsettings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CompanyChoices
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyChoice
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.HoursPreview
import us.projectplanner.android.data.OrgChoice
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrgSettingsSaves
import us.projectplanner.android.data.PayRunChoices
import us.projectplanner.android.data.PayRunsDraft
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SettingsSave
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.CoverDraft
import us.projectplanner.android.data.ExcludablePerson
import us.projectplanner.android.data.WarningsDraft
import us.projectplanner.android.data.WarningsPreview
import us.projectplanner.android.data.WeekendCoverDraft
import us.projectplanner.android.data.write.ServerConfirmation

/** The Organisation settings editors' screen state over a fake [OrgSettingsSaves] (the routing is tested in core/data). */
class OrgSettingsEditControllerTest {
    private class FakeSaves : OrgSettingsSaves {
        override val online = MutableStateFlow(true)
        var admin: Boolean? = true
        var answer: SettingsSave = SettingsSave.Saved
        var hold: CompletableDeferred<Unit>? = null
        val calls = mutableListOf<String>()
        val hoursCalls = mutableListOf<Triple<JsonObject, JsonObject, JsonObject>>()
        var payRunsCall: Triple<PayRunsDraft, Boolean, Boolean>? = null

        override suspend fun saveGate(page: OrgSettingsSave, online: Boolean): ActionGate =
            if (online) ActionGate.Enabled else ActionGate.Disabled("Connect to the internet to change this")
        override suspend fun mayEdit(session: Session) = admin
        override suspend fun companyChoices(saved: JsonObject, draft: CompanyDraft) =
            CompanyChoices(listOf(OrgChoice("GB", "United Kingdom"), OrgChoice("IE", "Ireland")), emptyList(), if (draft.countryCode == "IE") "Choose a region" else null)
        override suspend fun defaultRegion(countryCode: String) = if (countryCode == "IE") "IE" else ""
        var postcodeAnswer: String? = "SW1X 9HR"
        override suspend fun postcodeInput(text: String) = postcodeAnswer
        override suspend fun currencyChoices() = listOf(CurrencyChoice("GBP", "Pound", "£", "£1,250.00"), CurrencyChoice("EUR", "Euro", "€", "€1,250.00"))
        override suspend fun hoursPreview(policy: JsonObject, loaded: JsonObject, timeZone: String) =
            HoursPreview(if (policy["standardDayStart"] == JsonPrimitive("07:15")) "30-minute steps" else null, "line", "sat", "sun")
        override suspend fun cleanedScheduleOptions(draft: ScheduleOptionsDraft) =
            draft.copy(customItems = draft.customItems.map { it.trim() }.distinct(), customItemEnabled = draft.customItemEnabled.mapKeys { it.key.trim() })
        override suspend fun payRunChoices() = PayRunChoices(listOf(OrgChoice("friday", "Friday")), listOf(1, 2, 3))
        override suspend fun reminderSummary(days: Int) = "$days days before"
        override suspend fun withPaymentDate(draft: PayRunsDraft, index: Int, text: String) =
            draft.copy(paymentDates = draft.paymentDates.toMutableList().also { it[index] = text }, note = "moved")
        override suspend fun withRecurringPayDay(draft: PayRunsDraft, weekday: String) = draft.copy(recurringPayDay = weekday)

        private suspend fun saved(name: String): SettingsSave {
            calls += name
            hold?.await()
            return answer
        }
        override suspend fun saveCompany(session: Session, saved: JsonObject, draft: CompanyDraft) = saved("company")
        override suspend fun saveCurrency(session: Session, code: String) = saved("currency:$code")
        override suspend fun applyHoursNow(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject): SettingsSave {
            hoursCalls += Triple(base, previous, policy)
            return saved("applyHours")
        }
        override suspend fun scheduleHours(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject, effectiveFrom: String) = saved("schedule:$effectiveFrom")
        override suspend fun cancelScheduledHours(session: Session, base: JsonObject) = saved("cancel")
        override suspend fun saveScheduleOptions(session: Session, draft: ScheduleOptionsDraft) = saved("scheduleOptions")
        override suspend fun saveCutOff(session: Session, stored: JsonObject, draft: CutOffDraft) = saved("cutOff")
        override suspend fun savePayRuns(session: Session, draft: PayRunsDraft, reminderChanged: Boolean, payeChanged: Boolean): SettingsSave {
            payRunsCall = Triple(draft, reminderChanged, payeChanged)
            return saved("payRuns")
        }

        val previewAsked = mutableListOf<WarningsDraft>()
        var warningsCall: WarningsDraft? = null
        override suspend fun warningsPreview(draft: WarningsDraft, organization: JsonObject, policy: JsonObject, timeZone: String): WarningsPreview {
            previewAsked += draft
            // As `parseWeekendCoverage(null, includeWeekends)` and `resolveWeekendCoverageDay` answer with no saved hours.
            val shown = draft.coverage ?: WeekendCoverDraft(CoverDraft(draft.includeWeekends), CoverDraft(draft.includeWeekends))
            return WarningsPreview("2026-12-20", "2026-12-26", null, shown, CoverDraft(true, "07:30", "13:00"), CoverDraft(true, "07:30", "16:00"))
        }
        override suspend fun excludablePeople(users: List<JsonObject>) = listOf(ExcludablePerson("u2", "Bea", "bea@example.test", setOf("u2")))
        override suspend fun saveWarnings(session: Session, draft: WarningsDraft): SettingsSave {
            warningsCall = draft
            return saved("warnings")
        }
    }

    private val session = Session("u1", null, "o1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val policy = JsonObject(mapOf("standardDayStart" to JsonPrimitive("07:30"), "saturday" to JsonObject(mapOf("breakPaid" to JsonPrimitive(true)))))
    private fun base(revision: Int = 0, payRuns: PayRunsDraft? = PayRunsDraft(paymentDates = listOf("20", "5"), reminderDays = 2, payePayday = "")) = OrgSettingsEditBase(
        organization = JsonObject(mapOf("payrollTimePolicyRevision" to JsonPrimitive(revision))),
        companyDetails = JsonObject(mapOf("countryCode" to JsonPrimitive("GB"))),
        company = CompanyDraft(name = "Acme", countryCode = "GB", regionId = "GB-ENG-WLS"),
        currencyCode = "GBP",
        policy = policy,
        scheduleOptions = ScheduleOptionsDraft(),
        cutOffClock = JsonObject(mapOf("materialCutOffHour" to JsonPrimitive(16))),
        cutOff = CutOffDraft(),
        payRuns = payRuns,
        warnings = WarningsDraft(days = 7, fallback = "lookaheadDaysMissing"),
    )

    private fun TestScope.controller(saves: FakeSaves = FakeSaves(), edit: OrgSettingsEditBase = base()): Pair<OrgSettingsEditController, FakeSaves> {
        val c = OrgSettingsEditController(saves, backgroundScope)
        c.open(session)
        c.baseChanged(edit)
        return c to saves
    }

    private fun scope(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher(), testBody = block)

    @Test fun opensWithTheRulebooksAnswers() = scope {
        val (c, _) = controller()
        val s = c.state.value
        assertEquals(true, s.mayEdit)
        assertEquals(ActionGate.Enabled, s.gates[OrgSettingsSave.Company])
        assertEquals(listOf("GBP", "EUR"), s.currencies!!.map { it.code })
        assertEquals("line", s.hoursPreview!!.paidDayLine)
        assertEquals("2 days before", s.reminderSummary)
        assertEquals(2, s.companyChoices!!.countries.size)
    }

    @Test fun offlineGreysEveryPage() = scope {
        val (c, saves) = controller()
        saves.online.value = false
        assertEquals(ActionGate.Disabled("Connect to the internet to change this"), c.state.value.gates[OrgSettingsSave.PayRuns])
    }

    @Test fun aCleanPageFollowsTheServerAndSaveDoesNothing() = scope {
        val (c, saves) = controller()
        c.save(OrgSettingsSave.Currency)
        c.currency("GBP")
        assertFalse(c.state.value.dirty(OrgSettingsSave.Currency, base()))
        c.save(OrgSettingsSave.Currency)
        assertTrue(saves.calls.isEmpty())
    }

    @Test fun aSaveThatWentThroughClearsTheDraftAndSaysSaved() = scope {
        val (c, saves) = controller()
        c.currency("EUR")
        assertTrue(c.state.value.dirty(OrgSettingsSave.Currency, base()))
        c.save(OrgSettingsSave.Currency)
        assertEquals(listOf("currency:EUR"), saves.calls)
        assertNull(c.state.value.currency)
        assertEquals(OrgNote.Saved, c.state.value.notes[OrgSettingsSave.Currency])
    }

    /**
     * Known issue #128: leaving the page ("Unsaved changes" → discard) while a save waits for the server keeps the lock
     * and the waiting note, so the server's late refusal is shown, not only felt as a haptic.
     */
    @Test fun aSaveWaitingForTheServerKeepsItsNoteThroughDiscardAndShowsTheLateRefusal() = scope {
        val (c, saves) = controller()
        val late = CompletableDeferred<SettingsSave>()
        saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
        c.currency("EUR")
        c.save(OrgSettingsSave.Currency)
        assertEquals(OrgNote.WaitingForServer(red = false), c.state.value.notes[OrgSettingsSave.Currency])
        assertEquals(OrgSettingsSave.Currency, c.state.value.saving)
        c.discard()
        assertNull("the draft is thrown away", c.state.value.currency)
        assertEquals(OrgSettingsSave.Currency, c.state.value.saving)
        assertEquals(OrgNote.WaitingForServer(red = false), c.state.value.notes[OrgSettingsSave.Currency])
        late.complete(SettingsSave.Failed("Missing or insufficient permissions.", "permission-denied"))
        assertNull(c.state.value.saving)
        assertEquals(OrgNote.Failed("Missing or insufficient permissions."), c.state.value.notes[OrgSettingsSave.Currency])
    }

    @Test fun aRefusedSaveKeepsTheDraftAndShowsTheRulebooksSentence() = scope {
        val (c, saves) = controller()
        saves.answer = SettingsSave.Invalid("Name, country, address line 1 and town are required.")
        c.company(base().company.copy(name = ""))
        c.save(OrgSettingsSave.Company)
        assertEquals("", c.state.value.company!!.name)
        assertEquals(OrgNote.Failed("Name, country, address line 1 and town are required."), c.state.value.notes[OrgSettingsSave.Company])
        saves.answer = SettingsSave.RulesUnavailable
        c.save(OrgSettingsSave.Company)
        assertEquals(OrgNote.RulesUnavailable, c.state.value.notes[OrgSettingsSave.Company])
    }

    @Test fun aNewCountryPicksTheRulebooksFirstRegion() = scope {
        val (c, _) = controller()
        c.companyCountry("IE")
        assertEquals("IE", c.state.value.company!!.regionId)
        assertEquals("Choose a region", c.state.value.companyChoices!!.regionPrompt)
    }

    @Test fun thePostcodeIsShownAsTheRulebookTypesIt() = scope {
        val (c, _) = controller()
        c.companyPostcode("sw1x 9hr")
        assertEquals("SW1X 9HR", c.state.value.company!!.postcode)
    }

    @Test fun withoutAPostcodeAnswerTheFieldKeepsWhatWasTyped() = scope {
        val (c, saves) = controller()
        saves.postcodeAnswer = null
        c.companyPostcode("sw1x 9hr")
        assertEquals("sw1x 9hr", c.state.value.company!!.postcode)
    }

    @Test fun workingHoursKeepTheBaseFromWhenTheDraftStarted() = scope {
        val (c, saves) = controller()
        c.hoursField(listOf("saturday", "breakPaid"), JsonPrimitive(false))
        // Someone else saves meanwhile: the draft keeps its own base, so the rulebook can call the save stale.
        c.baseChanged(base(revision = 1))
        c.save(OrgSettingsSave.Hours)
        val (org, loaded, draft) = saves.hoursCalls.single()
        assertEquals(JsonPrimitive(0), org["payrollTimePolicyRevision"])
        assertEquals(policy, loaded)
        assertEquals(JsonPrimitive(false), (draft["saturday"] as JsonObject)["breakPaid"])
        assertEquals(JsonPrimitive("07:30"), draft["standardDayStart"])
    }

    @Test fun theHoursPreviewFollowsTheDraft() = scope {
        val (c, _) = controller()
        c.hoursField(listOf("standardDayStart"), JsonPrimitive("07:15"))
        assertEquals("30-minute steps", c.state.value.hoursPreview!!.error)
    }

    @Test fun scheduleAndCancelGoThroughTheirOwnSaves() = scope {
        val (c, saves) = controller()
        c.hoursFrom(" 2027-01-04 ")
        c.scheduleHours()
        c.cancelScheduledHours()
        assertEquals(listOf("schedule:2027-01-04", "cancel"), saves.calls)
    }

    @Test fun scheduleItemsAreAddedAsTheRulebookCleansThem() = scope {
        val (c, saves) = controller()
        c.newItem(" Yard ")
        c.addItem()
        assertEquals(listOf("Yard"), c.state.value.schedule!!.customItems)
        assertEquals("", c.state.value.newItem)
        c.removeItem("Yard")
        assertFalse(c.state.value.dirty(OrgSettingsSave.Schedule, base()))
        assertTrue(saves.calls.isEmpty())
    }

    @Test fun payRunsSayWhichPartsChanged() = scope {
        val (c, saves) = controller()
        c.paymentDate(0, "22")
        assertEquals("moved", c.state.value.payRuns!!.note)
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(false, saves.payRunsCall!!.second)
        assertEquals(false, saves.payRunsCall!!.third)
        c.payRuns(c.currentPayRuns()!!.copy(reminderDays = 3, payePayday = "25"))
        assertEquals("3 days before", c.state.value.reminderSummary)
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(true, saves.payRunsCall!!.second)
        assertEquals(true, saves.payRunsCall!!.third)
    }

    @Test fun thePaymentRunModesCannotChange() = scope {
        val (c, saves) = controller()
        // P116: a mode change needs the rulebook's pairing, ranges and rows; Android keeps the stored modes.
        c.payRuns(c.currentPayRuns()!!.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date"))
        assertEquals("date_ranges", c.state.value.payRuns!!.runMode)
        assertEquals("specific_dates", c.state.value.payRuns!!.payDateMode)
        assertFalse(c.state.value.dirty(OrgSettingsSave.PayRuns, base()))
        c.save(OrgSettingsSave.PayRuns)
        assertNull(saves.payRunsCall)
        c.payRuns(c.currentPayRuns()!!.copy(runMode = "recurring_timeframe", note = "x"))
        c.save(OrgSettingsSave.PayRuns)
        assertEquals("date_ranges", saves.payRunsCall!!.first.runMode)
        assertEquals("x", saves.payRunsCall!!.first.note)
    }

    @Test fun withoutAnInvoicingMapPayRunsNeverDirty() = scope {
        val (c, _) = controller(edit = base(payRuns = null))
        c.payRuns(PayRunsDraft(note = "x"))
        assertFalse(c.state.value.dirty(OrgSettingsSave.PayRuns, base(payRuns = null)))
    }

    @Test fun discardWhileSavingBringsNoDraftOrNoteBack() = scope {
        val saves = FakeSaves().apply { hold = CompletableDeferred(); answer = SettingsSave.Invalid("No") }
        val (c, _) = controller(saves)
        c.cutOff(CutOffDraft(on = false))
        c.save(OrgSettingsSave.CutOff)
        assertEquals(OrgSettingsSave.CutOff, c.state.value.saving)
        c.discard()
        saves.hold!!.complete(Unit)
        assertNull(c.state.value.saving)
        assertNull(c.state.value.cutOff)
        assertTrue(c.state.value.notes.isEmpty())
        assertEquals(true, c.state.value.mayEdit)
    }

    @Test fun aNonAdminNeverGetsAnEditor() = scope {
        val (c, _) = controller(FakeSaves().apply { admin = false })
        assertEquals(false, c.state.value.mayEdit)
    }

    // MARK: Warnings (A74)

    @Test fun aWarningsDraftAsksForItsScanWindowAndSaves() = scope {
        val (c, saves) = controller()
        assertEquals("2026-12-20", c.state.value.warningsPreview!!.firstDay)
        c.warningsMode("endOfWorkingWeek")
        assertEquals("a new mode clears the fallback (iOS)", WarningsDraft(mode = "endOfWorkingWeek", days = 7), c.state.value.warnings)
        assertEquals("endOfWorkingWeek", saves.previewAsked.last().mode)
        assertTrue(c.state.value.dirty(OrgSettingsSave.Warnings, base()))
        c.save(OrgSettingsSave.Warnings)
        assertEquals("endOfWorkingWeek", saves.warningsCall!!.mode)
        assertNull(c.state.value.warnings)
        assertEquals(OrgNote.Saved, c.state.value.notes[OrgSettingsSave.Warnings])
    }

    @Test fun theDaysStayBetweenOneAndThreeHundredSixtyFive() = scope {
        val (c, _) = controller()
        c.warningsDays(0)
        assertEquals(1, c.state.value.warnings!!.days)
        c.warningsDays(400)
        assertEquals(365, c.state.value.warnings!!.days)
        assertNull(c.state.value.warnings!!.fallback)
    }

    /** iOS: turning "Include weekends" on starts with both days on; until then no coverage map is in the draft. */
    @Test fun includeWeekendsTurnsBothDaysOn() = scope {
        val (c, _) = controller()
        assertNull(c.state.value.warningsPreview!!.shown.saturday.start)
        c.includeWeekends(true)
        val d = c.state.value.warnings!!
        assertTrue(d.includeWeekends)
        assertEquals(WeekendCoverDraft(CoverDraft(true), CoverDraft(true)), d.coverage)
        c.includeWeekends(false)
        assertFalse(c.state.value.warnings!!.includeWeekends)
    }

    /** iOS `weekendCoverageRow`: a typed start keeps the window whole with the hours checked now as its end. */
    @Test fun aTypedStartTakesTheCheckedEnd() = scope {
        val (c, _) = controller()
        c.includeWeekends(true)
        c.coverTime("saturday", start = true, text = "08:00")
        assertEquals(CoverDraft(true, "08:00", "13:00"), c.state.value.warnings!!.coverage!!.saturday)
        c.coverDay("sunday", false)
        assertEquals(CoverDraft(false), c.state.value.warnings!!.coverage!!.sunday)
    }

    @Test fun excludedIdsGoInTheDraft() = scope {
        val (c, _) = controller()
        c.excluded(listOf("u2"))
        assertEquals(listOf("u2"), c.state.value.warnings!!.excluded)
        c.discard()
        assertNull(c.state.value.warnings)
    }

    @Test fun anOrganisationWithANestedMapHasNoWarningsDraft() = scope {
        val (c, saves) = controller(edit = base().copy(warnings = null))
        c.warningsMode("endOfWorkingWeek")
        assertNull(c.state.value.warnings)
        c.save(OrgSettingsSave.Warnings)
        assertNull(saves.warningsCall)
    }
}
