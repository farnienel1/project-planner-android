package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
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
        "parseInvoicing" to { _ -> json("""{"paymentRunMode":"recurring_timeframe"}""") },
        // As the rule (§4.5, 1.204.0) after half months were made weeks on 1 December: a stored run keeps its days, and the first week
        // begins on the 1st, the first day no half month holds. No answer for a day no calendar has.
        "paymentRunHoldingDay" to { a ->
            val input = a[0].jsonObject
            val day = input.getValue("dayKey").jsonPrimitive.content
            val theirs = input.getValue("storedRuns").jsonArray.map { it.jsonObject }.map { it.getValue("startDayKey").jsonPrimitive.content to it.getValue("endDayKey").jsonPrimitive.content }
            (theirs + listOf("2026-11-16" to "2026-11-30", "2026-12-01" to "2026-12-06", "2026-12-07" to "2026-12-13", "2026-12-14" to "2026-12-20")).firstOrNull { day in it.first..it.second }
                ?.let { json("""{"startDayKey":"${it.first}","endDayKey":"${it.second}"}""") } ?: JsonNull
        },
        "userTimesheetSubjects" to { a ->
            assertEquals("asked for this viewer", known!!.timesheets, a[0])
            JsonArray(subjects.map { JsonObject(mapOf("userId" to JsonPrimitive(it))) })
        },
        "timesheetDocumentId" to { a -> JsonPrimitive("timesheet_${a[0].jsonPrimitive.content}_${a[1].jsonPrimitive.content}") },
        "parseOvertimeRequestDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "overtimeNotificationRange" to { a ->
            asked = a[0].jsonObject
            if (asked!!["rangeStart"] == JsonNull && asked!!["dayKey"] == JsonNull) JsonNull
            else json("""{"range":"past","start":"2026-10-29","end":"2026-11-28"}""")
        },
        "timesheetSheetHasActivity" to { a -> JsonPrimitive("operativeSignedAt" in a[0].jsonObject) },
        // As the rule for rows without a last day: the first day must be the same, and one with something on it goes first.
        "pickTimesheetRowForPeriod" to { a ->
            val rows = a[0].jsonArray.map { it.jsonObject }
            assertEquals("known by the first day alone", setOf<JsonElement>(JsonNull), rows.map { it.getValue("endDayKey") }.toSet())
            val sameDay = rows.indices.filter { rows[it]["startDayKey"] == a[1].jsonObject["startDayKey"] }
            JsonPrimitive(sameDay.firstOrNull { rows[it]["hasActivity"] == JsonPrimitive(true) } ?: sameDay.firstOrNull() ?: -1)
        },
    )
    private var known: NoticePages.Known? = NoticePages.Known("2026-12-16", PayRun("2026-12-14", "2026-12-20", "14 – 20 Dec"), JsonObject(emptyMap()), true, json("""{"viewer":{"id":"boss"},"members":[]}"""))
    /** `userTimesheetSubjects`: whose sheets this viewer may open now. */
    private var subjects = listOf("sam", "pat")
    private var requests = listOf(StoredDocument("R1", json("""{"rangeStart":"2026-11-01","rangeEnd":"2026-11-10"}""")))
    /** The sheets filed under the person's id; null: they could not be read. */
    private var filed: List<PayData.Sheet>? = emptyList()
    /** The server gave them all. */
    private var whole = true
    private fun stored(id: String, start: String, end: String, version: String = id, data: String = "{}") = PayData.Sheet(version, id, "sam", start, end, 0, false, json(data))
    private fun pages(answers: Map<String, (JsonArray) -> JsonElement> = rules) = NoticePages(CannedEngine(answers), "Europe/London", { known }, { requests }, { filed?.let { PayData.FiledSheets(it, whole) } })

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

    /** iOS `loadTimesheetVersionChain` (fault 83): an older build filed it under another id. Fails without the fix: a blank second sheet opened. */
    @Test fun aSheetAnOlderBuildFiledUnderAnotherIdOpens() = runTest {
        filed = listOf(
            stored("timesheet_sam_older-blank", "2026-12-14", "2026-12-20"),
            stored("timesheet_sam_1", "2026-12-14", "2026-12-27", data = """{"operativeSignedAt":1}"""),
            stored("timesheet_sam_2", "2026-12-07", "2026-12-13", data = """{"operativeSignedAt":1}"""),
        )
        val pages = pages()
        assertEquals("the one that was filled in", NoticeSheet("timesheet_sam_1", "sam", "2026-12-14", "2026-12-27"), pages.sheet(lists, "sam", null, null))
        for (missing in listOf("pickTimesheetRowForPeriod", "timesheetSheetHasActivity")) assertNull(missing, pages(rules - missing).sheet(lists, "sam", null, null))
        filed = filed!! + stored("timesheet_sam_2026-12-14", "2026-12-14", "2026-12-20", version = "timesheet_sam_2026-12-14_rev1")
        assertEquals("today's id goes first, in its latest version", "timesheet_sam_2026-12-14_rev1", pages.sheet(lists, "sam", null, null)?.documentId)
        filed = null
        assertNull("not read is never no sheet", pages.sheet(lists, "sam", null, null))
    }

    /** 1.201.0 §8: the notice names a first day only, and the run may be one of an earlier payment run setting. Fails without the fix: one day opened. */
    @Test fun theStoredSheetOfTheFirstDaySaysWhichRunItIs() = runTest {
        val elsewhere = lists.copy(awaiting = emptyList(), signed = emptyList(), exported = emptyList())
        filed = listOf(stored("timesheet_sam_2026-11-01", "2026-11-01", "2026-11-15"), stored("timesheet_oldsam_9", "2026-11-16", "2026-11-30"))
        assertEquals(NoticeSheet("timesheet_sam_2026-11-01", "sam", "2026-11-01", "2026-11-15"), pages().sheet(elsewhere, "sam", null, "2026-11-01"))
        assertEquals("under an earlier login", NoticeSheet("timesheet_oldsam_9", "sam", "2026-11-16", "2026-11-30"), pages().sheet(elsewhere, "sam", null, "2026-11-16"))
        // Also when it took the first day of the present run.
        filed = listOf(stored("timesheet_sam_2026-12-14", "2026-12-14", "2026-12-31"))
        assertEquals("2026-12-31", pages().sheet(elsewhere, "sam", null, "2026-12-14")?.endDayKey)
        // None of that day: the run around it, with the sheet stored under its first day and that sheet's own last day.
        filed = listOf(stored("timesheet_sam_2026-12-01", "2026-12-01", "2026-12-31"))
        assertEquals(NoticeSheet("timesheet_sam_2026-12-01", "sam", "2026-12-01", "2026-12-31"), pages().sheet(elsewhere, "sam", null, "2026-12-09"))
        whole = false
        assertNull("the phone's own copy may miss that day's own sheet", pages().sheet(elsewhere, "sam", null, "2026-12-09"))
        whole = true
        // None stored: the one run that holds the day (1.204.0), whole. Not known from the phone's own copy: the list stays.
        filed = emptyList()
        val first = NoticeSheet("timesheet_sam_2026-12-01", "sam", "2026-12-01", "2026-12-06")
        for (day in listOf("2026-12-01", "2026-12-03")) assertEquals(day, first, pages().sheet(elsewhere, "sam", null, day))
        assertEquals("2026-12-07" to "2026-12-13", pages().sheet(elsewhere, "sam", null, "2026-12-09")?.let { it.startDayKey to it.endDayKey })
        assertEquals("the half month that ended on it, not the week", "2026-11-16" to "2026-11-30", pages().sheet(elsewhere, "sam", null, "2026-11-30")?.let { it.startDayKey to it.endDayKey })
        assertNull("a day no calendar has", pages().sheet(elsewhere, "sam", null, "week 51"))
        assertEquals(NoticeSheet("timesheet_sam_2026-12-14", "sam", "2026-12-14", "2026-12-20"), pages().sheet(elsewhere, "sam", null, "2026-12-14"))
        whole = false
        assertNull(pages().sheet(elsewhere, "sam", null, "2026-12-14"))
        filed = listOf(stored("timesheet_sam_2026-12-14", "2026-12-14", "2026-12-31"))
        assertEquals("one the phone holds opens", "2026-12-31", pages().sheet(elsewhere, "sam", null, "2026-12-14")?.endDayKey)
    }

    /** The notice was sent while they were this person's line manager; somebody else is now. */
    @Test fun aFormerLineManagersOldNoticeStaysOnTheList() = runTest {
        subjects = listOf("pat")
        val theirs = lists.copy(awaiting = lists.awaiting.filter { it.personId == "pat" }, signed = emptyList(), exported = emptyList())
        assertNull("the week it names", pages().sheet(theirs, "sam", monday, null))
        assertNull("the current pay run", pages().sheet(theirs, "sam", null, null))
        assertEquals("somebody they still manage", "pat1", pages().sheet(theirs, "pat", monday, null)?.documentId)
        assertNull("no answer about whose sheets they may open", pages(rules - "userTimesheetSubjects").sheet(theirs, "pat", null, null))
    }

    /** The Exported list also has people `userTimesheetSubjects` leaves out (somebody deactivated); only what it lists opens. */
    @Test fun aSheetOnTheExportedListOpensAndNoOtherOfThatPerson() = runTest {
        subjects = emptyList()
        val exportedOnly = lists.copy(awaiting = emptyList(), signed = emptyList())
        assertEquals("sam-first", pages().sheet(exportedOnly, "sam", monday, null)?.documentId)
        assertNull(pages().sheet(exportedOnly, "sam", null, "2026-11-30"))
    }

    @Test fun thePersonIsMatchedInAnyLetterCase() = runTest {
        assertEquals(NoticeSheet("timesheet_sam_2026-12-14", "sam", "2026-12-14", "2026-12-20"), pages().sheet(lists, "SAM", null, null))
        assertEquals("sam", pages().sheet(lists, "SAM", monday, null)?.personId)
    }

    @Test fun somebodyNotInTheCompanyOrNoRulebookLeavesTheList() = runTest {
        assertNull(pages().sheet(lists, "gone", monday, null))
        assertNull(pages(rules - "dayKeyInOrganizationZone").sheet(lists, "sam", monday, null))
        assertNull(pages(rules - "paymentRunHoldingDay").sheet(lists, "sam", null, "2026-12-09"))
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
