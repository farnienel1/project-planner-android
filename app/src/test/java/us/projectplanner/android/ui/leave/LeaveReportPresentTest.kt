package us.projectplanner.android.ui.leave

import us.projectplanner.android.data.PersonLeaveState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.LeaveReportState
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.components.PageState

/** The report's display of the rulebook's answers: year pill titles, day ranges, and no guess on a missing figure. */
class LeaveReportPresentTest {
    private fun year(start: String, end: String) = JsonObject(mapOf("startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end)))
    private val user = JsonObject(mapOf("id" to JsonPrimitive("ollie"), "displayName" to JsonPrimitive("Ollie Op"), "email" to JsonPrimitive("ollie@example.test")))

    private val row = JsonObject(mapOf(
        "id" to JsonPrimitive("h1"), "startDayKey" to JsonPrimitive("2026-12-11"), "endDayKey" to JsonPrimitive("2026-12-15"),
        "days" to JsonPrimitive(3),
    ))

    private fun state(rowDaysTexts: List<String> = listOf("3 days"), row: JsonObject = this.row) = LeaveReportState.Ready(
        user = user,
        years = listOf(year("2026-01-01", "2026-12-31"), year("2025-04-01", "2026-03-31")),
        selected = year("2026-01-01", "2026-12-31"),
        report = JsonObject(mapOf("rows" to JsonArray(listOf(row)), "totalDays" to JsonPrimitive(3))),
        totalText = "3 days",
        rowDaysTexts = rowDaysTexts,
        fromCache = false,
        failedSources = 0,
    )

    @Test fun yearTitles() {
        assertEquals("2026", LeaveReportViewModel.yearTitle(year("2026-01-01", "2026-12-31"))?.title)
        assertEquals("2025/26", LeaveReportViewModel.yearTitle(year("2025-04-01", "2026-03-31"))?.title)
    }

    @Test fun theRulebooksRowsAreShown() {
        val page = (LeaveReportViewModel.present(state()) as PageState.Ready).value as LeaveReportPage.Shown
        assertEquals("Ollie Op", page.name)
        assertEquals(listOf("2026", "2025/26"), page.years.map { it.title })
        assertEquals(listOf(ReportRow("h1", "11 Dec 2026 – 15 Dec 2026", "3 days")), page.rows)
        assertEquals("3 days", page.totalText)
    }

    /** Known issue #95: while the year's bank holidays load the report waits; without them it says so. */
    @Test fun theBankHolidayStatesAreShown() {
        assertEquals(PageState.Loading, LeaveReportViewModel.present(LeaveReportState.Loading))
        // Their leave settings in this company were not read (1.195.0): the rulebook's words, and no days.
        assertEquals(PageState.Ready(LeaveReportPage.DetailsNotRead("not loaded")), LeaveReportViewModel.present(LeaveReportState.DetailsNotRead("not loaded")))
        val counted = (LeaveReportViewModel.present(state()) as PageState.Ready).value as LeaveReportPage.Shown
        assertEquals(false, counted.holidaysMissing)
        val missing = (LeaveReportViewModel.present(state().copy(holidaysMissing = true)) as PageState.Ready).value as LeaveReportPage.Shown
        assertEquals(true, missing.holidaysMissing)
        // The rulebook's figures are still shown, counted without the bank holidays that did not load.
        assertEquals("3 days", missing.totalText)
    }

    /** Known issue #1410: the page's list then says "Not loaded yet", never "0 days". */
    @Test fun leaveThatWasNotReadIsToldToThePage() {
        assertEquals(NotRead.WAITING, (LeaveReportViewModel.present(state().copy(unread = NotRead.WAITING)) as PageState.Ready).unread)
        assertEquals(null, (LeaveReportViewModel.present(state()) as PageState.Ready).unread)
    }

    /** Known issue #1410: with the people not read nobody knows whether they are on the team, so the page does not say they are not. */
    @Test fun aPersonWhoWasNotReadIsNotCalledOffTheTeam() {
        assertEquals(PageState.RecordUnread(NotRead.WAITING), LeaveReportViewModel.present(LeaveReportState.Unread(NotRead.WAITING)))
        assertEquals(PageState.Ready(LeaveReportPage.NotOnTeam), LeaveReportViewModel.present(LeaveReportState.NotOnTeam))
        assertEquals(PageState.RecordUnread(NotRead.FAILED), PersonLeaveViewModel.present(PersonLeaveState.Unread(NotRead.FAILED)))
    }

    @Test fun aMissingFigureIsNeverGuessed() {
        // A row whose days the rulebook gave no words for (`leaveDaysText`), or with no date.
        assertEquals(PageState.RulesUnavailable, LeaveReportViewModel.present(state(rowDaysTexts = emptyList())))
        assertEquals(PageState.RulesUnavailable, LeaveReportViewModel.present(state(row = JsonObject(row + ("startDayKey" to JsonNull)))))
    }
}
