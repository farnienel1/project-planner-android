package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.rulebook.LeaveAdjustmentRow
import us.projectplanner.android.rulebook.LeaveAdjustmentsCard
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveRecordRow
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.ui.components.PageState

/** A Team person's leave page from [PersonLeaveData]'s answer: the bank holidays reach the calendar (known issue #95). */
class PersonLeavePresentTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private val record = obj("id" to "h-xmas", "startDayKey" to "2026-12-24", "endDayKey" to "2026-12-29", "timeSlot" to "FULL DAY", "status" to "approved")

    private fun state(status: HolidayStatus, holidays: Map<String, String> = mapOf("2026-12-25" to "Christmas Day")) = PersonLeaveState.Ready(
        person = obj("id" to "ollie", "displayName" to "Ollie Op", "email" to "ollie@example.test"),
        canOpenReport = true,
        todayKey = "2026-12-08",
        monthKey = "2026-12",
        dayKinds = (1..31).associate { d -> "2026-12-%02d".format(d) to obj("kind" to if (d == 24) "approvedFull" else "none") },
        records = listOf(LeaveRecordRow(record, 2.0, note = "Ignored here")),
        bankHolidays = holidays,
        bankHolidayStatus = status,
        fromCache = false,
        failedSources = 0,
    )

    private fun shown(state: PersonLeaveState) = (PersonLeaveViewModel.present(state) as PageState.Ready).value as PersonLeavePage.Shown

    @Test fun theBankHolidaysReachTheCalendar() {
        val page = shown(state(HolidayStatus.Loaded))
        assertEquals("Christmas Day", page.days.first { it.dayKey == "2026-12-25" }.bankHoliday)
        assertEquals(null, page.days.first { it.dayKey == "2026-12-24" }.bankHoliday)
        assertEquals(2.0, page.records.single().days)
        assertEquals(false, page.holidaysMissing)
        // The decision note is My leave's only (iOS `HolidayRowView`); the person page leaves it out.
        assertEquals(null, page.records.single().note)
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
            "carriedForward" to JsonPrimitive(0), "allowanceBeforeAdjustments" to JsonPrimitive(25),
            "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
        ))
        val shown = shown(state(HolidayStatus.Loaded).copy(balance = LeaveBalance.Shown(answer, obj(), "+2 days"))).balance as BalanceUi.Shown
        assertEquals("23.5", shown.hero.headline)
        assertEquals("0.5", shown.hero.pending)
        assertEquals("+2 days", shown.hero.adjusted)
        // Adjusted: no Allowance tile (as My leave).
        assertEquals(null, shown.hero.allowance)
        // A figure missing from the answer is never filled in.
        val missing = JsonObject(answer - "shownTaken")
        assertEquals(BalanceUi.RulesUnavailable, shown(state(HolidayStatus.Loaded).copy(balance = LeaveBalance.Shown(missing, obj(), null))).balance)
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
            "carriedForward" to JsonPrimitive(0), "allowanceBeforeAdjustments" to JsonPrimitive(25),
            "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
        ))
        val rows = listOf(
            LeaveAdjustmentRow("a", "+2 days", negative = false, reason = "Long service", caption = "24 Nov 2025 · by Ada Admin"),
            LeaveAdjustmentRow("b", "−0.5 day", negative = true, reason = "No reason given", caption = "Saving… · by Someone"),
        )
        val given = LeaveAdjustmentsCard("Adjustments this leave year", null, rows)
        val card = (shown(state(HolidayStatus.Loaded).copy(balance = LeaveBalance.Shown(answer, obj(), "+1.5 days", given))).balance as BalanceUi.Shown).adjustments!!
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
        val kept = (shown(state(HolidayStatus.Loaded).copy(balance = LeaveBalance.Shown(noAllowance, obj(), null, given.copy(notCountedNote = note)))).balance as BalanceUi.Shown).adjustments!!
        assertEquals(note, kept.notCountedNote)
        assertEquals(2, kept.rows.size)
        // No rows this leave year (or not the viewer's to see): no card.
        assertEquals(null, (shown(state(HolidayStatus.Loaded).copy(balance = LeaveBalance.Shown(answer, obj(), null))).balance as BalanceUi.Shown).adjustments)
        assertEquals(null, (shown(state(HolidayStatus.Loaded).copy(balance = LeaveBalance.Shown(answer, obj(), null, given.copy(rows = emptyList())))).balance as BalanceUi.Shown).adjustments)
    }

    @Test fun theStatesBeforeThePage() {
        assertEquals(PageState.Loading, PersonLeaveViewModel.present(PersonLeaveState.Loading))
        assertEquals(PageState.RulesUnavailable, PersonLeaveViewModel.present(PersonLeaveState.RulesUnavailable))
        assertEquals(PageState.Ready(PersonLeavePage.NotOnTeam), PersonLeaveViewModel.present(PersonLeaveState.NotOnTeam))
    }
}
