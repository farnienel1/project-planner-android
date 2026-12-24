package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * Warnings' unbooked-labour rows ([UnbookedWarningRows], known issue #108): the roster fold, the rule's input from the
 * records, the rows and the dismissals are each the rulebook's. The stand-in answers with what node gave from the packed
 * 1.143.0 script, and again from the 1.148.0 script with the same answers, for the emulator case (`UnbookedLabourInputRulesTest`, no bank holiday); the real engine is checked
 * there.
 */
class UnbookedWarningRowsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** Node's `unbookedLabourRows` answer (Ada and Bob on Tuesday, Bob on Wednesday). */
    private val nodeRows = Json.parseToJsonElement(
        """[{"id":"unbooked-2026-12-15-u-ada","operativeId":"op1","operativeName":"Ada Booked","userId":"u-ada","personKey":"u-ada","dayKey":"2026-12-15","missingHours":8,"message":"Ada Booked is missing 8h on Tuesday 15 December.","severity":"high"},
            {"id":"unbooked-2026-12-15-u-bob","operativeId":"u-bob","operativeName":"Bob Free","userId":"u-bob","personKey":"u-bob","dayKey":"2026-12-15","missingHours":8,"message":"Bob Free is missing 8h on Tuesday 15 December.","severity":"high"},
            {"id":"unbooked-2026-12-16-u-bob","operativeId":"u-bob","operativeName":"Bob Free","userId":"u-bob","personKey":"u-bob","dayKey":"2026-12-16","missingHours":8,"message":"Bob Free is missing 8h on Wednesday 16 December.","severity":"high"}]""",
    ).jsonArray

    private val folded = json("""{"people":[{"id":"u-ada","email":"ada@x.test"}],"userIdAliases":{"u-ada-old":"u-ada"}}""")
    private val builtInput = json("""{"built":true}""")
    private var fromRecordsAsked: JsonObject? = null
    private var rowsAsked: JsonElement? = null

    private fun engine(
        rows: JsonElement? = nodeRows,
        dismissed: Set<String> = emptySet(),
        fromRecords: JsonElement? = builtInput,
        roster: JsonElement? = folded,
        active: Boolean = true,
    ) = CannedEngine(buildMap {
        if (roster != null) put("rosterPeople") { _: JsonArray -> roster }
        if (fromRecords != null) put("unbookedLabourInputFromRecords") { args: JsonArray -> fromRecordsAsked = args[0].jsonObject; fromRecords }
        if (rows != null) put("unbookedLabourRows") { args: JsonArray -> rowsAsked = args[0]; rows }
        if (active) put("isWarningActive") { args: JsonArray ->
            JsonPrimitive(args[0].jsonObject.getValue("resolutionKey").jsonPrimitive.content !in dismissed)
        }
    })

    private val window = json("""{"startDayKey":"2026-12-14","endDayKey":"2026-12-16","dayKeys":["2026-12-14","2026-12-15","2026-12-16"]}""")
    private val user = json("""{"id":"u-ada","email":"ada@x.test"}""")
    private val oldUser = json("""{"id":"u-ada-old","email":"ADA@x.test"}""")
    private val booking = json("""{"id":"b1","operativeId":"u-ada-old","status":"Confirmed","timeSlot":"FULL DAY","dateMs":1797206400000}""")

    private suspend fun rows(engine: CannedEngine) = UnbookedWarningRows(engine, "Europe/London").rows(
        window = window,
        detection = json("""{"includeWeekendsForUnbookedLabour":false}"""),
        daySettings = json("""{"payrollPolicy":{"standardDayStart":"07:30"},"payrollPolicyState":null}"""),
        users = listOf(user, oldUser),
        operatives = emptyList(),
        labour = listOf(booking),
        managerBookings = emptyList(),
        holidays = emptyList(),
        scope = json("""{"kind":"all"}"""),
        bankHolidayDayKeys = emptyList(),
        decisions = json("""{}"""),
    )

    @Test fun eachRowIsTheRulebooksWithItsMessageDayAndPriority() = runTest {
        val listed = rows(engine())!!
        assertEquals(
            listOf(
                NoticeRow("unbooked-2026-12-15-u-ada", NoticeRow.UNBOOKED, "2026-12-15", "", "Ada Booked is missing 8h on Tuesday 15 December.", severity = "high", rule = nodeRows[0].jsonObject),
                NoticeRow("unbooked-2026-12-15-u-bob", NoticeRow.UNBOOKED, "2026-12-15", "", "Bob Free is missing 8h on Tuesday 15 December.", severity = "high", rule = nodeRows[1].jsonObject),
                NoticeRow("unbooked-2026-12-16-u-bob", NoticeRow.UNBOOKED, "2026-12-16", "", "Bob Free is missing 8h on Wednesday 16 December.", severity = "high", rule = nodeRows[2].jsonObject),
            ),
            listed,
        )
        // The rule's own built input goes to `unbookedLabourRows`, untouched.
        assertEquals(builtInput, rowsAsked)
    }

    @Test fun theRuleGetsTheFoldedRosterItsAliasesAndTheWindow() = runTest {
        rows(engine())
        val asked = fromRecordsAsked!!
        assertEquals(folded.getValue("people"), asked["users"])
        assertEquals(folded.getValue("userIdAliases"), asked["userIdAliases"])
        assertEquals(JsonPrimitive("2026-12-14"), asked["startDayKey"])
        assertEquals(JsonPrimitive("2026-12-16"), asked["endDayKey"])
        assertEquals(JsonArray(listOf(JsonObject(booking + ("date" to JsonPrimitive(1797206400000))))), asked["bookings"])
    }

    @Test fun aDismissedRowIsLeftOutAsTheRulebookSays() = runTest {
        val listed = rows(engine(dismissed = setOf("unbooked-2026-12-15-u-bob")))!!
        assertEquals(listOf("unbooked-2026-12-15-u-ada", "unbooked-2026-12-16-u-bob"), listed.map { it.key })
    }

    @Test fun anyRuleWithoutAnAnswerIsNoListNeverAnEmptyOne() = runTest {
        assertNull(rows(engine(roster = null)))
        assertNull(rows(engine(fromRecords = null)))
        assertNull(rows(engine(rows = null)))
        assertNull(rows(engine(active = false)))
        // A row without its message is not shown with Kotlin words.
        assertNull(rows(engine(rows = Json.parseToJsonElement("""[{"id":"unbooked-x","dayKey":"2026-12-15"}]"""))))
    }

    @Test fun theYearsToLoadBankHolidaysForAreTheWindowsEnds() {
        assertEquals(setOf(2026, 2027), UnbookedWarningRows.years(json("""{"startDayKey":"2026-12-28","endDayKey":"2027-01-03"}""")))
        assertEquals(setOf(2026), UnbookedWarningRows.years(window))
        assertNull(UnbookedWarningRows.years(json("""{"startDayKey":"2026-12-28"}""")))
    }
}
