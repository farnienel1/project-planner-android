package us.projectplanner.android.ui.pay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [TimesheetPdfPage.from] reads `timesheetDocument`'s answer (the contract's "an export of REV 1", 1.142.0) as it is. */
class TimesheetPdfPageTest {
    private val answer = Json.parseToJsonElement(
        """{"title":"Timesheet","brand":"Project Planner","metaRows":[[{"label":"Company","value":"Raccord"},{"label":"Name","value":"Ada Booked"}],
            [{"label":"Generated","value":"5 Oct 2026, 09:07"},{"label":"PAYMENT RUN","value":"16 – 30 September 2026"}],
            [{"label":"VAT number","value":"GB 123"},null]],"columns":["Date / Project","Details","Amount"],
            "rows":[{"date":"Thu 17 Sept","jobNumber":"J-1","name":"Site One","details":"07:00–16:00 · 1.00 day × £225.00/day = £225.00","amount":225,"amountText":"£225.00"}],
            "emptyMessage":"No work entries were found for this timesheet period.","totalLabel":"Total timesheet amount","totalText":"£625.74",
            "notesTitle":"Rate change notes","notes":["Line manager counter-signed by Pat Lee on 3 Oct 2026, 00:30."]}""",
    ).jsonObject

    @Test fun theRulesPageIsReadWordForWord() {
        val page = TimesheetPdfPage.from(answer)!!
        assertEquals("Timesheet", page.title)
        assertEquals(TimesheetPdfMeta("PAYMENT RUN", "16 – 30 September 2026"), page.metaRows[1].second)
        assertNull(page.metaRows[2].second)
        assertEquals(listOf("Date / Project", "Details", "Amount"), page.columns)
        assertEquals(TimesheetPdfRow("Thu 17 Sept", "J-1", "Site One", "07:00–16:00 · 1.00 day × £225.00/day = £225.00", "£225.00"), page.rows.single())
        assertEquals("£625.74", page.totalText)
        assertEquals(listOf("Line manager counter-signed by Pat Lee on 3 Oct 2026, 00:30."), page.notes)
    }

    @Test fun anAnswerOfAnotherShapeIsNoPage() {
        assertNull(TimesheetPdfPage.from(null))
        assertNull(TimesheetPdfPage.from(Json.parseToJsonElement(answer.toString().replace("\"totalText\":\"£625.74\",", "")).jsonObject))
        assertNull(TimesheetPdfPage.from(Json.parseToJsonElement(answer.toString().replace("\"Details\",", "")).jsonObject))
        // A cell that is neither empty (null) nor a label and a value is no page, never a page with the cell left out.
        assertNull(TimesheetPdfPage.from(Json.parseToJsonElement(answer.toString().replace(",\"value\":\"GB 123\"", "")).jsonObject))
        assertNull(TimesheetPdfPage.from(Json.parseToJsonElement(answer.toString().replace("\"GB 123\"},null]", "\"GB 123\"},7]")).jsonObject))
    }
}
