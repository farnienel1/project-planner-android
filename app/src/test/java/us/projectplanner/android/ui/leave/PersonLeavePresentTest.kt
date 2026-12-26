package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveAdjustBasis
import us.projectplanner.android.data.LeaveAdjustPreview
import us.projectplanner.android.data.LeaveAdjustResult
import us.projectplanner.android.data.LeaveAdjustWords
import us.projectplanner.android.rulebook.AnnualLeaveAdjustmentCopy
import us.projectplanner.android.rulebook.AnnualLeaveAdjustmentSteps
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.LeaveAdjustmentRow
import us.projectplanner.android.rulebook.LeaveAdjustmentsCard
import us.projectplanner.android.rulebook.LeavePageList
import us.projectplanner.android.rulebook.LeavePageRow
import us.projectplanner.android.rulebook.LeavePersonPageLists
import us.projectplanner.android.rulebook.LeaveTeamRow
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.LeaveRecordRow
import us.projectplanner.android.data.LeaveRecordWords
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.SaveFeedback

/** A Team person's leave page from [PersonLeaveData]'s answer: the bank holidays reach the calendar (known issue #95). */
class PersonLeavePresentTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private val record = obj("id" to "h-xmas", "startDayKey" to "2026-12-24", "endDayKey" to "2026-12-29", "timeSlot" to "FULL DAY", "status" to "approved")

    private val xmas = LeavePageRow("h-xmas", "Thu 24 Dec – Tue 29 Dec · 2 days", "Full day", "approved", "Approved", "green")
    private val asked = LeavePageRow("h-ask", "Thu 31 Dec · PM", "PM", "pending", "Pending approval", "amber")

    private fun state(status: HolidayStatus, holidays: Map<String, String> = mapOf("2026-12-25" to "Christmas Day")) = PersonLeaveState.Ready(
        person = obj("id" to "ollie", "displayName" to "Ollie Op", "email" to "ollie@example.test"),
        canOpenReport = true,
        todayKey = "2026-12-08",
        monthKey = "2026-12",
        dayKinds = (1..31).associate { d -> "2026-12-%02d".format(d) to obj("kind" to if (d == 24) "approvedFull" else "none") },
        records = listOf(LeaveRecordRow(record, 2.0)),
        bankHolidays = holidays,
        bankHolidayStatus = status,
        fromCache = false,
        failedSources = 0,
        // The rulebook's colours as given (`leaveCalendarDayColour`): the 24th green, the 25th a bank holiday.
        dayColours = (1..31).associate { d ->
            "2026-12-%02d".format(d) to LeaveDayColours(when (d) { 24 -> "approvedFull"; 25 -> "bankHoliday"; else -> "none" }, "selected")
        },
        // The rulebook's lists and words as given (`leavePersonPageLists`, `leaveRowStatus`, `leaveDaysText`).
        lists = LeavePersonPageLists(
            booked = LeavePageList("Booked annual leave", "No booked annual leave.", listOf(xmas)),
            pending = LeavePageList("Pending requests", "No pending requests.", listOf(asked)),
            upcomingBooked = LeavePageList("Upcoming booked annual leave", "No upcoming approved leave for this person.", listOf(xmas)),
        ),
        recordWords = mapOf("h-xmas" to LeaveRecordWords("Thu 24 Dec – Tue 29 Dec", "2 days", "Full day", LeaveRowStatusAnswer("approved", "Approved", "green"), 2.0)),
    )

    private fun shown(state: PersonLeaveState) = (PersonLeaveViewModel.present(state) as PageState.Ready).value as PersonLeavePage.Shown

    @Test fun theBankHolidaysReachTheCalendar() {
        val page = shown(state(HolidayStatus.Loaded))
        assertEquals("Christmas Day", page.days.first { it.dayKey == "2026-12-25" }.bankHoliday)
        assertEquals(null, page.days.first { it.dayKey == "2026-12-24" }.bankHoliday)
        assertEquals(false, page.holidaysMissing)
    }

    /** Parity A63: booked, pending and upcoming booked leave are the rulebook's lists, in its order and words. */
    @Test fun theListsAreTheRulebooks() {
        val page = shown(state(HolidayStatus.Loaded))
        assertEquals(LeaveListUi("Pending requests", "No pending requests.", listOf(LeaveListRow("h-ask", "Thu 31 Dec · PM", "PM", "pending", "Pending approval", "amber"))), page.pending)
        assertEquals("Booked annual leave" to listOf("Thu 24 Dec – Tue 29 Dec · 2 days"), page.booked.title to page.booked.rows.map { it.title })
        assertEquals("Upcoming booked annual leave" to listOf("h-xmas"), page.upcoming.title to page.upcoming.rows.map { it.id })
    }

    /** iOS `headerCard`: "Operative · email" and the trade, both the rulebook's; and only what may be removed says so. */
    @Test fun theHeaderIsTheTeamRows() {
        assertEquals("" to null, shown(state(HolidayStatus.Loaded)).let { it.trade to it.subtitle })
        val page = shown(state(HolidayStatus.Loaded).copy(row = LeaveTeamRow("Ollie Op", "Operative · ollie@example.test", "Electrician", "Ollie", "Op")))
        assertEquals("Electrician" to "Operative · ollie@example.test", page.trade to page.subtitle)
        assertEquals(emptySet<String>(), page.removable)
    }

    /** The full list names the year (it goes back years); the slot, the days and the status word are the rulebook's. */
    @Test fun everyRecordHasItsYearDaysAndStatusWord() {
        assertEquals(
            listOf(LeaveListRow("h-xmas", "24 Dec 2026 – 29 Dec 2026", "Full day · 2 days", "approved", "Approved", "green")),
            shown(state(HolidayStatus.Loaded)).records,
        )
    }

    /** Each day is drawn in the colour the rulebook gave for it, never one worked out from the day here. */
    @Test fun eachDayKeepsTheRulebooksColour() {
        val days = shown(state(HolidayStatus.Loaded)).days.associate { it.day to it.colour }
        assertEquals(listOf("none", "approvedFull", "bankHoliday", "none"), listOf(23, 24, 25, 26).map { days[it] })
    }

    /** As iOS, the page shows while they load (no notice); when they could not be had it says so. */
    @Test fun loadingShowsThePageAndMissingSaysSo() {
        assertEquals(false, shown(state(HolidayStatus.Loading, emptyMap())).holidaysMissing)
        val missing = shown(state(HolidayStatus.Missing, emptyMap()))
        assertEquals(true, missing.holidaysMissing)
        assertEquals(null, missing.days.first { it.dayKey == "2026-12-25" }.bankHoliday)
    }

    /** The balance is My leave's formatting of `annualLeaveBalance`'s answer (A63); no balance answer, no figure. */
    @Test fun theBalanceIsFormattedAsMyLeave() {
        val answer = JsonObject(mapOf(
            "hasAllowance" to JsonPrimitive(true), "remaining" to JsonPrimitive(23.5), "usedThisYear" to JsonPrimitive(3),
            "shownTaken" to JsonPrimitive(3), "shownPending" to JsonPrimitive(0.5), "adjustmentDays" to JsonPrimitive(2),
            "carriedForward" to JsonPrimitive(0), "allowanceBeforeAdjustments" to JsonPrimitive(25), "allowance" to JsonPrimitive(27),
            "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
        ))
        val shown = shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(answer, "+2 days"))).balance as BalanceUi.Shown
        assertEquals("23.5", shown.hero.headline)
        assertEquals("0.5", shown.hero.pending)
        assertEquals("+2 days", shown.hero.adjusted)
        // The ring: 3.5 used or waiting of the whole 27 (25 and the 2 added), as iOS.
        assertEquals(3.5f / 27f, shown.hero.ring, 0.0001f)
        fun ring(vararg change: Pair<String, JsonPrimitive>) =
            (shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(JsonObject(answer + change)))).balance as BalanceUi.Shown).hero.ring
        assertEquals("more than the whole pot is a full ring", 1f, ring("remaining" to JsonPrimitive(-1.5), "shownTaken" to JsonPrimitive(28)), 0f)
        assertEquals("no allowance, an empty ring", 0f, ring("hasAllowance" to JsonPrimitive(false), "allowance" to JsonPrimitive(0)), 0f)
        assertEquals("an allowance of nothing, an empty ring", 0f, ring("allowance" to JsonPrimitive(0)), 0f)
        // The Allowance tile has the 2 added in it, as iOS `entitlementDays`; without an allowance there is no tile.
        assertEquals("27", shown.hero.allowance)
        val none = JsonObject(answer + mapOf("hasAllowance" to JsonPrimitive(false), "allowance" to JsonPrimitive(0)))
        assertEquals(null, (shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(none))).balance as BalanceUi.Shown).hero.allowance)
        // A figure missing from the answer is never filled in, the allowance no more than the days taken.
        for (gone in listOf("shownTaken", "allowance")) {
            val missing = JsonObject(answer - gone)
            assertEquals(gone, BalanceUi.RulesUnavailable, shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(missing))).balance)
        }
        // Every day is in the rulebook's own words (`leaveAllowanceDaysText`), and without them no figure is written.
        val worded = shownBalance(answer).let { it.copy(dayWords = it.dayWords + ("remaining" to "R") + ("shownTaken" to "T") + ("shownPending" to "P") + ("allowance" to "A")) }
        val hero = (shown(state(HolidayStatus.Loaded).copy(balance = worded)).balance as BalanceUi.Shown).hero
        assertEquals(listOf("R", "T", "P", "A"), listOf(hero.headline, hero.taken, hero.pending, hero.allowance))
        for (gone in listOf("remaining", "shownTaken", "shownPending", "allowance")) {
            assertEquals(gone, BalanceUi.RulesUnavailable, shown(state(HolidayStatus.Loaded).copy(balance = worded.copy(dayWords = worded.dayWords - gone))).balance)
        }
        assertEquals(BalanceUi.AdjustmentsFailed, shown(state(HolidayStatus.Loaded).copy(balance = LeaveBalance.AdjustmentsFailed)).balance)
        assertEquals(BalanceUi.Loading, shown(state(HolidayStatus.Loaded)).balance)
    }

    /**
     * The adjustments card (iOS `AnnualLeaveAdjustmentsCard`): `annualLeaveAdjustmentsCard`'s answer as the data gave it
     * (title, note, order, amounts, reasons, captions, the `negative` flag for red), and no card at all with no rows.
     */
    @Test fun theAdjustmentsCardShowsTheAnswerAsGiven() {
        val answer = JsonObject(mapOf(
            "hasAllowance" to JsonPrimitive(true), "remaining" to JsonPrimitive(26.5), "usedThisYear" to JsonPrimitive(0),
            "shownTaken" to JsonPrimitive(0), "shownPending" to JsonPrimitive(0), "adjustmentDays" to JsonPrimitive(1.5),
            "carriedForward" to JsonPrimitive(0), "allowanceBeforeAdjustments" to JsonPrimitive(25), "allowance" to JsonPrimitive(26.5),
            "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
        ))
        val rows = listOf(
            LeaveAdjustmentRow("a", "+2 days", negative = false, reason = "Long service", caption = "24 Nov 2025 · by Ada Admin"),
            LeaveAdjustmentRow("b", "−0.5 day", negative = true, reason = "No reason given", caption = "Saving… · by Someone"),
        )
        val given = LeaveAdjustmentsCard("Adjustments this leave year", null, rows)
        val card = (shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(answer, "+1.5 days", given))).balance as BalanceUi.Shown).adjustments!!
        assertEquals("Adjustments this leave year", card.title)
        assertEquals(null, card.notCountedNote)
        assertEquals(
            listOf(
                AdjustmentRowUi("a", "Long service", "+2 days", takesOff = false, caption = "24 Nov 2025 · by Ada Admin"),
                AdjustmentRowUi("b", "No reason given", "−0.5 day", takesOff = true, caption = "Saving… · by Someone"),
            ),
            card.rows,
        )
        // No paid allowance: the rows stay, with the rule's note.
        val noAllowance = JsonObject(answer + ("hasAllowance" to JsonPrimitive(false)) + ("adjustmentDays" to JsonPrimitive(0)))
        val note = "Kept, but not counted while there is no paid allowance."
        val kept = (shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(noAllowance, adjustments = given.copy(notCountedNote = note)))).balance as BalanceUi.Shown).adjustments!!
        assertEquals(note, kept.notCountedNote)
        assertEquals(2, kept.rows.size)
        // No rows this leave year (or not the viewer's to see): no card.
        assertEquals(null, (shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(answer))).balance as BalanceUi.Shown).adjustments)
        assertEquals(null, (shown(state(HolidayStatus.Loaded).copy(balance = shownBalance(answer, adjustments = given.copy(rows = emptyList())))).balance as BalanceUi.Shown).adjustments)
    }

    @Test fun theStatesBeforeThePage() {
        assertEquals(PageState.Loading, PersonLeaveViewModel.present(PersonLeaveState.Loading))
        assertEquals(PageState.RulesUnavailable, PersonLeaveViewModel.present(PersonLeaveState.RulesUnavailable))
        assertEquals(PageState.Ready(PersonLeavePage.NotOnTeam), PersonLeaveViewModel.present(PersonLeaveState.NotOnTeam))
    }

    private val heroAnswer = JsonObject(mapOf(
        "hasAllowance" to JsonPrimitive(true), "remaining" to JsonPrimitive(1.5), "usedThisYear" to JsonPrimitive(3),
        "shownTaken" to JsonPrimitive(3), "shownPending" to JsonPrimitive(0), "adjustmentDays" to JsonPrimitive(0),
        "carriedForward" to JsonPrimitive(0), "allowanceBeforeAdjustments" to JsonPrimitive(25), "allowance" to JsonPrimitive(25),
        "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
    ))

    private val basis = LeaveAdjustBasis("org", "lee", "ollie", "2026-01-01", obj("id" to "lee"), "Lee Manager", "The rulebook's note.", obj())

    private val copy = AnnualLeaveAdjustmentCopy(
        "Adjust leave for this year", "Add days", "Take off days", "Reason (required)", "Save adjustment", "Saving\u2026",
        "That adjustment could not be saved.", "Success",
    )
    private val words = AdjustWords.Answer(LeaveAdjustWords(copy, "Adjust Ollie Op's leave", AnnualLeaveAdjustmentSteps(0.5, 0.5, 365.0), "HINT"))

    private fun withForm(
        state: PersonLeaveState,
        draft: AdjustDraft = AdjustDraft(),
        preview: AdjustPreview = AdjustPreview.Loading,
        availability: AdjustAvailability = AdjustAvailability(loaded = true, maySave = true),
        given: AdjustWords = words,
    ) = (PersonLeaveViewModel.withForm(PersonLeaveViewModel.present(state), state, draft, preview, availability, given) as PageState.Ready).value as PersonLeavePage.Shown

    /** The form shows only when the data layer offers it (`canAdjustAnnualLeave`, a paid allowance) and the hero is shown. */
    @Test fun theFormFollowsTheRulebooksBasis() {
        val withBalance = state(HolidayStatus.Loaded).copy(balance = shownBalance(heroAnswer))
        assertEquals(null, withForm(withBalance).adjust)
        val offered = withBalance.copy(adjust = basis)
        val form = withForm(offered).adjust!!
        assertEquals("Ollie Op", form.personName)
        assertEquals("The rulebook's note.", form.note)
        assertEquals(false, form.open)
        // The form's words are the rulebook's (P281).
        assertEquals("HINT", form.noteHint)
        assertEquals("Adjust Ollie Op's leave", form.title)
        assertEquals(copy, form.copy)
        assertEquals(false, form.wordsMissing)
        // Still asked: no words; no answer: "Couldn't load the rules".
        assertEquals(null, withForm(offered, given = AdjustWords.Loading).adjust!!.copy)
        assertEquals(false, withForm(offered, given = AdjustWords.Loading).adjust!!.wordsMissing)
        assertEquals(true, withForm(offered, given = AdjustWords.NoAnswer).adjust!!.wordsMissing)
        // No hero (the balance could not be counted): no form, as iOS shows it under the hero only.
        assertEquals(null, withForm(offered.copy(balance = LeaveBalance.HolidaysMissing)).adjust)
    }

    /** The label and "Remaining becomes" are the preview's (the rulebook's); below zero is flagged; offline is the rulebook's. */
    @Test fun thePreviewAndOfflineStateReachTheForm() {
        val offered = state(HolidayStatus.Loaded).copy(balance = shownBalance(heroAnswer), adjust = basis)
        val draft = AdjustDraft(open = true, adds = false, days = 2.0)
        val line = "Remaining becomes \u22120.5 days \u2014 below zero."
        val form = withForm(offered, draft, AdjustPreview.Answer(LeaveAdjustPreview("\u22122 days", line, belowZero = true))).adjust!!
        assertEquals(true, form.open)
        assertEquals("\u22122 days", form.label)
        assertEquals(false, form.previewMissing)
        assertEquals(line, form.remaining)
        assertEquals(true, form.belowZero)
        assertEquals(-2.0, draft.signedDays, 0.0)
        val offline = withForm(offered, availability = AdjustAvailability(true, false, "Connect to the internet to change this")).adjust!!
        assertEquals(false, offline.maySave)
        assertEquals(false, offline.availabilityMissing)
        assertEquals("Connect to the internet to change this", offline.onlineOnlyMessage)
        assertEquals(null, offline.remaining)
        // The rulebook's least and most (P281): no step past them, and none before the steps are known.
        assertEquals(false, withForm(offered, AdjustDraft(days = 0.5)).adjust!!.canStepDown)
        assertEquals(true, withForm(offered, AdjustDraft(days = 0.5)).adjust!!.canStepUp)
        assertEquals(false, withForm(offered, AdjustDraft(days = 365.0)).adjust!!.canStepUp)
        assertEquals(false, withForm(offered, AdjustDraft(days = 2.0), given = AdjustWords.Loading).adjust!!.canStepDown)
        assertEquals(1.5, PersonLeaveViewModel.stepped(1.0, 1, 0.5, 0.5, 365.0), 0.0)
        assertEquals(0.5, PersonLeaveViewModel.stepped(0.5, -1, 0.5, 0.5, 365.0), 0.0)
    }

    /** Errors: the rulebook's words, "Couldn't load the rules" without an answer, iOS's "could not be saved". */
    @Test fun saveErrorsAreShownAsIos() {
        val offered = state(HolidayStatus.Loaded).copy(balance = shownBalance(heroAnswer), adjust = basis)
        assertEquals("Add a reason for this change.", withForm(offered, AdjustDraft(open = true, error = AdjustError.Text("Add a reason for this change."))).adjust!!.error)
        assertEquals(true, withForm(offered, AdjustDraft(open = true, error = AdjustError.RulesUnavailable)).adjust!!.rulesUnavailable)
        assertEquals(true, withForm(offered, AdjustDraft(open = true, error = AdjustError.NotSaved)).adjust!!.notSaved)
    }

    /**
     * Review M2: while the rulebook is asked nothing stands for its label (never the unsigned amount); with no answer the
     * form says "Couldn't load the rules"; no `offlineAvailability` answer after the first one is the same, never a
     * silent disabled button. Before the first answer it is only loading.
     */
    @Test fun aMissingAnswerIsSaidNeverGuessed() {
        val offered = state(HolidayStatus.Loaded).copy(balance = shownBalance(heroAnswer), adjust = basis)
        val loading = withForm(offered, AdjustDraft(open = true), AdjustPreview.Loading).adjust!!
        assertEquals(null, loading.label)
        assertEquals(null, loading.remaining)
        assertEquals(false, loading.previewMissing)
        val none = withForm(offered, AdjustDraft(open = true), AdjustPreview.NoAnswer).adjust!!
        assertEquals(null, none.label)
        assertEquals(true, none.previewMissing)
        assertEquals(false, withForm(offered, availability = AdjustAvailability()).adjust!!.availabilityMissing)
        assertEquals(true, withForm(offered, availability = AdjustAvailability(loaded = true, maySave = null)).adjust!!.availabilityMissing)
        // Offline with no online-only words: the rules' failure too.
        assertEquals(true, withForm(offered, availability = AdjustAvailability(loaded = true, maySave = false)).adjust!!.availabilityMissing)
    }

    private val saving = AdjustDraft(open = true, adds = false, days = 1.5, saving = true)

    /** Review L9: a confirmed save resets and closes the form and says the rulebook's "Annual leave adjusted for {name}.", with the success haptic. */
    @Test fun aSaveResetsTheFormAndSaysSuccess() {
        val result = LeaveAdjustResult.Answer(NewRecordOutcome.SAVED, successMessage = "Annual leave adjusted for Ollie Op.")
        assertEquals(
            AdjustDraft() to AdjustDone.Adjusted("Success", "Annual leave adjusted for Ollie Op."),
            PersonLeaveViewModel.afterSave(result, saving, "Success", words = Answered(null)),
        )
        assertEquals(SaveFeedback.SavedHaptic, PersonLeaveViewModel.feedbackFor(result))
    }

    /**
     * RULEBOOK §1 "A save whose answer was lost" (1.186.0; it replaces "Pending sync" here): an earlier try that was saved
     * says so in place of "Success"; not known yet keeps the form, with no error and no feedback; not saved is the error.
     */
    @Test fun aLostAnswerSaysTheRulebooksWords() {
        val kept = saving.copy(saving = false)
        fun after(outcome: NewRecordOutcome, typed: Boolean = false, now: Boolean = false) =
            LeaveAdjustResult.Answer(outcome, kept = now).let { PersonLeaveViewModel.afterSave(it, saving, "Success", Answered("words"), typed) to PersonLeaveViewModel.feedbackFor(it) }
        assertEquals(AdjustDraft() to AdjustDone.EarlierSaved("words") to null, after(NewRecordOutcome.OTHER_SAVED))
        assertEquals("the same days, and this press added nothing", AdjustDraft() to AdjustDone.EarlierSaved("words") to null, after(NewRecordOutcome.SAVED, now = true))
        assertEquals("something else is typed: the form stays", kept.copy(told = "words") to null to null, after(NewRecordOutcome.OTHER_SAVED, typed = true))
        assertEquals(kept.copy(told = "words") to null to null, after(NewRecordOutcome.UNKNOWN))
        assertEquals(kept.copy(error = AdjustError.Text("words")) to null to SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED), after(NewRecordOutcome.NOT_SAVED))
        // No words from the rulebook: never a guess at what became of it.
        assertEquals(kept.copy(error = AdjustError.RulesUnavailable) to null, PersonLeaveViewModel.afterSave(LeaveAdjustResult.Answer(NewRecordOutcome.UNKNOWN), saving, "Success"))
    }

    /** Review L5 / L9: a validation refusal keeps the form with the rulebook's words and plays nothing, as iOS. */
    @Test fun aRefusalShowsItsWordsWithNoFeedback() {
        val result = LeaveAdjustResult.Refused("Add a reason for this change.")
        val (draft, done) = PersonLeaveViewModel.afterSave(result, saving, "Success")
        assertEquals(saving.copy(saving = false, error = AdjustError.Text("Add a reason for this change.")), draft)
        assertEquals(null, done)
        assertEquals(null, PersonLeaveViewModel.feedbackFor(result))
    }

    /** Review L2 / L9: a failure with no words is "That adjustment could not be saved.", never the rules' failure. */
    @Test fun aWordlessFailureIsNotSaved() {
        val result = LeaveAdjustResult.Failed(null)
        val (draft, done) = PersonLeaveViewModel.afterSave(result, saving, "Success")
        assertEquals(AdjustError.NotSaved, draft.error)
        assertEquals(null, done)
        val offered = state(HolidayStatus.Loaded).copy(balance = shownBalance(heroAnswer), adjust = basis)
        val form = withForm(offered, draft).adjust!!
        assertEquals(true, form.notSaved)
        assertEquals(false, form.rulesUnavailable)
        assertEquals(SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED), PersonLeaveViewModel.feedbackFor(result))
        assertEquals(AdjustError.Text("permission-denied"), PersonLeaveViewModel.afterSave(LeaveAdjustResult.Failed("permission-denied"), saving, "Success").first.error)
    }
}
