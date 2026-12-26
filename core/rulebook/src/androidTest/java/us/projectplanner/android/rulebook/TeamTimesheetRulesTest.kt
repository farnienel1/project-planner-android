package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The rows of User timesheets (TeamTimesheetRules.kt) against the real packed rulebook: each list wrapper says what the single call says. */
@RunWith(AndroidJUnit4::class)
class TeamTimesheetRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun contract(name: String): Pair<JsonObject, JsonElement> {
        val call = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .first { it["function"]?.jsonPrimitive?.content == "timesheetPayrollLines" && it["name"]?.jsonPrimitive?.content?.startsWith(name) == true }
        return call.getValue("input").jsonObject to call.getValue("expected")
    }

    @Test fun manySheetsLinesAreEachSheetsOwn() = runTest {
        val (input, expected) = contract("labour, a row id")
        val none = JsonObject(input + mapOf("bookings" to JsonArray(emptyList()), "managerSiteBookings" to JsonArray(emptyList())))
        val lines = engine.timesheetPayrollLinesEach(listOf(input, none))!!
        assertEquals(expected, lines[0])
        assertEquals(0, lines[1].getValue("lines").jsonArray.size)
        assertEquals(emptyList<JsonObject>(), engine.timesheetPayrollLinesEach(emptyList()))
    }

    @Test fun aPaymentRunWithItsMonthInFull() = runTest {
        assertEquals(
            listOf("16 – 30 November 2026", "26 October – 25 November 2026", ""),
            engine.paymentRunPeriodTexts(listOf("2026-11-16" to "2026-11-30", "2026-10-26" to "2026-11-25", "2026-11-16" to "")),
        )
        assertEquals(emptyList<String>(), engine.paymentRunPeriodTexts(emptyList()))
    }

    /** RULEBOOK §37 (P200): hours to the nearest half hour, a declined expense counts nothing. */
    @Test fun aRowsFigures() = runTest {
        val sheets = listOf(
            ListedSheet("timesheet_ollie_1", objOf("""{"userId":"ollie","operativeSignedAt":"2026-12-07T09:00:00Z","operativeSignatureImageBase64":"abc",
                "expenseEntries":[{"id":"e1","title":"Fuel","amount":20,"date":"2026-12-02T12:00:00Z"}],
                "priceWorkEntries":[{"id":"p1","title":"Tiling","amount":120,"startDate":"2026-12-03T12:00:00Z"}]}"""), listOf("ollie")),
        )
        val loaded = engine.timesheetLoadedSheetsForList(sheets, zone, 1796724000000)!!
        assertEquals("the pictures are left out", null, loaded.single().text("operativeSignatureImageBase64"))
        val entries = listOf("priceWorkEntries", "expenseEntries").flatMap { loaded.single().getValue(it).jsonArray }.map { it.jsonObject }
        val prints = engine.timesheetEntryFingerprintMaps(listOf(entries, emptyList()))!!
        assertEquals(engine.timesheetEntryFingerprintMap(entries), prints[0])
        assertEquals(JsonObject(emptyMap()), prints[1])
        val person = objOf("""{"id":"ollie","employmentType":"self_employed"}""")
        val days = engine.timesheetDaysEach(listOf(person to DayKeyRange("2026-11-30", "2026-12-06")), zone)!!
        assertEquals(engine.timesheetDaysForPerson(person, "2026-11-30", "2026-12-06", zone), days.single().map { it.jsonPrimitive.content })
        fun totals(lines: String) = JsonObject(mapOf(
            "sheet" to loaded.single(), "payrollLines" to arrOf(lines), "extrasMode" to JsonPrimitive("decided"), "timeZone" to JsonPrimitive(zone),
            "timesheetDays" to days.single(), "entryFingerprints" to prints[0],
        ))
        val inputs = listOf(
            totals("""[{"id":"a","dayKey":"2026-12-01","paidHours":8.2,"amount":0,"isOvertimeLine":false},{"id":"a-ot","dayKey":"2026-12-01","paidHours":2,"amount":0,"isOvertimeLine":true,"otMultiplier":1.5}]"""),
            totals("[]"),
        )
        val answered = engine.timesheetTotalsEach(inputs)!!
        assertEquals(inputs.map { engine.timesheetTotals(it) }, answered)
        assertEquals(
            listOf("Hrs 11 · OT 2 · PW £120.00 · Exp £20.00", "Hrs 0 · OT 0 · PW £120.00 · Exp £20.00"),
            engine.timesheetRowFigureLines(answered, "GBP"),
        )
    }

    /** A signed sheet whose bookings changed is on neither list until the person signs again; its page says so in these words. */
    @Test fun aSignedSheetWhoseBookingsChangedIsBackWithThePerson() = runTest {
        val fields = engine.parseTimesheetStatusFields(objOf("""{"operativeSignedAt":"2026-12-07T08:00:00Z","operativeSignedByName":"Ollie Hand"}"""))!!
        suspend fun bucket(change: String) = engine.timesheetListBucket(fields, hasLineManager = true, change = objOf(change))
        assertEquals("nothing changed", "awaiting", engine.timesheetListBucket(fields, hasLineManager = true))
        assertEquals("unsigned", bucket("""{"reopened":true,"waitingFor":"person"}"""))
        assertEquals("awaiting", bucket("""{"reopened":true,"waitingFor":"lineManager"}"""))
        assertEquals("Bookings changed — sign again", engine.textConstant("SIGNED_TIMESHEET_CHANGED_STATUS"))
    }

    @Test fun anExportedSheetWhoseBookingsChangedHasAnUpdateDue() = runTest {
        val id = engine.timesheetDocumentId("ollie", "2026-11-30", zone)!!
        val versions = engine.timesheetVersionsForPeriod(listOf(id to objOf("""{"userId":"ollie","operativeSignedAt":"2026-12-07T08:00:00Z","managerSignedAt":"2026-12-07T09:00:00Z","exportedAt":"2026-12-07T10:00:00Z"}""")))!!.single()
        val due = engine.timesheetRevisionsDue(listOf(
            versions to objOf("""{"changed":true,"exported":true}"""),
            versions to objOf("""{"changed":false,"exported":true}"""),
            versions to null,
        ))!!
        assertEquals(listOf(true, false, false), due)
        assertTrue(engine.timesheetRevisionDue(versions, objOf("""{"changed":true,"exported":true}"""))!!.flag("due")!!)
        assertEquals("Update to sign", engine.textConstant("TIMESHEET_REVISION_DUE_STATUS"))
        assertFalse(engine.timesheetRevisionsDue(emptyList())!!.any { it })
    }
}
