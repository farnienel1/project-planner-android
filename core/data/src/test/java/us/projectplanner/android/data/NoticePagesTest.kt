package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument

/** Which timesheet or payrun a notice opens ([NoticePages]); the rulebook's answers are canned (`OvertimeRulesTest`, `PayRulesTest` ask the real one). */
class NoticePagesTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val monday = 1_796_601_600_000L // Monday 7 December 2026, midnight in London
    private var asked: JsonObject? = null

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "dayKeyInOrganizationZone" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.take(10)) },
        "resolveTimesheetPeriod" to { a ->
            val start = a[0].jsonObject.getValue("storedStartDayKey").jsonPrimitive.content
            if (start == "2026-12-14") json("""{"startDayKey":"2026-12-14","endDayKey":"2026-12-20"}""") else json("""{"startDayKey":"$start","endDayKey":"$start"}""")
        },
        "timesheetDocumentId" to { a -> JsonPrimitive("timesheet_${a[0].jsonPrimitive.content}_${a[1].jsonPrimitive.content}") },
        "parseOvertimeRequestDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "overtimeNotificationRange" to { a ->
            asked = a[0].jsonObject
            if (asked!!["rangeStart"] == JsonNull && asked!!["dayKey"] == JsonNull) JsonNull
            else json("""{"range":"past","start":"2026-10-29","end":"2026-11-28"}""")
        },
    )
    private var known: NoticePages.Known? = NoticePages.Known("2026-12-16", PayRun("2026-12-14", "2026-12-20", "14 – 20 Dec"), JsonObject(emptyMap()), true, listOf("sam", "pat"))
    private var requests = listOf(StoredDocument("R1", json("""{"rangeStart":"2026-11-01","rangeEnd":"2026-11-10"}""")))
    private fun pages(answers: Map<String, (JsonArray) -> JsonElement> = rules) = NoticePages(CannedEngine(answers), "Europe/London", { known }, { requests })

    private fun row(person: String, start: String, doc: String, bucket: String) = SheetRow(doc, doc, person, person, start, start, bucket, "")
    private val lists = UserTimesheets(
        "2026-12-16", true,
        awaiting = listOf(row("sam", "2026-12-07", "timesheet_oldsam_1_rev1", "awaiting"), row("pat", "2026-12-07", "pat1", "awaiting")),
        signed = listOf(row("sam", "2026-11-30", "sam0", "signed")),
        exported = listOf(row("sam", "2026-12-07", "sam-first", "exported"), row("gone", "2026-12-07", "gone1", "exported").copy(left = LeftPerson(null))),
    )

    @Test fun theNamedWeeksSheetOpensUnderTheIdItIsStoredUnder() = runTest {
        assertEquals(NoticeSheet("timesheet_oldsam_1_rev1", "sam", "2026-12-07", "2026-12-07"), pages().sheet(lists, "sam", monday, "2026-11-30"))
        assertEquals("no week on the notice: its day", "sam0", pages().sheet(lists, "sam", null, "2026-11-30")?.documentId)
    }

    @Test fun noWeekAndNoDayIsTheCurrentPayRunOfTheirOwnSheet() = runTest {
        assertEquals(NoticeSheet("timesheet_sam_2026-12-14", "sam", "2026-12-14", "2026-12-20"), pages().sheet(lists, "sam", null, null))
    }

    @Test fun somebodyNotInTheCompanyOrNoRulebookLeavesTheList() = runTest {
        assertNull(pages().sheet(lists, "gone", monday, null))
        assertNull(pages(rules - "dayKeyInOrganizationZone").sheet(lists, "sam", monday, null))
        assertNull(pages(rules - "resolveTimesheetPeriod").sheet(lists, "sam", null, null))
        known = null
        assertNull(pages().sheet(lists, "sam", monday, null))
    }

    @Test fun anOvertimeNoticeOpensThePayrunOfItsRequest() = runTest {
        assertEquals(NoticeRange("2026-10-29", "2026-11-28"), pages().overtime("sam", "r1", "2026-12-01"))
        assertEquals("the request is matched in any letter case", JsonPrimitive("2026-11-01"), asked!!["rangeStart"])
        requests = emptyList()
        assertEquals(NoticeRange("2026-10-29", "2026-11-28"), pages().overtime("sam", "r1", "2026-12-01"))
        assertEquals(JsonNull, asked!!["rangeStart"])
        assertNull("nothing named: the payruns", pages().overtime("sam", "r1", null))
        assertNull(pages(rules - "overtimeNotificationRange").overtime("sam", null, "2026-12-01"))
        known = known!!.copy(organizationLoaded = false)
        assertNull("the payday is not known", pages().overtime("sam", null, "2026-12-01"))
    }
}
