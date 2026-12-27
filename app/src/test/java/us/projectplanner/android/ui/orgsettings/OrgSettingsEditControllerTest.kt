package us.projectplanner.android.ui.orgsettings

import us.projectplanner.android.ui.session.PageSends
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.AbbreviationInput
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.CompanyLogoCopy
import us.projectplanner.android.rulebook.LineManagerReminderWords
import us.projectplanner.android.rulebook.PaymentRunCoverage
import us.projectplanner.android.rulebook.PaymentRunDay
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CompanyChoices
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CompanyLogoChange
import us.projectplanner.android.data.LOGO_UPLOAD_FAILED_CODE
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import java.io.File
import us.projectplanner.android.data.CurrencyChoice
import us.projectplanner.android.data.CutOffDraft
import kotlinx.serialization.json.JsonArray
import us.projectplanner.android.data.SheetDeadlineRow
import us.projectplanner.android.data.SheetDeadlineEdit
import us.projectplanner.android.data.LeaveDefaultsDraft
import us.projectplanner.android.data.LeaveDefaultsBase
import us.projectplanner.android.data.HoursPreview
import us.projectplanner.android.data.NotRead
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
        var gateAnswers = true
        var answer: SettingsSave = SettingsSave.Saved
        var hold: CompletableDeferred<Unit>? = null
        val calls = mutableListOf<String>()
        val hoursCalls = mutableListOf<Triple<JsonObject, JsonObject, JsonObject>>()
        var payRunsCall: Triple<PayRunsDraft, Boolean, Boolean>? = null

        override suspend fun saveGate(page: OrgSettingsSave, online: Boolean): ActionGate =
            if (!gateAnswers) ActionGate.RulesUnavailable else if (online) ActionGate.Enabled else ActionGate.Disabled("Connect to the internet to change this")
        override suspend fun mayEdit(session: Session) = admin
        override suspend fun companyChoices(saved: JsonObject, draft: CompanyDraft) =
            CompanyChoices(listOf(OrgChoice("GB", "United Kingdom"), OrgChoice("IE", "Ireland")), emptyList(), if (draft.countryCode == "IE") "Choose a region" else null)
        override suspend fun defaultRegion(countryCode: String) = if (countryCode == "IE") "IE" else ""
        var postcodeAnswer: String? = "SW1X 9HR"
        override suspend fun postcodeInput(text: String) = postcodeAnswer
        var abbreviationAnswer: AbbreviationInput? = AbbreviationInput("RAC", cutShort = true)
        override suspend fun abbreviationInput(text: String) = abbreviationAnswer
        override suspend fun currencyChoices() = listOf(CurrencyChoice("GBP", "Pound", "£", "£1,250.00"), CurrencyChoice("EUR", "Euro", "€", "€1,250.00"))
        var hoursAnswer = true
        override suspend fun hoursPreview(policy: JsonObject, loaded: JsonObject, timeZone: String) =
            HoursPreview(if (policy["standardDayStart"] == JsonPrimitive("07:15")) "30-minute steps" else null, "line", "sat", "sun").takeIf { hoursAnswer }
        /** Held until completed, when set: the rulebook still answering. */
        var weekendHold: CompletableDeferred<Unit>? = null
        override suspend fun weekendSameAsWeekday(policy: JsonObject, on: Boolean): Map<String, JsonElement>? {
            weekendHold?.await()
            return mapOf("countsAsFollowsWeekday" to JsonPrimitive(on), "countsAsStandardHours" to JsonPrimitive(8))
        }
        override suspend fun weekendCountsAsStepped(policy: JsonObject, day: String, up: Boolean): Map<String, JsonElement>? {
            weekendHold?.await()
            val now = ((policy[day] as? JsonObject)?.get("countsAsStandardHours") as? JsonPrimitive)?.content?.toDouble() ?: return null
            return mapOf("countsAsStandardHours" to JsonPrimitive(now + if (up) 0.5 else -0.5))
        }
        var firstDay: String? = "2026-12-25"
        override suspend fun firstScheduleDay(session: Session) = firstDay
        var scheduleAnswer = true
        /** Held until completed, when set: the rulebook still answering. */
        var scheduleHold: CompletableDeferred<Unit>? = null
        override suspend fun cleanedScheduleOptions(draft: ScheduleOptionsDraft): ScheduleOptionsDraft? {
            scheduleHold?.await()
            return draft.copy(customItems = draft.customItems.map { it.trim() }.distinct(), customItemEnabled = draft.customItemEnabled.mapKeys { it.key.trim() }).takeIf { scheduleAnswer }
        }
        override suspend fun payRunChoices() = PayRunChoices(
            weekdays = listOf(OrgChoice("friday", "Friday")), reminderDays = listOf(1, 2, 3), monthDays = listOf(OrgChoice("1", "1st")),
            reminder = LineManagerReminderWords("label", "days", "help", "note"), payeLabel = "Set PAYE payday", payeDays = (1..31).toList(),
            payeShortMonthNotes = mapOf(31 to "short months"),
        )
        /** As `paymentRunMonthCoverage`, its words the runs it was asked about; a weekly run has no strip. False: no answer. */
        var stripAnswers = true
        var stripHold: CompletableDeferred<Unit>? = null
        override suspend fun payRunCoverage(draft: PayRunsDraft): Answered<PaymentRunCoverage>? {
            stripHold?.await()
            return if (!stripAnswers) null else Answered(stripOf(draft).coverage.takeIf { draft.runMode == "date_ranges" })
        }
        /** As `validateInvoicingSettings` refuses a run 2 that does not end on day 31; null: no answer. */
        var checkAnswers = true
        val checkAsks = mutableListOf<PayRunsDraft>()
        var checkHold: CompletableDeferred<Unit>? = null
        override suspend fun payRunCheck(draft: PayRunsDraft): Answered<String>? {
            checkAsks += draft
            checkHold?.await()
            if (checkAnswers && draft.runMode == "recurring_timeframe") return Answered(WHOLE_WEEK.takeIf { draft.recurringStart to draft.recurringEnd != "monday" to "sunday" })
            return if (!checkAnswers) null else Answered(REFUSED.takeIf { draft.ranges.lastOrNull()?.second !in listOf(null, "31") })
        }
        override suspend fun reminderSummary(days: Int) = "$days days before"
        /** As `activePaymentRunSummary(...).label` for the draft; null: no answer. */
        var glanceAnswers = true
        /** False: the rule's `notConfigured`. */
        var glanceConfigured = true
        val glanceAsks = mutableListOf<Pair<PayRunsDraft, String>>()
        override suspend fun payRunCurrent(draft: PayRunsDraft, timeZone: String): Answered<String>? {
            glanceAsks += draft to timeZone
            if (!glanceAnswers) return null
            if (!glanceConfigured) return Answered(null)
            return Answered(if (draft.runMode == "recurring_timeframe") "Mon 29 Dec – Sun 4 Jan · paid Fri 9 Jan" else "Thu 1 Jan – Thu 15 Jan · paid Tue 20 Jan")
        }
        var linesAnswer = true
        var weekAnswer: String? = "In arrears"
        override suspend fun payRunWeek(draft: PayRunsDraft): String? = weekAnswer
        override suspend fun payRunGlanceLines(draft: PayRunsDraft): List<String>? = if (!linesAnswer) null
        else if (draft.runMode == "recurring_timeframe") listOf("weekly") else draft.ranges.map { "${it.first} to ${it.second}" }
        /** Held until completed, when set: the rulebook still answering. */
        var datesHold: CompletableDeferred<Unit>? = null
        override suspend fun withPaymentDate(draft: PayRunsDraft, index: Int, text: String): PayRunsDraft {
            datesHold?.await()
            return draft.copy(paymentDates = draft.paymentDates.toMutableList().also { it[index] = text }, note = "moved").withRows(text)
        }
        override suspend fun withRecurringPayDay(draft: PayRunsDraft, weekday: String) = draft.copy(recurringPayDay = weekday).withRows(weekday)
        /** The reminder rows the rulebook gives a payment day; none: they stay. */
        var rowsFor: Map<String, JsonArray> = emptyMap()
        private fun PayRunsDraft.withRows(payday: String) =
            if ((timesheetSubmission.firstOrNull() as? JsonObject)?.containsKey("customised") == true) this else copy(timesheetSubmission = rowsFor[payday] ?: timesheetSubmission)
        /** As `paymentRunSettingsAfterModeChange(...).draft`: the pair together; date ranges get the defaults when not two. */
        var modeAnswers = true
        val modeAsks = mutableListOf<Pair<PayRunsDraft, String>>()
        override suspend fun withRunMode(draft: PayRunsDraft, mode: String): PayRunsDraft? {
            modeAsks += draft to mode
            if (!modeAnswers) return null
            return if (mode == "recurring_timeframe") draft.copy(runMode = mode, payDateMode = "recurring_date")
            else if (draft.ranges.size >= 2) draft.copy(runMode = mode, payDateMode = "specific_dates")
            else draft.copy(runMode = mode, payDateMode = "specific_dates", ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("", ""))
        }

        /** What each page last sent to be written. */
        val written = mutableMapOf<OrgSettingsSave, Any>()
        /** What each save was told the page had shown before anything was changed on it. */
        val opened = mutableMapOf<OrgSettingsSave, Any?>()
        private suspend fun saved(name: String): SettingsSave {
            calls += name
            hold?.await()
            return answer
        }
        /** The address being looked up, before anything is written. */
        var lookup: CompletableDeferred<Unit>? = null
        override suspend fun saveCompany(session: Session, saved: JsonObject, draft: CompanyDraft, opened: CompanyDraft?, beforeWrite: () -> Unit): SettingsSave {
            this.opened[OrgSettingsSave.Company] = opened
            lookup?.await()
            beforeWrite()
            written[OrgSettingsSave.Company] = draft
            return saved("company")
        }
        override suspend fun saveCurrency(session: Session, code: String) = saved("currency:$code")
        override suspend fun applyHoursNow(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject): SettingsSave {
            hoursCalls += Triple(base, previous, policy)
            return saved("applyHours")
        }
        override suspend fun scheduleHours(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject, effectiveFrom: String) = saved("schedule:$effectiveFrom")
        override suspend fun cancelScheduledHours(session: Session, base: JsonObject) = saved("cancel")
        var optionsHold: CompletableDeferred<Unit>? = null
        override suspend fun saveScheduleOptions(session: Session, draft: ScheduleOptionsDraft, opened: ScheduleOptionsDraft?): SettingsSave {
            this.opened[OrgSettingsSave.Schedule] = opened
            written[OrgSettingsSave.Schedule] = draft
            optionsHold?.await()
            return saved("scheduleOptions")
        }
        override suspend fun saveCutOff(session: Session, stored: JsonObject, draft: CutOffDraft, opened: CutOffDraft?): SettingsSave {
            this.opened[OrgSettingsSave.CutOff] = opened
            written[OrgSettingsSave.CutOff] = draft
            return saved("cutOff")
        }
        override suspend fun cutOffTimes() = listOf(OrgChoice("570", "09:30"))
        var leaveMonths = true
        override suspend fun deadlineRows(draft: PayRunsDraft) =
            draft.timesheetSubmission.map { SheetDeadlineRow("20th", 19, "", 1020, "17:00", 17, "", 480, "08:00", customised = true, preview = it.toString()) }.takeIf { leaveMonths }
        var deadlineHold: CompletableDeferred<Unit>? = null
        override suspend fun withDeadline(draft: PayRunsDraft, index: Int, edit: SheetDeadlineEdit): PayRunsDraft? {
            deadlineHold?.await()
            (draft.timesheetSubmission.getOrNull(index) as? JsonObject)?.let { row ->
                val own = JsonObject(row + mapOf("deadlineDay" to JsonPrimitive(edit.deadlineDay), "customised" to JsonPrimitive(true)))
                return draft.copy(timesheetSubmission = JsonArray(draft.timesheetSubmission.toMutableList().also { it[index] = own }))
            }
            return draft.copy(note = "ignored", timesheetSubmission = JsonArray(listOf(JsonPrimitive("$index:${edit.deadlineDay}")))).takeIf { leaveMonths }
        }
        override suspend fun withDeadlineReset(draft: PayRunsDraft, index: Int) = draft.copy(timesheetSubmission = JsonArray(listOf(JsonPrimitive("reset $index")))).takeIf { leaveMonths }
        override suspend fun withLeaveStart(draft: LeaveDefaultsDraft, month: Int) = draft.copy(startMonth = month, endMonth = if (month == 1) 12 else month - 1).takeIf { leaveMonths }
        override suspend fun withLeaveEnd(draft: LeaveDefaultsDraft, month: Int) = draft.copy(startMonth = month % 12 + 1, endMonth = month).takeIf { leaveMonths }
        override suspend fun saveLeaveDefaults(session: Session, draft: LeaveDefaultsDraft, opened: LeaveDefaultsDraft?): SettingsSave {
            this.opened[OrgSettingsSave.Leave] = opened
            written[OrgSettingsSave.Leave] = draft
            return saved("leave:${draft.days}:${draft.startMonth}-${draft.endMonth}")
        }
        override suspend fun savePayRuns(session: Session, draft: PayRunsDraft, opened: PayRunsDraft?, reminderChanged: Boolean, payeChanged: Boolean): SettingsSave {
            this.opened[OrgSettingsSave.PayRuns] = opened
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
        override suspend fun excludablePeople(users: List<JsonObject>, hiddenIds: Set<String>) = listOf(ExcludablePerson("u2", "Bea", "bea@example.test", setOf("u2")))
        override suspend fun saveWarnings(session: Session, draft: WarningsDraft, opened: WarningsDraft?): SettingsSave {
            this.opened[OrgSettingsSave.Warnings] = opened
            warningsCall = draft
            return saved("warnings")
        }

        var logoCheck: UploadCheckResult = UploadCheckResult.Allowed("image/png")
        val logoChecked = mutableListOf<UploadSource>()
        var photoCheck: LogoPhotoCheck = LogoPhotoCheck.Ready("image/png", 5L * 1024 * 1024)
        var logoAnswer: SettingsSave = SettingsSave.Saved
        var logoHold: CompletableDeferred<Unit>? = null
        var logoCancelled = false
        val logoCalls = mutableListOf<CompanyLogoChange>()
        /** What reached Firestore: a logo save that ran to its end (the editor writes only there). */
        val logoWritten = mutableListOf<CompanyLogoChange>()
        override suspend fun checkLogo(source: UploadSource): UploadCheckResult {
            logoChecked += source
            return logoCheck
        }
        var logoWords: CompanyLogoCopy? = LOGO_WORDS
        override suspend fun logoCopy() = logoWords
        override suspend fun logoPhotoCheck(file: File) = photoCheck
        override suspend fun logoTooLarge() = "This file is too large."
        override suspend fun saveCompanyLogo(session: Session, change: CompanyLogoChange): SettingsSave {
            calls += "logo"
            logoCalls += change
            try {
                logoHold?.await()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                logoCancelled = true
                throw e
            }
            logoWritten += change
            return logoAnswer
        }
    }

    /** A fake redraw: a new file named as the rulebook's type says (JPEG kept, anything else PNG), or [result]. */
    private class FakeRedraw : LogoRedraw {
        val asked = mutableListOf<Pair<File, String?>>()
        var result: LogoRedrawResult? = null
        val made = mutableListOf<File>()
        override suspend fun redraw(source: File, sourceType: String?, maxBytes: Long): LogoRedrawResult {
            asked += source to sourceType
            result?.let { return it }
            val jpeg = sourceType == "image/jpeg"
            val out = File.createTempFile("redrawn", if (jpeg) ".jpg" else ".png").apply { writeBytes(byteArrayOf(9)) }
            made += out
            return LogoRedrawResult.Ready(UploadSource(out, if (jpeg) "logo.jpg" else "logo.png", if (jpeg) "image/jpeg" else "image/png", photo = true))
        }
    }

    private val redraw = FakeRedraw()

    private fun picked(name: String = "logo.png", photo: Boolean = true, type: String = "image/png"): UploadSource =
        UploadSource(File.createTempFile("logo", name).apply { writeBytes(byteArrayOf(1, 2, 3)) }, name, type, photo = photo)

    private fun pdf(): UploadSource = picked("letterhead.pdf", photo = false, type = "application/pdf")

    private fun OrgSettingsEditController.pick(source: UploadSource) = pickLogo { source }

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
        leave = LeaveDefaultsBase(LeaveDefaultsDraft("25", 1, 12, carriesOver = false, maxCarry = "", regionId = "GB-ENG-WLS"), emptyList(), null, "5"),
    )

    private fun TestScope.controller(saves: FakeSaves = FakeSaves(), edit: OrgSettingsEditBase = base()): Pair<OrgSettingsEditController, FakeSaves> {
        val c = OrgSettingsEditController(saves, backgroundScope, redraw, backgroundScope)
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

    /** Known issue #1554: what a page under a notice's page is asked when a tab is tapped. */
    @Test fun aDraftIsUnsavedUntilItsSaveHasGoneThrough() = scope {
        val (c, saves) = controller()
        assertFalse(c.unsaved(OrgSettingsSave.Currency))
        c.currency("EUR")
        assertFalse("its own page only", c.unsaved(OrgSettingsSave.Hours))
        val server = CompletableDeferred<Unit>().also { saves.hold = it }
        c.save(OrgSettingsSave.Currency)
        assertTrue("not saved yet", c.unsaved(OrgSettingsSave.Currency))
        server.complete(Unit)
        assertFalse(c.unsaved(OrgSettingsSave.Currency))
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

    @Test fun theAbbreviationIsShownAsTheRulebookStoresIt() = scope {
        val (c, saves) = controller()
        c.companyAbbreviation("rac x")
        assertEquals("RAC", c.state.value.company!!.abbreviation)
        assertEquals("more was typed than it keeps", 1, c.state.value.abbreviationLimits)
        saves.abbreviationAnswer = AbbreviationInput("RAC", cutShort = false)
        c.companyAbbreviation("rac")
        assertEquals("RAC", c.state.value.company!!.abbreviation)
        assertEquals("only tidied", 1, c.state.value.abbreviationLimits)
        saves.abbreviationAnswer = null
        c.companyAbbreviation("rac x")
        assertEquals("with no answer it stays as typed", "rac x", c.state.value.company!!.abbreviation)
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

    @Test fun quickPressesOnCountsAsAreEachCounted() = scope {
        val (c, saves) = controller()
        c.weekendSameAsWeekday("saturday", false)
        assertEquals(JsonPrimitive(false), (c.currentHours()!!["saturday"] as JsonObject)["countsAsFollowsWeekday"])
        saves.weekendHold = CompletableDeferred()
        c.weekendCountsAsStep("saturday", up = false)
        c.weekendCountsAsStep("saturday", up = false)
        saves.weekendHold!!.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(JsonPrimitive(7.0), (c.currentHours()!!["saturday"] as JsonObject)["countsAsStandardHours"])
    }

    /** RULEBOOK §4.3 (1.19.0): Sunday takes Saturday's rules, lunch break included, and nothing of its own stays. */
    @Test fun sameSetupAsSaturdayCopiesSaturdaysRules() = scope {
        val (c, _) = controller()
        fun day(name: String) = c.currentHours()!![name] as JsonObject
        c.hoursField(listOf("saturday"), JsonObject(mapOf("allHoursAtMultiplierMode" to JsonPrimitive(true), "allHoursMultiplier" to JsonPrimitive(2), "breakPaid" to JsonPrimitive(false), "sameAsSaturday" to JsonPrimitive(false))))
        c.hoursField(listOf("sunday"), JsonObject(mapOf("allHoursAtMultiplierMode" to JsonPrimitive(false), "countsAsFollowsWeekday" to JsonPrimitive(true), "sameAsSaturday" to JsonPrimitive(false))))
        c.sundaySameAsSaturday(true)
        assertEquals(JsonObject(day("saturday") + ("sameAsSaturday" to JsonPrimitive(true))), day("sunday"))
        // Off again: Sunday keeps what it took.
        c.sundaySameAsSaturday(false)
        assertEquals(day("saturday"), day("sunday"))
    }

    /** No answer is not the same as still loading: the page says "Couldn't load the rules — try again". */
    @Test fun hoursWithNoAnswerSaySo() = scope {
        val (c, saves) = controller()
        assertFalse(c.state.value.hoursUnanswered)
        saves.hoursAnswer = false
        c.hoursField(listOf("standardDayStart"), JsonPrimitive("07:15"))
        assertTrue(c.state.value.hoursUnanswered)
        saves.hoursAnswer = true
        c.hoursField(listOf("standardDayStart"), JsonPrimitive("08:00"))
        assertFalse(c.state.value.hoursUnanswered)
    }

    @Test fun aPressStillAnsweringIsDroppedByClear() = scope {
        val (c, saves) = controller()
        saves.weekendHold = CompletableDeferred()
        c.weekendSameAsWeekday("sunday", true)
        c.discard()
        saves.weekendHold!!.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(null, c.state.value.hours)
    }

    /** The picker starts on the first day a change may start and never moves a day already picked; opening it changes nothing. */
    @Test fun theScheduleStartsOnTheFirstDayItMay() = scope {
        val (c, saves) = controller()
        c.openSchedule()
        assertEquals("2026-12-25" to "2026-12-25", c.state.value.firstScheduleDay to c.state.value.hoursFrom)
        assertFalse(c.state.value.dirty(OrgSettingsSave.Hours, base()))
        c.hoursFrom("2027-01-04")
        c.openSchedule()
        assertEquals("2027-01-04", c.state.value.hoursFrom)
        c.discard()
        saves.firstDay = null
        c.openSchedule()
        assertEquals("", c.state.value.hoursFrom)
    }

    @Test fun scheduleAndCancelGoThroughTheirOwnSaves() = scope {
        val (c, saves) = controller()
        c.hoursFrom(" 2027-01-04 ")
        c.scheduleHours()
        c.cancelScheduledHours()
        assertEquals(listOf("schedule:2027-01-04", "cancel"), saves.calls)
    }

    /** iOS goes back once the hours are saved or scheduled; never after a refusal, "Cancel scheduled change" or another page's save. */
    @Test fun onlyHoursSavedOrScheduledGoBack() = scope {
        val (c, saves) = controller()
        c.hoursField(listOf("saturday", "breakPaid"), JsonPrimitive(false))
        saves.answer = SettingsSave.Failed("Not saved")
        c.save(OrgSettingsSave.Hours)
        saves.answer = SettingsSave.Saved
        c.cancelScheduledHours()
        c.currency("EUR")
        c.save(OrgSettingsSave.Currency)
        assertEquals(3, saves.calls.size)
        assertEquals(0, c.state.value.hoursSaves)
        c.save(OrgSettingsSave.Hours)
        assertEquals(1, c.state.value.hoursSaves)
        // The page opened again starts from here: an earlier save never closes it.
        c.discard()
        assertEquals(1, c.state.value.hoursSaves)
        c.hoursFrom("2027-01-04")
        c.scheduleHours()
        assertEquals(2, c.state.value.hoursSaves)
    }

    /** iOS `cancelScheduledChange` says nothing once cancelled, at once or late; a refusal is still said, and hours being changed stay. */
    @Test fun cancellingAScheduledChangeNeverSaysTheHoursWereSaved() = scope {
        val (c, saves) = controller()
        c.hoursField(listOf("saturday", "breakPaid"), JsonPrimitive(false))
        val typed = c.state.value.hours
        c.cancelScheduledHours()
        assertEquals(listOf("cancel"), saves.calls)
        assertEquals(null, c.state.value.saving)
        assertEquals(null, c.state.value.notes[OrgSettingsSave.Hours])
        saves.answer = SettingsSave.Failed("No signal")
        c.cancelScheduledHours()
        assertEquals(OrgNote.Failed("No signal"), c.state.value.notes[OrgSettingsSave.Hours])
        val late = CompletableDeferred<SettingsSave>()
        saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
        c.cancelScheduledHours()
        assertEquals(OrgNote.WaitingForServer(red = false), c.state.value.notes[OrgSettingsSave.Hours])
        late.complete(SettingsSave.Saved)
        assertEquals(null, c.state.value.notes[OrgSettingsSave.Hours])
        assertEquals(typed, c.state.value.hours)
    }

    /** Hours waiting for the server stay on the page with what was typed; only the server's late yes goes back. */
    @Test fun hoursWaitingForTheServerGoBackOnlyOnceItSaysYes() = scope {
        for ((answer, backs) in listOf(SettingsSave.Saved to 1, SettingsSave.Failed("Not saved") to 0)) {
            val (c, saves) = controller()
            val late = CompletableDeferred<SettingsSave>()
            saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
            c.hoursField(listOf("saturday", "breakPaid"), JsonPrimitive(false))
            c.save(OrgSettingsSave.Hours)
            assertEquals("still waiting", 0, c.state.value.hoursSaves)
            assertEquals(OrgSettingsSave.Hours, c.state.value.saving)
            val typed = c.state.value.hours
            assertTrue("what was typed is kept", typed != null)
            late.complete(answer)
            assertNull(c.state.value.saving)
            assertEquals("$answer", backs, c.state.value.hoursSaves)
            assertEquals("$answer", if (backs == 0) typed else null, c.state.value.hours)
        }
    }

    /** A late refusal of "Cancel scheduled change" is said: on the page still open, and on the page left and opened again. */
    @Test fun aLateRefusalOfACancelIsSaid() = scope {
        for (left in listOf(false, true)) {
            val (c, saves) = controller()
            val late = CompletableDeferred<SettingsSave>()
            saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
            c.cancelScheduledHours()
            if (left) c.discard()
            assertEquals("left $left", OrgNote.WaitingForServer(red = false), c.state.value.notes[OrgSettingsSave.Hours])
            late.complete(SettingsSave.Failed("Not allowed"))
            assertEquals("left $left", OrgNote.Failed("Not allowed"), c.state.value.notes[OrgSettingsSave.Hours])
            assertEquals("left $left", null, c.state.value.saving)
            assertEquals("left $left", 0, c.state.value.hoursSaves)
        }
    }

    /**
     * Hours scheduled for a later date, the page left before the server answered: opened again it does not say "New
     * bookings will use these rules", untrue until that day. A refusal is said, and so are hours that apply now.
     */
    @Test fun scheduledHoursSavedAfterThePageWasLeftSayNothing() = scope {
        fun lateAnswer(answer: SettingsSave, act: OrgSettingsEditController.() -> Unit): OrgEditState {
            val (c, saves) = controller()
            val late = CompletableDeferred<SettingsSave>()
            saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
            c.act()
            c.discard()
            assertEquals(OrgNote.WaitingForServer(red = false), c.state.value.notes[OrgSettingsSave.Hours])
            late.complete(answer)
            return c.state.value
        }
        val schedule: OrgSettingsEditController.() -> Unit = { hoursFrom("2027-01-04"); scheduleHours() }
        val saved = lateAnswer(SettingsSave.Saved, schedule)
        assertEquals(null, saved.notes[OrgSettingsSave.Hours])
        assertEquals(null, saved.saving)
        assertEquals(OrgNote.Failed("Not allowed"), lateAnswer(SettingsSave.Failed("Not allowed"), schedule).notes[OrgSettingsSave.Hours])
        val now = lateAnswer(SettingsSave.Saved) { hoursField(listOf("saturday", "breakPaid"), JsonPrimitive(false)); save(OrgSettingsSave.Hours) }
        assertEquals(OrgNote.Saved, now.notes[OrgSettingsSave.Hours])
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

    /** iOS `addCustomItem`: the list is put in order as an item is added (known issue #73). */
    @Test fun anAddedItemTakesItsPlaceInOrder() = scope {
        val (c, _) = controller()
        for (item in listOf("Yard", " Depot", "Shop")) {
            c.newItem(item)
            c.addItem()
        }
        assertEquals(listOf("Depot", "Shop", "Yard"), c.state.value.schedule!!.customItems)
    }

    /** iOS ignores a name already there: its switch stays as it was. */
    @Test fun addingANameAlreadyThereLeavesItsSwitchAlone() = scope {
        val (c, _) = controller()
        c.newItem("Yard")
        c.addItem()
        c.schedule(c.state.value.schedule!!.copy(customItemEnabled = mapOf("Yard" to false)))
        c.newItem("Yard")
        c.addItem()
        assertEquals(listOf("Yard"), c.state.value.schedule!!.customItems)
        assertEquals(mapOf("Yard" to false), c.state.value.schedule!!.customItemEnabled)
    }

    /** The switch used to go back to where it stood when Add was tapped, and an item removed meanwhile came back. */
    @Test fun whatIsChangedWhileAnItemIsAddedStays() = scope {
        val (c, saves) = controller()
        c.newItem("Yard")
        c.addItem()
        saves.scheduleHold = CompletableDeferred()
        c.newItem("Depot")
        c.addItem()
        c.schedule(c.currentSchedule()!!.copy(showOffice = false))
        c.removeItem("Yard")
        saves.scheduleHold!!.complete(Unit)
        testScheduler.runCurrent()
        val schedule = c.state.value.schedule!!
        assertFalse(schedule.showOffice)
        assertEquals(listOf("Depot"), schedule.customItems)
        assertEquals(mapOf("Depot" to true), schedule.customItemEnabled)
    }

    /** Discarded while the rulebook was still answering: the answer does not bring the item back. */
    @Test fun discardWhileAnItemIsAddedDropsIt() = scope {
        val (c, saves) = controller()
        saves.scheduleHold = CompletableDeferred()
        c.newItem("Yard")
        c.addItem()
        c.discard()
        saves.scheduleHold!!.complete(Unit)
        testScheduler.runCurrent()
        assertNull(c.state.value.schedule)
    }

    /** It used to vanish without a word: Save was tapped before the rulebook had answered Add. */
    @Test fun anItemAddedAsASaveBeginsIsThereAfterIt() = scope {
        val (c, saves) = controller()
        saves.scheduleHold = CompletableDeferred()
        saves.optionsHold = CompletableDeferred()
        c.newItem("Yard")
        c.addItem()
        c.schedule(c.currentSchedule()!!.copy(showOffice = false))
        c.save(OrgSettingsSave.Schedule)
        saves.scheduleHold!!.complete(Unit)
        testScheduler.runCurrent()
        assertTrue(c.currentSchedule()!!.customItems.isEmpty())
        saves.optionsHold!!.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(listOf("Yard"), c.currentSchedule()!!.customItems)
        assertFalse("what was just saved stays", c.currentSchedule()!!.showOffice)
        assertTrue(c.state.value.dirty(OrgSettingsSave.Schedule, base()))
    }

    @Test fun noAnswerWhileAddingAnItemSaysSo() = scope {
        val (c, saves) = controller()
        saves.scheduleAnswer = false
        c.newItem("Yard")
        c.addItem()
        assertEquals(OrgNote.RulesUnavailable, c.state.value.notes[OrgSettingsSave.Schedule])
        assertNull(c.state.value.schedule)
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

    @Test fun anEditedDraftNeverChangesTheModesByItself() = scope {
        val (c, saves) = controller()
        // Only `payRunMode` (the rulebook's switch) changes the pair; another edit keeps it as it is.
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

    /** 1.146.0 (P116): choosing how pay runs asks the rulebook and saves the pair it gives. */
    @Test fun aChosenModeIsTheRulebooksPairAndIsSaved() = scope {
        val (c, saves) = controller()
        c.payRunMode("recurring_timeframe")
        assertEquals("recurring_timeframe" to "recurring_date", c.state.value.payRuns!!.runMode to c.state.value.payRuns!!.payDateMode)
        assertTrue(c.state.value.dirty(OrgSettingsSave.PayRuns, base()))
        // The mode already in use asks nothing.
        c.payRunMode("recurring_timeframe")
        assertEquals(1, saves.modeAsks.size)
        // A later edit keeps the switched pair.
        c.payRuns(c.currentPayRuns()!!.copy(note = "x"))
        c.save(OrgSettingsSave.PayRuns)
        assertEquals("recurring_timeframe", saves.payRunsCall!!.first.runMode)
        assertEquals("recurring_date", saves.payRunsCall!!.first.payDateMode)
        assertEquals("x", saves.payRunsCall!!.first.note)
    }

    /** Step 3's own choice (iOS `dateModeButton`): the run mode stays, and a stored pair that does not fit can be put right. */
    @Test fun theChosenPaymentDateIsSavedWithTheSameRunMode() = scope {
        val (c, saves) = controller(edit = base(payRuns = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"), payDateMode = "recurring_date")))
        c.payDateMode("recurring_date")
        assertNull("the choice already in use changes nothing", c.state.value.payRuns)
        c.payDateMode("specific_dates")
        assertTrue(saves.modeAsks.isEmpty())
        c.save(OrgSettingsSave.PayRuns)
        assertEquals("date_ranges" to "specific_dates", saves.payRunsCall!!.first.runMode to saves.payRunsCall!!.first.payDateMode)
    }

    @Test fun atAGlanceFollowsTheUnsavedChoices() = scope {
        // Review of #372 (M3): iOS `currentRunLine` over the draft, in the organisation's zone.
        val (c, saves) = controller(edit = base(payRuns = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"))))
        assertEquals(PayRunGlance.Current("Thu 1 Jan – Thu 15 Jan · paid Tue 20 Jan", listOf("1 to 15", "16 to 31")), c.state.value.payRunGlance)
        c.payRunMode("recurring_timeframe")
        assertEquals(PayRunGlance.Current("Mon 29 Dec – Sun 4 Jan · paid Fri 9 Jan", listOf("weekly")), c.state.value.payRunGlance)
        assertEquals("In arrears", c.state.value.payRunWeek)
        saves.weekAnswer = null
        c.payRuns(c.currentPayRuns()!!.copy(note = "w"))
        assertEquals("no words for the week", PayRunGlance.RulesUnavailable, c.state.value.payRunGlance)
        saves.weekAnswer = "In arrears"
        assertEquals("recurring_timeframe" to session.timeZone, saves.glanceAsks.last().let { it.first.runMode to it.second })
        c.payRunMode("date_ranges")
        assertEquals(PayRunGlance.Current("Thu 1 Jan – Thu 15 Jan · paid Tue 20 Jan", listOf("1 to 15", "16 to 31")), c.state.value.payRunGlance)
        saves.glanceConfigured = false
        c.payRuns(c.currentPayRuns()!!.copy(note = "y"))
        assertEquals(PayRunGlance.NotConfigured, c.state.value.payRunGlance)
        saves.glanceAnswers = false
        c.payRuns(c.currentPayRuns()!!.copy(note = "x"))
        assertEquals(PayRunGlance.RulesUnavailable, c.state.value.payRunGlance)
        // The runs' own lines not answered: the card says so too, and never shows the current run alone as if there were none.
        saves.glanceAnswers = true
        saves.glanceConfigured = true
        saves.linesAnswer = false
        c.payRunMode("recurring_timeframe")
        assertEquals(PayRunGlance.RulesUnavailable, c.state.value.payRunGlance)
    }

    private val twoRuns = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"), payePayday = "25")

    /** P788, iOS `PaymentRunMonthStrip`: the days of the month follow the choices, saved or not. */
    @Test fun theStripFollowsTheUnsavedDays() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        assertEquals(stripOf(twoRuns), c.state.value.payRunStrip)
        val short = twoRuns.copy(ranges = listOf("1" to "15", "16" to "30"))
        c.payRuns(short)
        assertEquals(stripOf(short), c.state.value.payRunStrip)
        // An answer that comes once the days were changed again is not theirs.
        val hold = CompletableDeferred<Unit>().also { saves.stripHold = it }
        c.payRuns(twoRuns.copy(ranges = listOf("1" to "10", "11" to "31")))
        saves.stripHold = null
        c.payRuns(short)
        hold.complete(Unit)
        assertEquals(stripOf(short), c.state.value.payRunStrip)
        c.discard()
        assertEquals("back to what is saved", stripOf(twoRuns), c.state.value.payRunStrip)
    }

    /** 16 days to a row as on the iPhone; 8 on a phone too narrow for two figures in 16, all 31 on a wide screen. */
    @Test fun theStripHasRoomForItsNumbers() =
        assertEquals(listOf(8, 16, 16, 31), listOf(232, 272, 323, 600).map { stripDaysPerRow(it.dp) })

    @Test fun aWeeklyRunHasNoStrip() = scope {
        val (c, _) = controller(edit = base(payRuns = twoRuns))
        c.payRunMode("recurring_timeframe")
        assertNull(c.state.value.payRunStrip)
        c.payRunMode("date_ranges")
        assertEquals(stripOf(twoRuns), c.state.value.payRunStrip)
    }

    /** No answer for the strip: it says so, the days can still be changed and saved, and "Try again" asks for it. */
    @Test fun noAnswerLeavesTheFieldsUsable() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        saves.stripAnswers = false
        val other = twoRuns.copy(ranges = listOf("1" to "10", "11" to "31"))
        c.payRuns(other)
        assertEquals(PayRunStrip.RulesUnavailable, c.state.value.payRunStrip)
        assertNull("nothing else is held back", c.state.value.payRunCheck)
        assertEquals(other, c.currentPayRuns())
        saves.stripAnswers = true
        c.askAgain()
        assertEquals(stripOf(other), c.state.value.payRunStrip)
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(other.ranges, saves.payRunsCall!!.first.ranges)
    }

    /** iOS `inlineValidationError`: the check of the unsaved payment runs, never of the saved ones or of a PAYE pick alone. */
    @Test fun thePageSaysWhatStopsASaveWhileItIsChanged() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        assertNull(c.state.value.payRunCheck)
        c.payRuns(c.currentPayRuns()!!.copy(payePayday = "28"))
        assertEquals("the saved payment runs are not checked", emptyList<PayRunsDraft>(), saves.checkAsks)
        c.payRuns(c.currentPayRuns()!!.copy(ranges = listOf("1" to "15", "16" to "30")))
        assertEquals(PayRunCheck.Refused(REFUSED), c.state.value.payRunCheck)
        c.payRuns(c.currentPayRuns()!!.copy(ranges = listOf("1" to "14", "15" to "31")))
        assertNull("the rule has nothing against it", c.state.value.payRunCheck)
        saves.checkAnswers = false
        c.payRuns(c.currentPayRuns()!!.copy(note = "x"))
        assertEquals("no answer is never taken as nothing wrong", PayRunCheck.RulesUnavailable, c.state.value.payRunCheck)
        c.payRuns(twoRuns)
        assertNull("back to what is saved", c.state.value.payRunCheck)
    }

    /** 1.201.0: a weekly payment run shorter than a week, in the rulebook's words, gone once it covers the week. */
    @Test fun aWeeklyRunShorterThanAWeekIsSaidOnThePage() = scope {
        val (c, _) = controller(edit = base(payRuns = twoRuns))
        c.payRunMode("recurring_timeframe")
        val whole = c.currentPayRuns()!!.copy(recurringStart = "monday", recurringEnd = "sunday")
        c.payRuns(whole.copy(recurringEnd = "friday"))
        assertEquals(PayRunCheck.Refused(WHOLE_WEEK), c.state.value.payRunCheck)
        c.payRuns(whole)
        assertNull(c.state.value.payRunCheck)
    }

    @Test fun aCheckOfAnEarlierDraftIsDropped() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        val hold = CompletableDeferred<Unit>().also { saves.checkHold = it }
        c.payRuns(twoRuns.copy(ranges = listOf("1" to "15", "16" to "30")))
        c.payRuns(twoRuns)
        hold.complete(Unit)
        assertNull(c.state.value.payRunCheck)
        c.payRuns(twoRuns.copy(ranges = listOf("1" to "15", "16" to "30")))
        assertEquals(PayRunCheck.Refused(REFUSED), c.state.value.payRunCheck)
        c.discard()
        assertNull(c.state.value.payRunCheck)
    }

    /** iOS "Keep Day 25": the pick goes back to the saved payday, and there is nothing left to save. */
    @Test fun aPickedPaydayCanBeDropped() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        c.payRuns(c.currentPayRuns()!!.copy(payePayday = "28"))
        assertTrue(c.state.value.dirty(OrgSettingsSave.PayRuns, base(payRuns = twoRuns)))
        c.payRuns(c.currentPayRuns()!!.copy(payePayday = "25"))
        assertFalse(c.state.value.dirty(OrgSettingsSave.PayRuns, base(payRuns = twoRuns)))
        c.save(OrgSettingsSave.PayRuns)
        assertNull(saves.payRunsCall)
    }

    // MARK: Somebody else saves while a page is being changed (known issue #845)

    /** Fails without the fix: the old payday 25 went back over the 28 somebody else had just saved. */
    @Test fun aPaydaySavedElsewhereIsNeverWrittenBack() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        c.payRuns(c.currentPayRuns()!!.copy(note = "Submit price work by Thursday"))
        val now = base(payRuns = twoRuns.copy(payePayday = "28", reminderDays = 3))
        c.baseChanged(now)
        assertEquals("nobody picked a payday here", "28", c.state.value.payRuns!!.payePayday)
        assertEquals("the reminder's line follows too", "3 days before", c.state.value.reminderSummary)
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(Triple(twoRuns.copy(note = "Submit price work by Thursday", payePayday = "28", reminderDays = 3), false, false), saves.payRunsCall)
    }

    /** iOS `paydayPick`: a pick stays whatever is saved elsewhere, until the server has that very day. */
    @Test fun aPickedPaydayStaysUntilTheServerHasIt() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        c.payRuns(c.currentPayRuns()!!.copy(payePayday = "10"))
        c.baseChanged(base(payRuns = twoRuns.copy(payePayday = "28", note = "New")))
        assertEquals("10" to "New", c.currentPayRuns()!!.let { it.payePayday to it.note })
        c.save(OrgSettingsSave.PayRuns)
        assertEquals("10" to true, saves.payRunsCall!!.let { it.first.payePayday to it.third })

        c.payRuns(twoRuns.copy(payePayday = "10", note = "New"))
        c.baseChanged(base(payRuns = twoRuns.copy(payePayday = "10", note = "New")))
        c.baseChanged(base(payRuns = twoRuns.copy(payePayday = "12", note = "New")))
        assertEquals("the pick was saved elsewhere: nothing is left of it", "12", c.currentPayRuns()!!.payePayday)
        assertFalse(c.state.value.dirty(OrgSettingsSave.PayRuns, base(payRuns = twoRuns.copy(payePayday = "12", note = "New"))))
    }

    /** iOS `draft == baseline`. Fails without the fix: after "Keep Day 25" the page held on to 25 as an unsaved change. */
    @Test fun anUnchangedDraftFollowsTheServer() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        c.payRuns(twoRuns.copy(payePayday = "28"))
        c.payRuns(twoRuns)
        val now = base(payRuns = twoRuns.copy(payePayday = "28", ranges = listOf("1" to "14", "15" to "31")))
        c.baseChanged(now)
        assertEquals(now.payRuns, c.currentPayRuns())
        assertFalse(c.state.value.dirty(OrgSettingsSave.PayRuns, now))
        c.save(OrgSettingsSave.PayRuns)
        assertNull(saves.payRunsCall)
    }

    /** The runs, payment dates and reminders are one choice, checked as a whole: changed here, they stay as chosen (as iOS). */
    @Test fun theRunsStayWholeWhileThePartsNobodyTouchedFollow() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        c.payRuns(twoRuns.copy(ranges = listOf("1" to "10", "11" to "31")))
        val elsewhere = twoRuns.copy(paymentDates = listOf("25", "10"), note = "New", reminderDays = 1)
        c.baseChanged(base(payRuns = elsewhere))
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(Triple(twoRuns.copy(ranges = listOf("1" to "10", "11" to "31"), note = "New", reminderDays = 1), false, false), saves.payRunsCall)
        // The other way round: only the note was changed here, so the runs are the ones saved elsewhere.
        c.payRuns(c.currentPayRuns()!!.copy(note = "Mine"))
        val weekly = elsewhere.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date", timesheetSubmission = JsonArray(listOf(JsonPrimitive("row"))))
        c.baseChanged(base(payRuns = weekly))
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(weekly.copy(note = "Mine"), saves.payRunsCall!!.first)
    }

    @Test fun aSaveElsewhereWhileTheRulebookAnswersLosesNoChoice() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        val hold = CompletableDeferred<Unit>().also { saves.datesHold = it }
        c.paymentDate(0, "22")
        c.baseChanged(base(payRuns = twoRuns.copy(payePayday = "28")))
        hold.complete(Unit)
        assertEquals("the rulebook's answer", "moved", c.currentPayRuns()!!.note)
        assertEquals(listOf("22", "5") to "28", c.currentPayRuns()!!.let { it.paymentDates to it.payePayday })
    }

    /** Fails without the fix: each page saves all its fields, so the ones nobody touched here went back as they were. */
    @Test fun everyPageKeepsWhatSomebodyElseSaved() = scope {
        val (c, saves) = controller()
        val start = base()
        c.company(start.company.copy(name = "Acme Build"))
        c.schedule(start.scheduleOptions.copy(showOffice = false))
        c.cutOff(start.cutOff.copy(saturday = true))
        c.leave(start.leave!!.draft.copy(days = "28"))
        c.warnings(start.warnings!!.copy(detectClashes = false))
        val now = start.copy(
            company = start.company.copy(abbreviation = "ACM", hasOfficeAddress = true, line1 = "1 High St", city = "Leeds", countryCode = "IE", regionId = "IE"),
            scheduleOptions = ScheduleOptionsDraft(showSiteSurvey = false, customItems = listOf("Yard"), customItemEnabled = mapOf("Yard" to true)),
            cutOff = CutOffDraft(on = false, minutes = 570),
            leave = start.leave!!.copy(draft = LeaveDefaultsDraft("25", 4, 3, carriesOver = true, maxCarry = "5", regionId = "GB-SCT")),
            warnings = WarningsDraft(mode = "endOfWorkingWeek", days = 9, includeWeekends = true, excluded = listOf("u2"), coverage = WeekendCoverDraft(CoverDraft(true), CoverDraft(false))),
        )
        c.baseChanged(now)
        for (page in listOf(OrgSettingsSave.Company, OrgSettingsSave.Schedule, OrgSettingsSave.CutOff, OrgSettingsSave.Leave, OrgSettingsSave.Warnings)) c.save(page)
        assertEquals(now.company.copy(name = "Acme Build"), saves.written[OrgSettingsSave.Company])
        assertEquals(now.scheduleOptions.copy(showOffice = false), saves.written[OrgSettingsSave.Schedule])
        assertEquals(now.cutOff.copy(saturday = true), saves.written[OrgSettingsSave.CutOff])
        assertEquals(now.leave!!.draft.copy(days = "28"), saves.written[OrgSettingsSave.Leave])
        assertEquals(now.warnings!!.copy(detectClashes = false), saves.warningsCall)
    }

    @Test fun everyUnchangedDraftFollowsTheServer() = scope {
        val (c, saves) = controller()
        val start = base()
        c.company(start.company.copy(name = "x")); c.company(start.company)
        c.currency("EUR"); c.currency("GBP")
        c.hoursField(listOf("standardDayStart"), JsonPrimitive("08:00")); c.hoursField(listOf("standardDayStart"), JsonPrimitive("07:30"))
        c.schedule(start.scheduleOptions); c.cutOff(start.cutOff); c.leave(start.leave!!.draft); c.warnings(start.warnings!!)
        val now = start.copy(
            company = start.company.copy(name = "New"), currencyCode = "EUR", policy = JsonObject(mapOf("standardDayStart" to JsonPrimitive("06:00"))),
            scheduleOptions = ScheduleOptionsDraft(showOffice = false), cutOff = CutOffDraft(on = false),
            leave = start.leave!!.copy(draft = start.leave!!.draft.copy(days = "30")), warnings = start.warnings!!.copy(days = 9),
        )
        c.baseChanged(now)
        for (page in OrgSettingsSave.entries) {
            assertFalse("$page", c.state.value.dirty(page, now))
            c.save(page)
        }
        assertEquals(emptyList<String>(), saves.calls)
        assertEquals(now.policy, c.currentHours())
    }

    /** Somebody else saved the very thing changed here, and it is typed back: nothing is unsaved, and the page has theirs. */
    @Test fun aBoxTypedBackIsNotUnsavedThoughSomebodyElseSavedMeanwhile() = scope {
        val (c, saves) = controller()
        val start = base()
        c.company(start.company.copy(name = "x"))
        c.schedule(start.scheduleOptions.copy(customItems = listOf("Yard")))
        c.leave(start.leave!!.draft.copy(days = "28"))
        c.payRuns(start.payRuns!!.copy(note = "x"))
        val now = start.copy(
            company = start.company.copy(name = "New"), scheduleOptions = ScheduleOptionsDraft(customItems = listOf("Shed")),
            leave = start.leave!!.copy(draft = start.leave!!.draft.copy(days = "30")), payRuns = start.payRuns!!.copy(note = "Theirs"),
        )
        c.baseChanged(now)
        assertTrue(c.unsaved(OrgSettingsSave.Company))
        c.company(c.currentCompany()!!.copy(name = "Acme"))
        c.schedule(c.currentSchedule()!!.copy(customItems = emptyList()))
        c.leave(c.currentLeave()!!.copy(days = "25"))
        c.payRuns(c.currentPayRuns()!!.copy(note = ""))
        for (page in OrgSettingsSave.entries) assertFalse("$page", c.unsaved(page))
        assertEquals(now.company, c.currentCompany())
        assertEquals(now.payRuns, c.currentPayRuns())
        // Changed again, it is a change of what is saved now.
        c.company(now.company.copy(name = "Newer"))
        c.save(OrgSettingsSave.Company)
        assertEquals("New", (saves.opened[OrgSettingsSave.Company] as CompanyDraft).name)
    }

    /**
     * A choice put back on purpose, with another one saved meanwhile: it stays, unsaved, as a change of what is saved now. A part
     * of the page nobody chose follows the server.
     */
    @Test fun aChoicePutBackStaysAgainstWhatSomebodyElseSaved() = scope {
        val (c, saves) = controller()
        val start = base()
        c.currency("USD")
        c.company(start.company.copy(countryCode = "IE", regionId = "IE"))
        c.schedule(start.scheduleOptions.copy(showOffice = false, showSiteSurvey = false))
        c.cutOff(start.cutOff.copy(minutes = 600))
        c.leave(start.leave!!.draft.copy(regionId = "GB-SCT"))
        c.payRuns(start.payRuns!!.copy(paymentDates = listOf("22", "5")))
        c.warnings(start.warnings!!.copy(mode = "endOfWorkingWeek", days = 8))
        val now = start.copy(
            currencyCode = "EUR", company = start.company.copy(countryCode = "FR", regionId = "FR"), scheduleOptions = ScheduleOptionsDraft(showOffice = false),
            cutOff = CutOffDraft(minutes = 570), leave = start.leave!!.copy(draft = start.leave!!.draft.copy(regionId = "GB-NIR")),
            payRuns = start.payRuns!!.copy(paymentDates = listOf("25", "7")), warnings = start.warnings!!.copy(days = 9),
        )
        c.baseChanged(now)
        c.currency("GBP")
        c.company(c.currentCompany()!!.copy(countryCode = "GB", regionId = "GB-ENG-WLS"))
        c.schedule(c.currentSchedule()!!.copy(showOffice = true))
        c.cutOff(c.currentCutOff()!!.copy(minutes = null))
        c.leave(c.currentLeave()!!.copy(regionId = "GB-ENG-WLS"))
        c.payRuns(c.currentPayRuns()!!.copy(paymentDates = listOf("20", "5")))
        c.warnings(c.currentWarnings()!!.copy(days = 7))
        val pages = OrgSettingsSave.entries - OrgSettingsSave.Hours
        for (page in pages) assertTrue("$page", c.unsaved(page))
        assertEquals("GBP", c.state.value.currency)
        for (page in pages) c.save(page)
        assertTrue("currency:GBP" in saves.calls)
        fun <T> change(page: OrgSettingsSave, draft: Any?, part: (T) -> Any?) = @Suppress("UNCHECKED_CAST") (part(saves.opened[page] as T) to part(draft as T))
        assertEquals("FR" to "GB", change<CompanyDraft>(OrgSettingsSave.Company, saves.written[OrgSettingsSave.Company]) { it.countryCode })
        assertEquals(false to true, change<ScheduleOptionsDraft>(OrgSettingsSave.Schedule, saves.written[OrgSettingsSave.Schedule]) { it.showOffice })
        assertEquals(570 to null, change<CutOffDraft>(OrgSettingsSave.CutOff, saves.written[OrgSettingsSave.CutOff]) { it.minutes })
        assertEquals("GB-NIR" to "GB-ENG-WLS", change<LeaveDefaultsDraft>(OrgSettingsSave.Leave, saves.written[OrgSettingsSave.Leave]) { it.regionId })
        // The second run's date was never touched here: it is no change, so the save leaves theirs.
        assertEquals(listOf("25", "5") to listOf("20", "5"), change<PayRunsDraft>(OrgSettingsSave.PayRuns, saves.payRunsCall!!.first) { it.paymentDates })
        assertEquals(9 to 7, change<WarningsDraft>(OrgSettingsSave.Warnings, saves.warningsCall) { it.days })
    }

    /**
     * A timesheet reminder of the admin's own, moved to the 3rd and tapped back to the 2nd while a colleague chose the 4th and
     * another time. Fails without the fix: the page jumped to the 4th, with nothing left to save.
     */
    @Test fun aReminderDayTappedBackStaysAgainstAColleagues() = scope {
        fun row(day: Int, minutes: Int) = JsonObject(mapOf("deadlineDay" to JsonPrimitive(day), "deadlineMinutes" to JsonPrimitive(minutes), "customised" to JsonPrimitive(true)))
        fun runs(first: JsonObject, second: JsonObject = row(20, 540)) = twoRuns.copy(timesheetSubmission = JsonArray(listOf(first, second)))
        val (c, saves) = controller(edit = base(payRuns = runs(row(2, 540))))
        c.deadline(0, SheetDeadlineEdit(deadlineDay = 3))
        val now = runs(row(4, 600), row(21, 540))
        c.baseChanged(base(payRuns = now))
        c.deadline(0, SheetDeadlineEdit(deadlineDay = 2))
        assertTrue(c.unsaved(OrgSettingsSave.PayRuns))
        c.save(OrgSettingsSave.PayRuns)
        // The day is a change of what is saved now; the time and the second run were never touched here, so the save leaves theirs.
        assertEquals(runs(row(4, 540)), saves.opened[OrgSettingsSave.PayRuns])
        assertEquals(runs(row(2, 540)), saves.payRunsCall!!.first)
    }

    /**
     * The reminder went along with a payment day, or the run mode, that was changed and put back, while a colleague chose the
     * 12th for it: nothing was chosen in it here, so theirs shows and nothing is left to save. Fails without the fix: the 10th
     * that belongs to the payment day stayed, and Save put it over theirs.
     */
    @Test fun aReminderMovedByThePaymentDayIsNoChoice() = scope {
        fun rows(day: Int) = JsonArray(listOf(JsonObject(mapOf("deadlineDay" to JsonPrimitive(day)))))
        val opened = twoRuns.copy(paymentDates = listOf("15", "5"), recurringPayDay = "friday", timesheetSubmission = rows(10))
        val there = listOf<(OrgSettingsEditController) -> Unit>({ it.paymentDate(0, "16") }, { it.recurringPayDay("monday") }, { it.payRunMode("recurring_timeframe"); it.recurringPayDay("monday") })
        val back = listOf<(OrgSettingsEditController) -> Unit>({ it.paymentDate(0, "15") }, { it.recurringPayDay("friday") }, { it.recurringPayDay("friday"); it.payRunMode("date_ranges") })
        for ((change, putBack) in there zip back) {
            val (c, saves) = controller(edit = base(payRuns = opened))
            saves.rowsFor = mapOf("15" to rows(10), "16" to rows(11), "friday" to rows(10), "monday" to rows(11))
            change(c)
            assertEquals(rows(11), c.currentPayRuns()!!.timesheetSubmission)
            val now = opened.copy(timesheetSubmission = rows(12))
            c.baseChanged(base(payRuns = now))
            putBack(c)
            // The stand-in's own mark on a moved date.
            c.payRuns(c.currentPayRuns()!!.copy(note = opened.note))
            assertEquals(now, c.currentPayRuns())
            assertFalse(c.unsaved(OrgSettingsSave.PayRuns))
        }
    }

    /**
     * Known issue 1652: the payment day is put back while a colleague saved another day, with the reminder that goes with theirs.
     * The day put back is saved with its own reminder; one the colleague chose by hand stays theirs, and one chosen here is
     * saved. Fails without the fix: the reminder read as no change, so Save left the colleague's 14th beside the 15th.
     */
    @Test fun aPaymentDayPutBackOverAColleaguesTakesItsOwnReminder() = scope {
        fun rows(day: Int, own: Boolean = false) = JsonArray(listOf(JsonObject(mapOf("deadlineDay" to JsonPrimitive(day)) + if (own) mapOf("customised" to JsonPrimitive(true)) else emptyMap())))
        val opened = twoRuns.copy(paymentDates = listOf("15", "5"), recurringPayDay = "friday", timesheetSubmission = rows(10))
        val date = Triple<(OrgSettingsEditController) -> Unit, (OrgSettingsEditController) -> Unit, PayRunsDraft>({ it.paymentDate(0, "16") }, { it.paymentDate(0, "15") }, opened.copy(paymentDates = listOf("20", "5")))
        val weekday = Triple<(OrgSettingsEditController) -> Unit, (OrgSettingsEditController) -> Unit, PayRunsDraft>({ it.recurringPayDay("monday") }, { it.recurringPayDay("friday") }, opened.copy(recurringPayDay = "tuesday"))
        for ((change, putBack, elsewhere) in listOf(date, weekday)) for (theirs in listOf(rows(14), rows(3, own = true))) {
            val (c, saves) = controller(edit = base(payRuns = opened))
            saves.rowsFor = mapOf("15" to rows(10), "16" to rows(11), "friday" to rows(10), "monday" to rows(11))
            change(c)
            c.baseChanged(base(payRuns = elsewhere.copy(timesheetSubmission = theirs)))
            putBack(c)
            val shown = c.currentPayRuns()!!
            assertEquals("15" to "friday", shown.paymentDates[0] to shown.recurringPayDay)
            assertEquals(if (theirs == rows(14)) rows(10) else theirs, shown.timesheetSubmission)
            c.save(OrgSettingsSave.PayRuns)
            assertEquals("told from what is saved now", theirs, (saves.opened[OrgSettingsSave.PayRuns] as PayRunsDraft).timesheetSubmission)
            assertEquals(shown.timesheetSubmission, saves.payRunsCall!!.first.timesheetSubmission)
        }
        // A reminder of the admin's own, chosen here, stays what was chosen.
        val (c, saves) = controller(edit = base(payRuns = opened))
        saves.rowsFor = mapOf("15" to rows(10), "16" to rows(11))
        c.paymentDate(0, "16")
        c.deadline(0, SheetDeadlineEdit(deadlineDay = 8))
        c.baseChanged(base(payRuns = opened.copy(paymentDates = listOf("20", "5"), timesheetSubmission = rows(14))))
        c.paymentDate(0, "15")
        assertEquals(rows(8, own = true), c.currentPayRuns()!!.timesheetSubmission)
    }

    /** What the rulebook makes of the words typed goes to their own box, which takes no other words while it is typed in. */
    @Test fun theRulebooksWritingOfWhatWasTypedIsToldToItsBox() = scope {
        val (c, _) = controller()
        c.companyAbbreviation("race")
        assertEquals("race" to "RAC", c.state.value.abbreviationShown)
        c.companyPostcode("ls1 1aa")
        assertEquals("ls1 1aa" to c.currentCompany()!!.postcode, c.state.value.postcodeShown)
    }

    /** Unticked and ticked again, a person stands last in the list: that is no change. */
    @Test fun aPersonUntickedAndTickedAgainIsNotUnsaved() = scope {
        val (c, _) = controller(edit = base().copy(warnings = base().warnings!!.copy(excluded = listOf("u1", "u2"))))
        c.excluded(listOf("u2"))
        assertTrue(c.unsaved(OrgSettingsSave.Warnings))
        c.excluded(listOf("u2", "u1"))
        assertFalse(c.unsaved(OrgSettingsSave.Warnings))
    }

    /**
     * The phone shows a save as done while the server decides (Firestore), then puts the old value back when it refuses: what was
     * chosen here stays, still to be saved.
     */
    @Test fun aRefusedSaveKeepsTheChoiceWhenTheServerPutsTheOldValueBack() = scope {
        val (c, saves) = controller()
        val hold = CompletableDeferred<Unit>().also { saves.optionsHold = it }
        c.schedule(base().scheduleOptions.copy(showOffice = false))
        c.save(OrgSettingsSave.Schedule)
        c.baseChanged(base().copy(scheduleOptions = ScheduleOptionsDraft(showOffice = false)))
        saves.answer = SettingsSave.Failed("Missing or insufficient permissions.", "permission-denied")
        hold.complete(Unit)
        c.baseChanged(base().copy(scheduleOptions = ScheduleOptionsDraft(showSiteSurvey = false)))
        assertEquals(ScheduleOptionsDraft(showOffice = false, showSiteSurvey = false), c.state.value.schedule)
        assertTrue(c.state.value.dirty(OrgSettingsSave.Schedule, base()))
    }

    // What a save writes when two people changed the same thing, as `settingsWithMyChanges` answers: what differs from what the
    // page was opened with is taken, a list of people or places one by one, and the rest stays as it is stored now.

    private fun <V> kept(opened: V, stored: V, draft: V): V = if (draft == opened) stored else draft

    private fun keptEach(opened: List<String>, stored: List<String>, draft: List<String>) =
        stored.filter { it in draft || it !in opened } + draft.filter { it !in opened && it !in stored }

    private fun FakeSaves.placesWritten(stored: ScheduleOptionsDraft) =
        keptEach((opened[OrgSettingsSave.Schedule] as ScheduleOptionsDraft).customItems, stored.customItems, (written[OrgSettingsSave.Schedule] as ScheduleOptionsDraft).customItems)

    private fun places(vararg names: String) = ScheduleOptionsDraft(customItems = names.toList(), customItemEnabled = names.associateWith { true })

    /** Fails without the cure: the colleague's Barn read as a place taken off here, and Save deleted it. */
    @Test fun aPlaceAColleagueAddsWhileMineIsUnsavedStays() = scope {
        val (c, saves) = controller(edit = base().copy(scheduleOptions = places("Yard", "Shed")))
        c.schedule(places("Yard", "Depot"))
        c.baseChanged(base().copy(scheduleOptions = places("Yard", "Shed", "Barn")))
        // And again, before this page is saved.
        val now = places("Yard", "Shed", "Barn", "Mill")
        c.baseChanged(base().copy(scheduleOptions = now))
        c.save(OrgSettingsSave.Schedule)
        assertEquals("mine added and taken off, theirs kept", listOf("Yard", "Barn", "Mill", "Depot"), saves.placesWritten(now))
    }

    /** What was chosen is still chosen after the server refused it, and what a colleague saved meanwhile is still theirs. */
    @Test fun aRefusedSaveTriedAgainKeepsTheColleaguesPlace() = scope {
        val (c, saves) = controller(edit = base().copy(scheduleOptions = places("Yard")))
        val hold = CompletableDeferred<Unit>().also { saves.optionsHold = it }
        saves.answer = SettingsSave.Failed("Missing or insufficient permissions.", "permission-denied")
        c.schedule(places("Yard", "Depot"))
        c.save(OrgSettingsSave.Schedule)
        c.baseChanged(base().copy(scheduleOptions = places("Yard", "Depot")))
        hold.complete(Unit)
        val now = places("Yard", "Barn")
        c.baseChanged(base().copy(scheduleOptions = now))
        c.save(OrgSettingsSave.Schedule)
        assertEquals(listOf("Yard", "Barn", "Depot"), saves.placesWritten(now))
        // Accepted this time: the next change starts from what is saved, a colleague's later removal included.
        saves.answer = SettingsSave.Saved
        c.save(OrgSettingsSave.Schedule)
        assertNull(c.state.value.schedule)
        c.baseChanged(base().copy(scheduleOptions = places("Yard", "Barn", "Depot")))
        c.schedule(places("Yard", "Barn", "Depot", "Mill"))
        c.baseChanged(base().copy(scheduleOptions = places("Yard", "Depot")))
        c.save(OrgSettingsSave.Schedule)
        assertEquals(listOf("Yard", "Depot", "Mill"), saves.placesWritten(places("Yard", "Depot")))
    }

    /** An item added as a save began joins the page as it is stored once that save is through, a colleague's place with it. */
    @Test fun anItemAddedAsASaveBeginsKeepsTheColleaguesPlace() = scope {
        val (c, saves) = controller(edit = base().copy(scheduleOptions = places("Yard")))
        saves.scheduleHold = CompletableDeferred()
        saves.optionsHold = CompletableDeferred()
        c.newItem("Depot")
        c.addItem()
        c.schedule(places("Yard", "Mill"))
        c.save(OrgSettingsSave.Schedule)
        saves.scheduleHold!!.complete(Unit)
        testScheduler.runCurrent()
        val now = places("Yard", "Barn", "Mill")
        c.baseChanged(base().copy(scheduleOptions = now))
        saves.optionsHold!!.complete(Unit)
        testScheduler.runCurrent()
        c.save(OrgSettingsSave.Schedule)
        assertEquals(listOf("Yard", "Barn", "Mill", "Depot"), saves.placesWritten(now))
    }

    /** Fails without the cure: a person the colleague had just left out of the warnings was warned about again. */
    @Test fun aPersonAColleagueLeavesOutOfTheWarningsStaysOut() = scope {
        val start = base().warnings!!.copy(excluded = listOf("u1", "u2"))
        val (c, saves) = controller(edit = base().copy(warnings = start))
        c.excluded(listOf("u1", "u3"))
        val now = start.copy(excluded = listOf("u1", "u2", "u4"))
        c.baseChanged(base().copy(warnings = now))
        c.save(OrgSettingsSave.Warnings)
        val opened = saves.opened[OrgSettingsSave.Warnings] as WarningsDraft
        assertEquals(listOf("u1", "u4", "u3"), keptEach(opened.excluded, now.excluded, saves.warningsCall!!.excluded))
    }

    private fun FakeSaves.addressWritten(stored: CompanyDraft): List<String> {
        val opened = opened[OrgSettingsSave.Company] as CompanyDraft
        val draft = written[OrgSettingsSave.Company] as CompanyDraft
        return listOf(CompanyDraft::line1, CompanyDraft::line2, CompanyDraft::city, CompanyDraft::postcode).map { kept(it.get(opened), it.get(stored), it.get(draft)) }
    }

    /** Fails without the cure: the old first line went back over the colleague's. Also with Android closing the app in between. */
    @Test fun anAddressLineAColleagueSavesStays() = scope {
        val start = base().company.copy(hasOfficeAddress = true, line1 = "1 High St", city = "Leeds", postcode = "LS1 1AA")
        val (c, saves) = controller(edit = base().copy(company = start))
        c.company(start.copy(postcode = "LS2 2BB"))
        val once = start.copy(line1 = "2 High St")
        c.baseChanged(base().copy(company = once))
        val now = once.copy(line2 = "Unit 3")
        val (back, again) = again(c, base().copy(company = now))
        for ((page, sent, stored) in listOf(Triple(c, saves, once), Triple(back, again, now))) {
            page.save(OrgSettingsSave.Company)
            assertEquals(listOf(stored.line1, stored.line2, "Leeds", "LS2 2BB"), sent.addressWritten(stored))
        }
    }

    /** Fails without the cure: the colleague's payment date and range went back to what they were when the page was opened. */
    @Test fun aPaymentRunAColleagueChangesStays() = scope {
        val (c, saves) = controller(edit = base(payRuns = twoRuns))
        c.payRuns(twoRuns.copy(paymentDates = listOf("22", "5")))
        val now = twoRuns.copy(ranges = listOf("1" to "14", "15" to "31"), paymentDates = listOf("20", "7"))
        c.baseChanged(base(payRuns = now))
        c.save(OrgSettingsSave.PayRuns)
        val opened = saves.opened[OrgSettingsSave.PayRuns] as PayRunsDraft
        val draft = saves.payRunsCall!!.first
        assertEquals(listOf("22", "7"), now.paymentDates.indices.map { kept(opened.paymentDates[it], now.paymentDates[it], draft.paymentDates[it]) })
        assertEquals(now.ranges, now.ranges.indices.map { kept(opened.ranges[it], now.ranges[it], draft.ranges[it]) })
    }

    /** Point 44: each save is told what the page showed before the change, with what somebody else saved while it was open. */
    @Test fun aSaveSaysWhatThePageHadShown() = scope {
        val runs = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"), note = "Old")
        val (c, saves) = controller(edit = base(payRuns = runs))
        val now = base(payRuns = runs.copy(note = "Theirs"))
        c.payRuns(runs.copy(paymentDates = listOf("22", "5")))
        c.baseChanged(now)
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(runs.copy(note = "Theirs"), saves.opened[OrgSettingsSave.PayRuns])
        c.schedule(now.scheduleOptions.copy(showOffice = false))
        c.save(OrgSettingsSave.Schedule)
        assertEquals(now.scheduleOptions, saves.opened[OrgSettingsSave.Schedule])
        c.cutOff(now.cutOff.copy(saturday = !now.cutOff.saturday))
        c.save(OrgSettingsSave.CutOff)
        assertEquals(now.cutOff, saves.opened[OrgSettingsSave.CutOff])
        c.company(now.company.copy(name = "New name"))
        c.save(OrgSettingsSave.Company)
        assertEquals(now.company, saves.opened[OrgSettingsSave.Company])
    }

    @Test fun switchingBackBeforeSaveIsWhateverTheRulebookGives() = scope {
        val (c, saves) = controller(edit = base(payRuns = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"))))
        c.payRunMode("recurring_timeframe")
        c.payRunMode("date_ranges")
        assertEquals(listOf("recurring_timeframe", "date_ranges"), saves.modeAsks.map { it.second })
        // The rulebook kept the two ranges and dates typed, so nothing is left to save.
        assertEquals(listOf("20", "5"), c.state.value.payRuns!!.paymentDates)
        assertFalse(c.state.value.dirty(OrgSettingsSave.PayRuns, base(payRuns = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5")))))
    }

    /** Each way to run pay has its own reminder rows: changing those of one never costs the other's, however often it is switched. */
    @Test fun switchingBackBringsEachRunModesRemindersBack() = scope {
        fun rows(vararg texts: String) = JsonArray(texts.map(::JsonPrimitive))
        val stored = twoRuns.copy(timesheetSubmission = rows("run 1", "run 2"))
        val (c, _) = controller(edit = base(payRuns = stored))
        c.payRunMode("recurring_timeframe")
        c.deadline(0, SheetDeadlineEdit(deadlineDay = 4))
        assertEquals("the weekly run's one row stands in place of both", rows("0:4"), c.currentPayRuns()!!.timesheetSubmission)
        c.payRunMode("date_ranges")
        assertEquals(rows("run 1", "run 2"), c.currentPayRuns()!!.timesheetSubmission)
        assertFalse("nothing of the runs in use was changed", c.state.value.dirty(OrgSettingsSave.PayRuns, base(payRuns = stored)))
        c.payRunMode("recurring_timeframe")
        assertEquals(rows("0:4"), c.currentPayRuns()!!.timesheetSubmission)
        // What was left belongs to these unsaved choices only, also when something else is changed before the next switch.
        c.payRunMode("date_ranges")
        c.discard()
        c.payDateMode("weekday")
        c.payRunMode("recurring_timeframe")
        assertEquals(rows("run 1", "run 2"), c.currentPayRuns()!!.timesheetSubmission)
        c.deadline(0, SheetDeadlineEdit(deadlineDay = 5))
        c.payRunMode("date_ranges")
        c.payDateMode("weekday")
        c.save(OrgSettingsSave.PayRuns)
        c.payDateMode("last_day")
        c.payRunMode("recurring_timeframe")
        assertEquals("nor after a save", rows("run 1", "run 2"), c.currentPayRuns()!!.timesheetSubmission)
    }

    @Test fun noModeAnswerKeepsTheDraftAndSaysSo() = scope {
        val saves = FakeSaves().apply { modeAnswers = false }
        val (c, _) = controller(saves)
        c.payRunMode("recurring_timeframe")
        assertEquals("date_ranges", c.currentPayRuns()!!.runMode)
        assertEquals(OrgNote.RulesUnavailable, c.state.value.notes[OrgSettingsSave.PayRuns])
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

    /** Discarded while the address is still looked up: never written. Once the write is with Firestore, it goes on. */
    @Test fun discardWhileTheAddressIsLookedUpWritesNothing() = scope {
        val saves = FakeSaves().apply { lookup = CompletableDeferred() }
        val (c, _) = controller(saves)
        c.company(base().company.copy(name = "Acme Ltd"))
        c.save(OrgSettingsSave.Company)
        c.discard()
        assertNull(c.state.value.saving)
        saves.lookup!!.complete(Unit)
        assertTrue(saves.calls.isEmpty())
        assertTrue(c.state.value.notes.isEmpty())

        saves.hold = CompletableDeferred()
        saves.answer = SettingsSave.Invalid("No")
        c.company(base().company.copy(name = "Acme Two"))
        c.save(OrgSettingsSave.Company)
        c.discard()
        saves.hold!!.complete(Unit)
        assertEquals(listOf("company"), saves.calls)
        assertNull(c.state.value.saving)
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

    // MARK: Company logo (P111 b)

    @Test fun anAllowedLogoIsKeptUntilSaveAndMakesThePageDirty() = scope {
        val (c, saves) = controller()
        assertEquals(LOGO_WORDS, c.state.value.logoWords)
        val source = pdf()
        c.pick(source)
        assertEquals(CompanyLogoChange.Upload(source, "image/png"), c.state.value.logo)
        assertTrue(c.state.value.dirty(OrgSettingsSave.Company, base()))
        assertEquals(emptyList<String>(), saves.calls)
        c.save(OrgSettingsSave.Company)
        assertEquals("only the logo changed: the details are not re-saved", listOf("logo"), saves.calls)
        assertNull(c.state.value.logo)
        assertEquals(OrgNote.Saved, c.state.value.notes[OrgSettingsSave.Company])
    }

    /**
     * Second review of #353: whatever the Files picker hands over is checked as the PDF iOS claims it is, so the
     * rulebook's byte check refuses a photo there (`content_mismatch`); it is never redrawn, kept or uploaded as picked.
     */
    @Test fun aFileFromThePdfPickerIsCheckedAsAPdf() = scope {
        val (c, saves) = controller()
        saves.logoCheck = UploadCheckResult.Refused("This file does not match its type.")
        val source = picked("IMG_0001.jpg", photo = false, type = "image/jpeg")
        c.pick(source)
        assertEquals(listOf(source.copy(declaredType = "application/pdf")), saves.logoChecked)
        assertTrue("a Files pick is never redrawn", redraw.asked.isEmpty())
        assertNull(c.state.value.logo)
        assertEquals(LogoProblem.Words("This file does not match its type."), c.state.value.logoProblem)
        assertFalse("the refused copy is deleted", source.file.exists())
    }

    /** Review of #353 (1): a photo is redrawn (no EXIF / GPS) and only the redraw is checked, kept and uploaded. */
    @Test fun aPhotoIsRedrawnAndThePickedCopyIsNeverKept() = scope {
        val (c, saves) = controller()
        saves.photoCheck = LogoPhotoCheck.Ready("image/jpeg", 5L * 1024 * 1024)
        val source = picked("IMG_0001.jpg", type = "image/jpeg")
        c.pick(source)
        assertEquals(listOf(source.file to "image/jpeg"), redraw.asked)
        val kept = (c.state.value.logo as CompanyLogoChange.Upload).source
        assertEquals(redraw.made.single(), kept.file)
        assertEquals("logo.jpg", kept.fileName)
        assertEquals(listOf(kept), saves.logoChecked)
        assertFalse("the picked copy, with its metadata, is deleted", source.file.exists())
        c.save(OrgSettingsSave.Company)
        assertEquals(kept, (saves.logoWritten.single() as CompanyLogoChange.Upload).source)
    }

    /** Review of #353 (1): a HEIC photo becomes a PNG; one the phone cannot redraw is refused, never sent as picked. */
    @Test fun aHeicPhotoIsRedrawnAsPngOrRefused() = scope {
        val (c, saves) = controller()
        saves.photoCheck = LogoPhotoCheck.Ready("image/heic", 5L * 1024 * 1024)
        c.pick(picked("IMG_0002.HEIC", type = "image/heic"))
        assertEquals("image/heic", redraw.asked.single().second)
        assertEquals("logo.png", (c.state.value.logo as CompanyLogoChange.Upload).source.fileName)
        c.discard()
        redraw.result = LogoRedrawResult.Failed
        val heic = picked("IMG_0003.HEIC", type = "image/heic")
        c.pick(heic)
        assertNull(c.state.value.logo)
        assertEquals(LogoProblem.NotDrawn, c.state.value.logoProblem)
        assertFalse(heic.file.exists())
        assertTrue("nothing is checked or uploaded as picked", saves.logoChecked.none { it.file == heic.file })
        redraw.result = LogoRedrawResult.TooLarge
        c.pick(picked())
        assertEquals(LogoProblem.Words("This file is too large."), c.state.value.logoProblem)
    }

    @Test fun aPhotoTooBigToPrepareIsRefusedBeforeItsRedraw() = scope {
        val (c, saves) = controller()
        saves.photoCheck = LogoPhotoCheck.Refused("This photo is too large to prepare.")
        c.pick(picked())
        assertTrue(redraw.asked.isEmpty())
        assertEquals(LogoProblem.Words("This photo is too large to prepare."), c.state.value.logoProblem)
    }

    @Test fun aPdfGoesAsPicked() = scope {
        val (c, saves) = controller()
        val source = pdf()
        c.pick(source)
        assertTrue(redraw.asked.isEmpty())
        assertEquals(listOf(source), saves.logoChecked)
        assertEquals(source, (c.state.value.logo as CompanyLogoChange.Upload).source)
    }

    /** Review of #353 (2): Save while the logo is still being copied or checked waits; it never drops the logo. */
    @Test fun saveWaitsForALogoStillBeingPicked() = scope {
        val (c, saves) = controller()
        val copying = CompletableDeferred<UploadSource>()
        c.company(base().company.copy(name = "Acme Ltd"))
        c.pickLogo { copying.await() }
        assertTrue(c.state.value.logoChecking)
        c.save(OrgSettingsSave.Company)
        assertEquals("nothing is saved while the logo is not ready", emptyList<String>(), saves.calls)
        assertNull(c.state.value.notes[OrgSettingsSave.Company])
        copying.complete(pdf())
        assertFalse(c.state.value.logoChecking)
        c.save(OrgSettingsSave.Company)
        assertEquals(listOf("company", "logo"), saves.calls)
    }

    @Test fun theDetailsAreSavedFirstThenTheLogo() = scope {
        val (c, saves) = controller()
        c.company(base().company.copy(name = "Acme Ltd"))
        c.pick(pdf())
        c.save(OrgSettingsSave.Company)
        assertEquals(listOf("company", "logo"), saves.calls)
        assertNull(c.state.value.company)
        assertNull(c.state.value.logo)
    }

    /** Fails without the fix: the name was saved, but another try at the logo wrote it back over a newer one. */
    @Test fun anotherTryAtTheLogoNeverSavesTheDetailsAgain() = scope {
        for (waits in listOf(false, true)) {
            val (c, saves) = controller()
            if (waits) saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { SettingsSave.Saved })
            saves.logoAnswer = SettingsSave.Failed("", LOGO_UPLOAD_FAILED_CODE)
            val hold = CompletableDeferred<Unit>().also { saves.logoHold = it }
            c.company(base().company.copy(name = "Acme Ltd"))
            c.pick(pdf())
            c.save(OrgSettingsSave.Company)
            c.baseChanged(base().copy(company = base().company.copy(name = "Acme Ltd")))
            hold.complete(Unit)
            assertEquals(OrgNote.LogoFailed(""), c.state.value.notes[OrgSettingsSave.Company])
            c.baseChanged(base().copy(company = base().company.copy(name = "Acme Group")))
            assertEquals("Acme Group", c.currentCompany()!!.name)
            c.save(OrgSettingsSave.Company)
            assertEquals("waits: $waits", listOf("company", "logo", "logo"), saves.calls)
        }
    }

    @Test fun refusedDetailsStopTheLogoAndKeepBoth() = scope {
        val (c, saves) = controller()
        saves.answer = SettingsSave.Invalid("Name, country, address line 1 and town are required.")
        c.company(base().company.copy(name = ""))
        c.pick(pdf())
        c.save(OrgSettingsSave.Company)
        assertEquals(listOf("company"), saves.calls)
        assertTrue(c.state.value.logo is CompanyLogoChange.Upload)
        assertEquals(OrgNote.Failed("Name, country, address line 1 and town are required."), c.state.value.notes[OrgSettingsSave.Company])
    }

    /** Review of #353 (5): only the logo's own upload failure gets the logo's words; other pages keep theirs. */
    @Test fun aFailedLogoKeepsItForAnotherTryWithItsOwnNote() = scope {
        val (c, saves) = controller()
        saves.logoAnswer = SettingsSave.Failed("", LOGO_UPLOAD_FAILED_CODE)
        c.pick(pdf())
        c.save(OrgSettingsSave.Company)
        assertTrue(c.state.value.logo is CompanyLogoChange.Upload)
        assertEquals(OrgNote.LogoFailed(""), c.state.value.notes[OrgSettingsSave.Company])
        saves.answer = SettingsSave.Failed("")
        c.currency("EUR")
        c.save(OrgSettingsSave.Currency)
        assertEquals(OrgNote.Failed(""), c.state.value.notes[OrgSettingsSave.Currency])
    }

    @Test fun aRefusedPickShowsTheRulebooksWordsAndKeepsNothing() = scope {
        val (c, saves) = controller()
        saves.logoCheck = UploadCheckResult.Refused("This file is too large.")
        val source = pdf()
        c.pick(source)
        assertNull(c.state.value.logo)
        assertEquals(LogoProblem.Words("This file is too large."), c.state.value.logoProblem)
        assertFalse("the copy is deleted", source.file.exists())
        assertFalse(c.state.value.dirty(OrgSettingsSave.Company, base()))
        saves.logoCheck = UploadCheckResult.RulesUnavailable
        c.pick(pdf())
        assertEquals(LogoProblem.RulesUnavailable, c.state.value.logoProblem)
        c.pickLogo { null }
        assertEquals(LogoProblem.Unreadable, c.state.value.logoProblem)
    }

    /** 1.196.0, "Clear selection": the picked file goes, the saved logo is back, and nothing of the logo is left to save. */
    @Test fun clearingThePickedLogoBringsTheSavedOneBack() = scope {
        val (c, saves) = controller()
        val source = pdf()
        c.pick(source)
        c.clearPickedLogo()
        assertNull(c.state.value.logo)
        assertFalse(source.file.exists())
        assertFalse(c.state.value.dirty(OrgSettingsSave.Company, base()))
        c.save(OrgSettingsSave.Company)
        assertEquals("nothing is uploaded or removed", emptyList<CompanyLogoChange>(), saves.logoCalls)
        // A removal is not a picked file: it stays until Discard, as before.
        c.removeLogo()
        c.clearPickedLogo()
        assertEquals(CompanyLogoChange.Remove, c.state.value.logo)
    }

    /** 1.196.0: without the rulebook's words the card says so, and Try again asks for them again. */
    @Test fun theLogoWordsAreAskedAgainWhenTheyDidNotCome() = scope {
        val saves = FakeSaves().apply { logoWords = null }
        val (c, _) = controller(saves = saves)
        assertNull(c.state.value.logoWords)
        assertTrue(c.state.value.logoWordsUnanswered)
        saves.logoWords = LOGO_WORDS
        c.askAgain()
        assertEquals(LOGO_WORDS, c.state.value.logoWords)
        assertFalse(c.state.value.logoWordsUnanswered)
    }

    @Test fun aNewPickReplacesTheLastAndDeletesItsCopy() = scope {
        val (c, _) = controller()
        val first = pdf()
        c.pick(first)
        val second = pdf()
        c.pick(second)
        assertEquals(second, (c.state.value.logo as CompanyLogoChange.Upload).source)
        assertFalse(first.file.exists())
    }

    // MARK: Android closed the app behind the logo's picker (known issue #810)

    /** A new page's controller, given what [before] held before its own settings are read, as the page does. */
    private fun TestScope.again(before: OrgSettingsEditController, edit: OrgSettingsEditBase, saves: FakeSaves = FakeSaves()): Pair<OrgSettingsEditController, FakeSaves> {
        val c = OrgSettingsEditController(saves, backgroundScope, redraw, backgroundScope)
        before.filledCompany()?.let(c::reopenCompany)
        c.open(session)
        c.baseChanged(edit)
        return c to saves
    }

    @Test fun theCompanyDetailsAndTheLogoComeBackOverWhatWasSavedMeanwhile() = scope {
        val (c, _) = controller()
        assertNull("nothing changed", c.filledCompany())
        c.company(base().company.copy(name = "Acme Build"))
        c.pick(pdf())
        val logo = c.state.value.logo!!
        val elsewhere = base().copy(company = base().company.copy(name = "Acme Group", abbreviation = "ACM"))
        val (back, saves) = again(c, elsewhere)
        assertEquals("what was typed, and somebody else's abbreviation", elsewhere.company.copy(name = "Acme Build"), back.state.value.company)
        assertEquals(logo, back.state.value.logo)
        back.save(OrgSettingsSave.Company)
        assertEquals(elsewhere.company.copy(name = "Acme Build"), saves.written[OrgSettingsSave.Company])
        assertEquals(logo, saves.logoWritten.single())
    }

    @Test fun aLogoAloneComesBackAndOneGoneFromThePhoneDoesNot() = scope {
        val (c, _) = controller()
        val source = pdf()
        c.pick(source)
        val back = again(c, base()).first.state.value
        assertEquals(c.state.value.logo, back.logo)
        assertNull("the details still follow the server", back.company)
        source.file.delete()
        assertEquals(null to LogoProblem.Unreadable, again(c, base()).first.state.value.run { logo to logoProblem })
        c.removeLogo()
        assertEquals(CompanyLogoChange.Remove, again(c, base()).first.state.value.logo)
    }

    @Test fun changesAlreadyOnThePageStayAndOnesBeingSavedAreNotKept() = scope {
        val (c, saves) = controller()
        c.company(base().company.copy(name = "Acme Build"))
        val kept = c.filledCompany()!!
        val (open, _) = controller()
        open.company(base().company.copy(name = "Acme Ltd"))
        open.reopenCompany(kept)
        assertEquals("Acme Ltd", open.state.value.company!!.name)
        saves.hold = CompletableDeferred()
        c.save(OrgSettingsSave.Company)
        assertNull("they could be saved twice", c.filledCompany())
    }

    @Test fun removeLogoIsSavedAsARemoval() = scope {
        val (c, saves) = controller()
        val source = pdf()
        c.pick(source)
        c.removeLogo()
        assertEquals(CompanyLogoChange.Remove, c.state.value.logo)
        assertFalse(source.file.exists())
        c.save(OrgSettingsSave.Company)
        assertEquals(listOf<CompanyLogoChange>(CompanyLogoChange.Remove), saves.logoCalls)
    }

    /** Review of #353 (6): the kept copy is deleted once saved, on Discard, and when the page's view model goes. */
    @Test fun theKeptCopyIsDeletedAfterSaveDiscardOrRelease() = scope {
        val (c, _) = controller()
        val saved = pdf()
        c.pick(saved)
        c.save(OrgSettingsSave.Company)
        assertFalse(saved.file.exists())
        val discarded = pdf()
        c.pick(discarded)
        c.discard()
        assertFalse(discarded.file.exists())
        val released = pdf()
        c.pick(released)
        c.release()
        assertFalse(released.file.exists())
    }

    @Test fun discardDropsTheLogoChangeButKeepsTheHint() = scope {
        val (c, _) = controller()
        c.removeLogo()
        c.discard()
        assertNull(c.state.value.logo)
        assertEquals(LOGO_WORDS, c.state.value.logoWords)
    }

    /** Review of #353 (3): Discard while the logo uploads stops it; its late finish never writes. */
    @Test fun discardWhileTheLogoUploadsStopsItAndNothingIsWritten() = scope {
        val (c, saves) = controller()
        saves.logoHold = CompletableDeferred()
        c.pick(pdf())
        c.save(OrgSettingsSave.Company)
        assertEquals(listOf("logo"), saves.calls)
        assertEquals(OrgSettingsSave.Company, c.state.value.saving)
        c.discard()
        assertTrue(saves.logoCancelled)
        saves.logoHold!!.complete(Unit)
        assertTrue("a late finish never writes", saves.logoWritten.isEmpty())
        assertNull(c.state.value.saving)
        assertNull(c.state.value.notes[OrgSettingsSave.Company])
    }

    @Test fun discardWhileAPickIsMadeStopsIt() = scope {
        val (c, _) = controller()
        val copying = CompletableDeferred<UploadSource>()
        c.pickLogo { copying.await() }
        c.discard()
        val late = pdf()
        copying.complete(late)
        assertNull(c.state.value.logo)
        assertFalse(c.state.value.logoChecking)
    }

    /** Details waiting for the server (known issue #128): the logo follows their late answer, under one waiting note. */
    @Test fun whileTheDetailsWaitTheLogoFollowsTheirLateAnswer() = scope {
        val (c, saves) = controller()
        val late = CompletableDeferred<SettingsSave>()
        saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
        c.company(base().company.copy(name = "Acme Ltd"))
        c.pick(pdf())
        c.save(OrgSettingsSave.Company)
        assertEquals(listOf("company"), saves.calls)
        assertEquals(OrgNote.WaitingForServer(red = false), c.state.value.notes[OrgSettingsSave.Company])
        late.complete(SettingsSave.Saved)
        assertEquals(listOf("company", "logo"), saves.calls)
        assertEquals(OrgNote.Saved, c.state.value.notes[OrgSettingsSave.Company])
        assertNull(c.state.value.logo)
    }

    /** Review of #353 (3): discarded while the details wait, the logo never goes up after their late answer. */
    @Test fun discardedWhileTheDetailsWaitTheLogoNeverGoesUp() = scope {
        val (c, saves) = controller()
        val late = CompletableDeferred<SettingsSave>()
        saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
        c.company(base().company.copy(name = "Acme Ltd"))
        c.pick(pdf())
        c.save(OrgSettingsSave.Company)
        c.discard()
        late.complete(SettingsSave.Saved)
        assertEquals(listOf("company"), saves.calls)
        assertTrue(saves.logoWritten.isEmpty())
        assertNull(c.state.value.saving)
    }

    @Test fun aLateRefusalOfTheDetailsNeverUploadsTheLogo() = scope {
        val (c, saves) = controller()
        val late = CompletableDeferred<SettingsSave>()
        saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
        c.company(base().company.copy(name = "Acme Ltd"))
        c.pick(pdf())
        c.save(OrgSettingsSave.Company)
        late.complete(SettingsSave.Failed("Missing or insufficient permissions.", "permission-denied"))
        assertEquals(listOf("company"), saves.calls)
        assertEquals(OrgNote.Failed("Missing or insufficient permissions."), c.state.value.notes[OrgSettingsSave.Company])
    }

    @Test fun theLeaveYearsOtherMonthFollowsAndItSaves() = scope {
        val (c, saves) = controller()
        c.leaveStart(4)
        assertEquals(4 to 3, c.state.value.leave!!.let { it.startMonth to it.endMonth })
        c.leave(c.currentLeave()!!.copy(days = "28"))
        c.leaveEnd(8)
        assertTrue(c.state.value.dirty(OrgSettingsSave.Leave, base()))
        c.save(OrgSettingsSave.Leave)
        assertEquals(listOf("leave:28:9-8"), saves.calls)
        assertNull(c.state.value.leave)
        assertEquals(OrgNote.Saved, c.state.value.notes[OrgSettingsSave.Leave])
    }

    /** No answer for the month: nothing moves and the page says so. */
    @Test fun withoutARuleTheLeaveMonthsStay() = scope {
        val (c, _) = controller(FakeSaves().apply { leaveMonths = false })
        c.leaveStart(4)
        assertNull(c.state.value.leave)
        assertEquals(OrgNote.RulesUnavailable, c.state.value.notes[OrgSettingsSave.Leave])
    }

    @Test fun daysThatAreNoNumberAreRefusedAndTheDraftStays() = scope {
        val (c, _) = controller(FakeSaves().apply { answer = SettingsSave.Invalid("Enter a valid annual leave allowance (a positive number of days, up to 365).") })
        c.leave(c.currentLeave()!!.copy(days = "lots"))
        c.save(OrgSettingsSave.Leave)
        assertEquals(OrgNote.Failed("Enter a valid annual leave allowance (a positive number of days, up to 365)."), c.state.value.notes[OrgSettingsSave.Leave])
        assertEquals("lots", c.state.value.leave!!.days)
    }

    @Test fun theCutOffTimesAreThere() = scope {
        val (c, _) = controller()
        assertEquals(listOf(OrgChoice("570", "09:30")), c.state.value.cutOffTimes)
        c.discard()
        assertEquals(1, c.state.value.cutOffTimes!!.size)
    }

    /** A chosen deadline goes into the draft's rows only, and the rows shown are asked again. */
    @Test fun aTimesheetDeadlineChangesItsRow() = scope {
        val (c, saves) = controller()
        assertEquals(emptyList<SheetDeadlineRow>(), c.state.value.deadlines!!.value)
        c.payRuns(c.currentPayRuns()!!.copy(note = "typed"))
        c.deadline(1, SheetDeadlineEdit(deadlineDay = 4))
        assertEquals(JsonArray(listOf(JsonPrimitive("1:4"))), c.state.value.payRuns!!.timesheetSubmission)
        assertEquals("typed", c.state.value.payRuns!!.note)
        assertEquals(1, c.state.value.deadlines!!.value!!.size)
        c.save(OrgSettingsSave.PayRuns)
        assertEquals(JsonArray(listOf(JsonPrimitive("1:4"))), saves.payRunsCall!!.first.timesheetSubmission)
    }

    /** The run mode was switched while a reminder choice was being worked out: the old mode's rows never reach the new one. */
    @Test fun aDeadlineAnswerForTheOldRunModeIsDropped() = scope {
        val (c, saves) = controller()
        for (answers in listOf(true, false)) {
            c.payRunMode("date_ranges")
            val hold = CompletableDeferred<Unit>()
            saves.deadlineHold = hold
            saves.leaveMonths = answers
            c.deadline(0, SheetDeadlineEdit(deadlineDay = 4))
            c.payRunMode("recurring_timeframe")
            val switched = c.currentPayRuns()!!
            assertEquals("recurring_timeframe", switched.runMode)
            hold.complete(Unit)
            assertEquals(switched, c.currentPayRuns())
            assertNull(c.state.value.notes[OrgSettingsSave.PayRuns])
        }
    }

    @Test fun aDeadlineResetsAndWithoutARuleItStays() = scope {
        val (c, saves) = controller()
        c.deadlineReset(0)
        assertEquals(JsonArray(listOf(JsonPrimitive("reset 0"))), c.state.value.payRuns!!.timesheetSubmission)
        saves.leaveMonths = false
        val before = c.currentPayRuns()
        c.deadline(0, SheetDeadlineEdit(notifyDay = 1))
        assertEquals(before, c.currentPayRuns())
        assertEquals(OrgNote.RulesUnavailable, c.state.value.notes[OrgSettingsSave.PayRuns])
    }

    /** Known issue #792: Try again asks what the hours come to again, and nothing when it has its answer. */
    @Test fun tryAgainAsksForTheHoursPreviewAgain() = scope {
        val (c, saves) = controller()
        saves.hoursAnswer = false
        c.hoursField(listOf("standardDayStart"), JsonPrimitive("07:15"))
        assertTrue(c.state.value.hoursUnanswered)
        c.askAgain()
        assertTrue("still no answer", c.state.value.hoursUnanswered)
        saves.hoursAnswer = true
        c.askAgain()
        assertFalse(c.state.value.hoursUnanswered)
        assertEquals(JsonPrimitive("07:15"), c.currentHours()!!["standardDayStart"])
    }

    /** Known issue #792: and whether a page may be saved, the choices offered and the pay run at a glance. */
    @Test fun tryAgainAsksForTheGatesTheChoicesAndTheGlanceAgain() = scope {
        val (c, saves) = controller()
        assertEquals(ActionGate.Enabled, c.state.value.gates[OrgSettingsSave.PayRuns])
        saves.gateAnswers = false
        saves.online.value = false
        saves.glanceAnswers = false
        c.payRuns(c.currentPayRuns()!!.copy(note = "x"))
        assertEquals(ActionGate.RulesUnavailable, c.state.value.gates[OrgSettingsSave.PayRuns])
        assertEquals(PayRunGlance.RulesUnavailable, c.state.value.payRunGlance)
        saves.gateAnswers = true
        saves.glanceAnswers = true
        c.askAgain()
        assertEquals(ActionGate.Disabled("Connect to the internet to change this"), c.state.value.gates[OrgSettingsSave.PayRuns])
        assertFalse(c.state.value.payRunGlance == PayRunGlance.RulesUnavailable)
        val asked = saves.glanceAsks.size
        c.askAgain()
        assertEquals("it has its answer", asked, saves.glanceAsks.size)
    }

    /** Warnings: who may be left out, on the card and in the full list. Their Try again did nothing until the page was closed. */
    @Test fun tryAgainAsksForThePeopleToLeaveOutAgain() = runTest(UnconfinedTestDispatcher()) {
        val tryAgain = MutableSharedFlow<Unit>()
        val users = MutableStateFlow<Live>(Live.RulesUnavailable)
        val bea = ExcludablePerson("u2", "Bea", "bea@example.test", setOf("u2"))
        var answer: List<ExcludablePerson>? = null
        var asks = 0
        val seen = mutableListOf<AccountLoad<List<ExcludablePerson>>>()
        backgroundScope.launch { exclusionList(users, tryAgain) { _, _ -> asks++; answer }.collect { seen += it } }
        // The users are here now, the list of them still has no answer.
        users.value = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
        assertEquals(AccountLoad.RulesUnavailable, seen.last())
        answer = listOf(bea)
        tryAgain.emit(Unit)
        assertEquals(AccountLoad.Ready(listOf(bea)), seen.last())
        val asked = asks
        tryAgain.emit(Unit)
        assertEquals("it has its answer", asked, asks)
    }

    /** Known issue #1410: "No active manager or admin users to exclude." was said of a people list this phone never read. */
    @Test fun peopleToLeaveOutThatWereNotReadAreToldToThePage() = runTest(UnconfinedTestDispatcher()) {
        val users = MutableStateFlow<Live>(Live.Rows(emptyList(), fromCache = true, failedSources = 0))
        val seen = mutableListOf<AccountLoad<List<ExcludablePerson>>>()
        backgroundScope.launch { exclusionList(users, null) { _, _ -> emptyList() }.collect { seen += it } }
        assertEquals(AccountLoad.Ready(emptyList<ExcludablePerson>(), unread = NotRead.WAITING, missing = NotRead.WAITING), seen.last())
        users.value = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
        assertEquals("the server says there is nobody", AccountLoad.Ready(emptyList<ExcludablePerson>()), seen.last())
    }

    @Test fun theListIsToldWhoseAccountsAreNotShown() = runTest(UnconfinedTestDispatcher()) {
        val users = flowOf<Live>(Live.Rows(emptyList(), fromCache = false, failedSources = 0, hiddenIds = setOf("away1")))
        var told: Set<String>? = null
        exclusionList(users, null) { _, hidden -> told = hidden; emptyList() }.first { it is AccountLoad.Ready }
        assertEquals(setOf("away1"), told)
    }

    /** While one colleague has not been read, the list says so: a stored id that is not on it may be theirs. */
    @Test fun theListSaysThatNotEverybodyWasRead() = runTest(UnconfinedTestDispatcher()) {
        suspend fun missing(more: Boolean) = (exclusionList(flowOf(Live.Rows(emptyList(), fromCache = false, failedSources = 0, moreToCome = more)), null) { _, _ -> emptyList() }
            .first { it is AccountLoad.Ready } as AccountLoad.Ready).missing
        assertEquals(NotRead.WAITING, missing(more = true))
        assertNull(missing(more = false))
    }

    /** Known issue #1341: a save waits for the server, the person's access changes and the pages' model goes: there is no next visit to say the refusal on. */
    @Test fun aRefusalOnceTheModelHasGoneIsGivenToTheApp() = scope {
        val saves = FakeSaves()
        val late = CompletableDeferred<SettingsSave>()
        val model = CoroutineScope(coroutineContext + Job())
        val told = mutableListOf<Triple<String, OrgSettingsSave, OrgNote>>()
        val c = OrgSettingsEditController(saves, model, redraw, model) { asker, page, note -> told += Triple(asker.organizationId, page, note) }
        c.open(session)
        c.baseChanged(base())
        saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { late.await() })
        c.currency("EUR")
        c.save(OrgSettingsSave.Currency)
        model.cancel()
        late.complete(SettingsSave.NotAllowed)
        assertEquals(listOf(Triple(session.organizationId, OrgSettingsSave.Currency, OrgNote.NotAllowed)), told)
        assertEquals(LateReason.Own(R.string.org_edit_not_allowed, "Currency"), OrgNote.NotAllowed.lateReason(OrgSettingsSave.Currency, "Currency"))
        assertEquals("its sentence names the page", LateReason.Own(R.string.org_schedule_not_saved, detail = "No signal"), OrgNote.Failed("No signal").lateReason(OrgSettingsSave.Schedule, "Schedule options"))
        assertNull(OrgNote.Saved.lateReason(OrgSettingsSave.Currency, "Currency"))
    }

    /** The settings pages of [uid] whose saves outlive them, with what the app was given to say and the way they go. */
    private inner class Leaving(private val test: TestScope) {
        val saves = FakeSaves()
        val uid = MutableStateFlow<String?>("u1")
        private val model = CoroutineScope(test.coroutineContext + Job())
        val told = mutableListOf<Pair<OrgSettingsSave, OrgNote>>()
        private val sends = PageSends(uid, "u1", UnconfinedTestDispatcher(test.testScheduler))
        val c = pages(model, session)

        private fun pages(model: CoroutineScope, of: Session) =
            OrgSettingsEditController(saves, model, redraw, sends, { asker, page -> sends.turn(asker, "$page") }) { _, page, note -> told += page to note }.also {
                it.open(of)
                it.baseChanged(base())
            }

        /** The same pages opened again, in [company]. */
        fun again(company: String = session.organizationId) = pages(test.backgroundScope, session.copy(organizationId = company))

        fun pagesGo() {
            model.cancel()
            c.release()
        }
    }

    /** Known issue #1695: the person's access changes before the server has answered. The save goes on, and its refusal is given to the app. */
    @Test fun aSaveGoesOnWhenTheModelGoesAndItsRefusalIsGivenToTheApp() = scope {
        for ((answer, note) in listOf(SettingsSave.NotAllowed to OrgNote.NotAllowed, SettingsSave.Saved to OrgNote.Saved)) {
            val l = Leaving(this)
            l.saves.hold = CompletableDeferred()
            l.saves.answer = answer
            l.c.currency("EUR")
            l.c.save(OrgSettingsSave.Currency)
            l.pagesGo()
            l.saves.hold!!.complete(Unit)
            assertEquals(listOf<Pair<OrgSettingsSave, OrgNote>>(OrgSettingsSave.Currency to note), l.told)
            assertEquals("once", 1, l.saves.calls.size)
        }
    }

    /** The same for a logo going up, on its own and after details the server still held: its copy is there until it is saved. */
    @Test fun aLogoGoesUpToItsEndWhenTheModelGoes() = scope {
        for (afterDetails in listOf(false, true)) for (failed in listOf(false, true)) {
            val case = "after details $afterDetails, failed $failed"
            val l = Leaving(this)
            val details = CompletableDeferred<SettingsSave>()
            l.saves.logoHold = CompletableDeferred()
            if (failed) l.saves.logoAnswer = SettingsSave.Failed("No")
            val logo = pdf()
            l.c.pick(logo)
            if (afterDetails) {
                l.saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { details.await() })
                l.c.company(base().company.copy(name = "Acme Ltd"))
            }
            l.c.save(OrgSettingsSave.Company)
            l.pagesGo()
            assertTrue("$case: still needed", logo.file.exists())
            details.complete(SettingsSave.Saved)
            l.saves.logoHold!!.complete(Unit)
            assertEquals(case, 1, l.saves.logoWritten.size)
            assertEquals(case, OrgSettingsSave.Company to (if (failed) OrgNote.Failed("No") else OrgNote.Saved), l.told.single())
            assertFalse("$case: its copy goes with it", logo.file.exists())
        }
    }

    /** Another page's save that ends first, the pages having gone, leaves the logo that is still going up alone. Failed before: it stopped it. */
    @Test fun anotherSaveThatEndsFirstLeavesTheLogoAlone() = scope {
        val l = Leaving(this)
        l.saves.hold = CompletableDeferred()
        l.c.currency("EUR")
        l.c.save(OrgSettingsSave.Currency)
        l.c.discard()
        l.saves.logoHold = CompletableDeferred()
        val logo = pdf()
        l.c.pick(logo)
        l.c.save(OrgSettingsSave.Company)
        l.pagesGo()
        l.saves.hold!!.complete(Unit)
        assertTrue("still going up", logo.file.exists())
        l.saves.logoHold!!.complete(Unit)
        assertEquals(1, l.saves.logoWritten.size)
        assertFalse(logo.file.exists())
    }

    /** Signing out stops it as before: no logo goes up for somebody signed out, whether it was on its way or waited for the details. */
    @Test fun signingOutStopsALogoOnItsWayOrStillToGo() = scope {
        for (pagesFirst in listOf(false, true)) for (onItsWay in listOf(false, true)) for (afterDetails in listOf(false, true)) {
            if (!onItsWay && !afterDetails) continue
            val case = "pages first $pagesFirst, on its way $onItsWay, after details $afterDetails"
            val l = Leaving(this)
            val details = CompletableDeferred<SettingsSave>()
            l.saves.logoHold = CompletableDeferred()
            val logo = pdf()
            l.c.pick(logo)
            if (afterDetails) {
                l.saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { details.await() })
                l.c.company(base().company.copy(name = "Acme Ltd"))
            }
            l.c.save(OrgSettingsSave.Company)
            if (onItsWay) details.complete(SettingsSave.Saved)
            assertEquals(case, onItsWay, "logo" in l.saves.calls)
            if (pagesFirst) l.pagesGo()
            l.uid.value = "u2"
            if (!pagesFirst) l.pagesGo()
            details.complete(SettingsSave.Saved)
            l.saves.logoHold!!.complete(Unit)
            assertTrue(case, l.saves.logoWritten.isEmpty())
            assertTrue(case, l.told.isEmpty())
            assertFalse(case, logo.file.exists())
        }
    }

    /**
     * Known issue #1709: the person's access changes while a logo goes up, the page opens again and another logo is saved. Failed
     * before: both went up at once, so the first one could be written last.
     */
    @Test fun aSecondSaveOfAPageWaitsForTheFirst() = scope {
        val l = Leaving(this)
        l.saves.logoHold = CompletableDeferred()
        l.c.pick(pdf())
        val first = l.c.state.value.logo!!
        l.c.save(OrgSettingsSave.Company)
        l.pagesGo()
        val c = l.again()
        c.currency("EUR")
        c.save(OrgSettingsSave.Currency)
        val elsewhere = l.again("o2")
        elsewhere.removeLogo()
        elsewhere.save(OrgSettingsSave.Company)
        assertEquals("another page and another company wait for nothing", listOf("logo", "currency:EUR", "logo"), l.saves.calls)

        val picked = pdf()
        c.pick(picked)
        val second = c.state.value.logo!!
        c.save(OrgSettingsSave.Company)
        assertEquals("not sent yet", 3, l.saves.calls.size)
        assertEquals("Saving…, as always", OrgSettingsSave.Company, c.state.value.saving)
        assertNull(c.state.value.notes[OrgSettingsSave.Company])
        l.saves.logoHold!!.complete(Unit)
        assertEquals(listOf(first, second), l.saves.logoWritten - CompanyLogoChange.Remove)
        assertNull(c.state.value.saving)
        assertEquals(OrgNote.Saved, c.state.value.notes[OrgSettingsSave.Company])
        assertFalse(picked.file.exists())
    }

    /**
     * A colleague saves something else on the page while its save waits for its turn: that stays, as the save is told what the page had
     * shown at the press. Failed on Company details: the old name counted as changed here, and went back over the colleague's.
     */
    @Test fun whatAColleagueSavesWhileASaveWaitsStays() = scope {
        val start = base()
        fun changes(c: OrgSettingsEditController) = mapOf(
            OrgSettingsSave.Company to { c.company(start.company.copy(abbreviation = "ACM")) },
            OrgSettingsSave.Schedule to { c.schedule(start.scheduleOptions.copy(showOffice = false)) },
            OrgSettingsSave.CutOff to { c.cutOff(start.cutOff.copy(saturday = true)) },
            OrgSettingsSave.PayRuns to { c.payRuns(start.payRuns!!.copy(paymentDates = listOf("22", "5"))) },
            OrgSettingsSave.Warnings to { c.warnings(start.warnings!!.copy(days = 8)) },
            OrgSettingsSave.Leave to { c.leave(start.leave!!.draft.copy(days = "28")) },
        )
        val shown = mapOf(
            OrgSettingsSave.Company to start.company, OrgSettingsSave.Schedule to start.scheduleOptions, OrgSettingsSave.CutOff to start.cutOff,
            OrgSettingsSave.PayRuns to start.payRuns, OrgSettingsSave.Warnings to start.warnings, OrgSettingsSave.Leave to start.leave!!.draft,
        )
        val theirs = start.copy(
            company = start.company.copy(name = "Acme Group"), scheduleOptions = start.scheduleOptions.copy(showSiteSurvey = false), cutOff = start.cutOff.copy(sunday = true),
            payRuns = start.payRuns!!.copy(reminderDays = 3), warnings = start.warnings!!.copy(detectClashes = false), leave = start.leave!!.copy(draft = start.leave!!.draft.copy(carriesOver = true)),
        )
        for (page in shown.keys) {
            val l = Leaving(this)
            l.saves.hold = CompletableDeferred()
            changes(l.c).getValue(page)()
            l.c.save(page)
            l.pagesGo()
            val c = l.again()
            changes(c).getValue(page)()
            c.save(page)
            assertEquals("$page waits", 1, l.saves.calls.size)
            l.saves.opened.clear()
            c.baseChanged(theirs)
            l.saves.hold!!.complete(Unit)
            assertEquals("$page", 2, l.saves.calls.size)
            assertEquals("$page", shown[page], l.saves.opened[page])
        }
    }

    /** Firestore sends what it holds in the order it was given, so "Saving…" does not wait for a server that does not answer. Details whose logo is still to come are waited for. */
    @Test fun aSaveThatFirestoreHoldsIsNotWaitedFor() = scope {
        for (logoToCome in listOf(false, true)) {
            val l = Leaving(this)
            val answer = CompletableDeferred<SettingsSave>()
            l.saves.answer = SettingsSave.WaitingForServer(ServerConfirmation { answer.await() })
            l.c.company(base().company.copy(name = "Acme Ltd"))
            if (logoToCome) l.c.pick(pdf())
            l.c.save(OrgSettingsSave.Company)
            l.pagesGo()
            val c = l.again()
            c.pick(pdf())
            val second = c.state.value.logo!!
            c.save(OrgSettingsSave.Company)
            assertEquals("logo to come: $logoToCome", if (logoToCome) emptyList<CompanyLogoChange>() else listOf(second), l.saves.logoWritten)
            answer.complete(SettingsSave.Saved)
            assertEquals("logo to come: $logoToCome", second, l.saves.logoWritten.last())
            assertEquals(if (logoToCome) 2 else 1, l.saves.logoWritten.size)
        }
    }

    /** The same on one page: saved, discarded and changed again. The new save shows until it is over, and one discarded before its turn writes nothing. */
    @Test fun aSaveDiscardedBeforeItsTurnWritesNothing() = scope {
        val l = Leaving(this)
        val first = CompletableDeferred<Unit>()
        l.saves.hold = first
        for (minutes in listOf(600, 660)) {
            l.c.cutOff(CutOffDraft(minutes = minutes))
            l.c.save(OrgSettingsSave.CutOff)
            l.c.discard()
        }
        val last = CutOffDraft(minutes = 720)
        l.c.cutOff(last)
        l.c.save(OrgSettingsSave.CutOff)
        assertEquals("only the first is sent", CutOffDraft(minutes = 600), l.saves.written[OrgSettingsSave.CutOff])
        val held = CompletableDeferred<Unit>()
        l.saves.hold = held
        first.complete(Unit)
        assertEquals("the discarded one is not", listOf("cutOff", "cutOff"), l.saves.calls)
        assertEquals(last, l.saves.written[OrgSettingsSave.CutOff])
        assertEquals(OrgSettingsSave.CutOff, l.c.state.value.saving)
        held.complete(Unit)
        assertNull(l.c.state.value.saving)
        assertEquals(OrgNote.Saved, l.c.state.value.notes[OrgSettingsSave.CutOff])
    }

    // MARK: Android closed the app behind another one (known issue #1742)

    /** [page] opened again: it is given what [before] kept as it is drawn, before its own settings are read. */
    private fun TestScope.again(before: OrgSettingsEditController, page: OrgSettingsSave, edit: OrgSettingsEditBase, of: Session = session): Pair<OrgSettingsEditController, FakeSaves> {
        val saves = FakeSaves()
        val c = OrgSettingsEditController(saves, backgroundScope, redraw, backgroundScope)
        c.reopen(of, page, before.filled(session, page)!!)
        assertEquals("closed once more before anything is read", before.filled(session, page).takeIf { of == session }, c.filled(of, page))
        c.open(of)
        c.baseChanged(edit)
        return c to saves
    }

    /** Each page's change is back over what somebody else saved meanwhile, and its save is told what the page had shown. */
    @Test fun afterAndroidClosedTheAppEachPagesChangesAreBack() = scope {
        val runs = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"), reminderDays = 2, timesheetSubmission = JsonArray(listOf(JsonObject(mapOf("notifyDay" to JsonPrimitive(3))))))
        val first = base(payRuns = runs)
        val weekend = WeekendCoverDraft(CoverDraft(true, "08:00", "12:00"), CoverDraft(false))
        class Case(val page: OrgSettingsSave, val change: OrgSettingsEditController.() -> Unit, val elsewhere: OrgSettingsEditBase, val shown: (OrgEditState) -> Any?, val opened: Any?)
        val warnings = first.warnings!!
        val leave = first.leave!!
        val cases = listOf(
            Case(OrgSettingsSave.Currency, { currency("EUR") }, first.copy(currencyCode = "USD"), { it.currency }, null),
            Case(OrgSettingsSave.Schedule, { schedule(currentSchedule()!!.copy(customItems = listOf("Van"), customItemEnabled = mapOf("Van" to true))) },
                first.copy(scheduleOptions = first.scheduleOptions.copy(showOffice = false)), { it.schedule }, first.scheduleOptions.copy(showOffice = false)),
            Case(OrgSettingsSave.CutOff, { cutOff(currentCutOff()!!.copy(minutes = 570)) }, first.copy(cutOff = CutOffDraft(saturday = true)), { it.cutOff }, CutOffDraft(saturday = true)),
            Case(OrgSettingsSave.PayRuns, { payRuns(currentPayRuns()!!.copy(note = "By BACS")) }, first.copy(payRuns = runs.copy(reminderDays = 3)), { it.payRuns }, runs.copy(reminderDays = 3)),
            Case(OrgSettingsSave.Warnings, { warnings(currentWarnings()!!.copy(coverage = weekend, excluded = listOf("u2"))) }, first.copy(warnings = warnings.copy(detectClashes = false)), { it.warnings }, warnings.copy(detectClashes = false)),
            Case(OrgSettingsSave.Leave, { leave(currentLeave()!!.copy(days = "28")) }, first.copy(leave = leave.copy(draft = leave.draft.copy(regionId = "GB-SCT"))), { it.leave }, leave.draft.copy(regionId = "GB-SCT")),
        )
        assertEquals("every page but Company details and Working hours, which have tests of their own", OrgSettingsSave.entries - OrgSettingsSave.Company - OrgSettingsSave.Hours, cases.map { it.page })
        for (case in cases) {
            val page = case.page.name
            val (open, _) = controller(edit = first)
            assertNull("$page: nothing changed", open.filled(session, case.page))
            open.(case.change)()
            assertEquals(page, case.shown(open.state.value), case.shown(again(open, case.page, first).first.state.value))
            val (back, saves) = again(open, case.page, case.elsewhere)
            // As on the page that stayed open while somebody else saved.
            open.baseChanged(case.elsewhere)
            assertEquals(page, case.shown(open.state.value), case.shown(back.state.value))
            assertTrue("$page: nothing is saved by itself", saves.calls.isEmpty())
            back.save(case.page)
            assertEquals(page, 1, saves.calls.size)
            assertEquals(page, case.opened, saves.opened[case.page])
            assertNull("$page: saved", back.filled(session, case.page))
            for (other in listOf(session.copy(uid = "u2"), session.copy(organizationId = "o2"))) assertNull(page, case.shown(again(open, case.page, first, other).first.state.value))
            open.discard()
            assertNull("$page: Discard", open.filled(session, case.page))
        }
    }

    /** A save over a newer policy is refused by `payrollTimePolicySaveConflict`: it is given the organisation as the page had shown it. */
    @Test fun workingHoursAreBackOnThePolicyTheyWereChangedFrom() = scope {
        val shown = base(revision = 3).run { copy(organization = JsonObject(organization + mapOf("payrollTimePolicy" to policy, "name" to JsonPrimitive("Acme")))) }
        val (c, before) = controller(edit = shown)
        c.hoursField(listOf("standardDayStart"), JsonPrimitive("08:00"))
        c.openSchedule()
        c.hoursFrom("2027-01-04")
        val (back, saves) = again(c, OrgSettingsSave.Hours, base(revision = 4))
        assertEquals(c.state.value.hours, back.state.value.hours)
        assertEquals("the day picked, and where its calendar starts", "2027-01-04" to "2026-12-25", back.state.value.run { hoursFrom to firstScheduleDay })
        back.save(OrgSettingsSave.Hours)
        val (organization, previous, policy) = saves.hoursCalls.single()
        assertEquals("its working hours' fields, and nothing else of the company's", shown.organization - "name", organization)
        assertEquals(shown.policy to c.state.value.hours, previous to policy)
        assertNull("saved", back.filled(session, OrgSettingsSave.Hours))
        val stranger = OrgSettingsEditController(FakeSaves(), backgroundScope, redraw, backgroundScope)
        stranger.reopen(session.copy(organizationId = "o2"), OrgSettingsSave.Hours, c.filled(session, OrgSettingsSave.Hours)!!)
        assertNull(stranger.state.value.hours)
        before.hold = CompletableDeferred()
        c.save(OrgSettingsSave.Hours)
        assertNull("they could be saved twice", c.filled(session, OrgSettingsSave.Hours))
    }

    /** The other run mode's reminder rows wait beside the draft, so a mode chosen again after the app was closed has its own back. */
    @Test fun aRunModeChosenAgainAfterTheAppWasClosedHasItsRemindersBack() = scope {
        val dates = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"), timesheetSubmission = JsonArray(listOf(JsonObject(mapOf("notifyDay" to JsonPrimitive(3))))))
        val (c, _) = controller(edit = base(payRuns = dates))
        c.deadline(0, SheetDeadlineEdit(deadlineDay = 9))
        val own = c.currentPayRuns()!!.timesheetSubmission
        c.payRunMode("recurring_timeframe")
        val back = again(c, OrgSettingsSave.PayRuns, base(payRuns = dates)).first
        assertEquals("recurring_timeframe", back.currentPayRuns()!!.runMode)
        back.payRuns(back.currentPayRuns()!!.copy(timesheetSubmission = JsonArray(emptyList())))
        back.payRunMode("date_ranges")
        assertEquals(own, back.currentPayRuns()!!.timesheetSubmission)
    }

    /** Schedule options' item typed in its box and not added yet. A change already on the page stays: the phone was only turned. */
    @Test fun anItemNotAddedYetIsBackAndChangesAlreadyOnThePageStay() = scope {
        val (c, _) = controller()
        c.newItem("Van check")
        val kept = c.filled(session, OrgSettingsSave.Schedule)!!
        val back = again(c, OrgSettingsSave.Schedule, base()).first
        assertEquals("Van check" to null, back.state.value.run { newItem to schedule })
        back.newItem("Another")
        back.reopen(session, OrgSettingsSave.Schedule, kept)
        assertEquals("Another", back.state.value.newItem)
        val other = controller().first
        other.reopen(session, OrgSettingsSave.CutOff, kept)
        assertEquals("another page's", "", other.state.value.newItem)
    }
}

/** `validateInvoicingSettings`' sentence for a second run that stops before the 31st. */
private const val REFUSED = "Payment run 2 must end on day 31 so all days of the month are covered."

/** `RECURRING_RUN_WHOLE_WEEK_MESSAGE` (1.201.0). */
private const val WHOLE_WEEK = "The payment run must cover all seven days, for example Monday to Sunday."

/** The fake rulebook's month strip for [draft]: its words name the runs, so a strip of other days is seen. */
private fun stripOf(draft: PayRunsDraft) =
    PayRunStrip.Days(PaymentRunCoverage(listOf(PaymentRunDay(1, "one")), draft.ranges.joinToString { (start, end) -> "$start to $end" }, complete = true))

/** `COMPANY_LOGO_COPY`, in part as the rulebook has it. */
private val LOGO_WORDS = CompanyLogoCopy(
    title = "Company logo", upload = "Upload logo", clearSelection = "Clear selection", remove = "Remove logo", footer = "FOOTER",
    unreadable = "UNREADABLE", previewFailed = "PREVIEW FAILED", saveFailed = "SAVE FAILED",
)
