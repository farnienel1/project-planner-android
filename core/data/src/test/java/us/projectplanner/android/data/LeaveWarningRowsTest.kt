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
import us.projectplanner.android.rulebook.Maybe

/**
 * Warnings' annual-leave rows ([LeaveWarningRows], 1.148.0, known issues #108, #109, #394): the roster fold, the leave
 * rows, the scope and the dismissals are each the rulebook's. The stand-in answers with what node gave from the packed
 * 1.148.0 script for Ollie booked on full-day leave and Mia booked at the office on AM leave stored under her second
 * login (`ScheduleDataTest.annualLeaveRowsAreTheRulebooksWithTheRosterFolded` runs the real engine).
 */
class LeaveWarningRowsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val nodeRows = Json.parseToJsonElement(
        """[{"id":"leave-clash-2026-12-08-ollie-h1","kind":"leave_clash","personKey":"ollie","userId":"ollie","dayKey":"2026-12-08","clashes":[{"bookingId":"b1","kind":"operative"}],"severity":"high","title":"Booked during annual leave","message":"Ollie Op is booked C1 One 07:30–16:00 on Tuesday 8 December while on full-day annual leave."},
            {"id":"leave-clash-2026-12-09-mia-h2","kind":"leave_clash","personKey":"mia","userId":"mia","dayKey":"2026-12-09","clashes":[{"bookingId":"m1","kind":"manager"}],"severity":"high","title":"Booked during annual leave","message":"Mia Manager is booked Office 07:30–16:00 on Wednesday 9 December while on AM annual leave (07:30–11:45)."}]""",
    ).jsonArray

    /** `rosterPeople` over Mia's two logins: one person, `mia-2` folded into `mia`. */
    private val folded = json("""{"people":[{"id":"mia","email":"mia@example.test"},{"id":"ollie","email":"ollie@example.test"}],"userIdAliases":{"mia-2":"mia"}}""")
    private var rowsAsked: JsonObject? = null
    private val scopeAsked = ArrayList<JsonObject>()

    private fun engine(
        rows: JsonElement? = nodeRows,
        dismissed: Set<String> = emptySet(),
        roster: JsonElement? = folded,
        outOfScope: Set<String> = emptySet(),
        holiday: Boolean = true,
        scopeAnswers: Boolean = true,
        active: Boolean = true,
    ) = CannedEngine(buildMap {
        if (roster != null) put("rosterPeople") { _: JsonArray -> roster }
        if (holiday) put("labourHolidayInput") { args: JsonArray -> JsonObject(args[0].jsonObject + ("asInput" to JsonPrimitive(true))) }
        if (rows != null) put("leaveCoverageRowsForDays") { args: JsonArray -> rowsAsked = args[0].jsonObject; rows }
        if (scopeAnswers) put("isWarningRowInScope") { args: JsonArray ->
            val row = args[1].jsonObject
            scopeAsked += row
            JsonPrimitive(row.getValue("personIds").jsonArray.none { it.jsonPrimitive.content in outOfScope })
        }
        if (active) put("isWarningActive") { args: JsonArray ->
            JsonPrimitive(args[0].jsonObject.getValue("resolutionKey").jsonPrimitive.content !in dismissed)
        }
    })

    private val users = listOf(json("""{"id":"mia","email":"mia@example.test"}"""), json("""{"id":"mia-2","email":"Mia@example.test"}"""), json("""{"id":"ollie","email":"ollie@example.test"}"""))
    private val labour = listOf(json("""{"id":"b1","operativeId":"ollie","projectId":"job-1","dayKey":"2026-12-08","status":"Confirmed","timeSlot":"FULL DAY"}"""))
    private val manager = listOf(json("""{"id":"m1","userId":"mia","dayKey":"2026-12-09","locationType":"office","timeSlot":"FULL DAY"}"""))
    private val leave = listOf(json("""{"id":"h2","userId":"mia-2","startDayKey":"2026-12-09","endDayKey":"2026-12-09","timeSlot":"AM","approved":true}"""))

    private suspend fun rows(engine: CannedEngine) = LeaveWarningRows(engine, "Europe/London").rows(
        startDayKey = "2026-12-08",
        endDayKey = "2026-12-21",
        detection = json("""{"includeWeekendsForUnbookedLabour":false,"excludedUserIdsFromUnbookedWarnings":["gone"]}"""),
        daySettings = json("""{"payrollPolicy":{"standardDayStart":"07:30"},"payrollPolicyState":null}"""),
        users = users,
        operatives = emptyList(),
        jobs = listOf(json("""{"id":"job-1","jobNumber":"C1","siteName":"One","collection":"projects","client":{"name":"Acme"}}""")),
        labour = labour,
        managerBookings = manager,
        holidays = leave,
        scope = json("""{"kind":"all"}"""),
        bankHolidayDayKeys = listOf("2026-12-25"),
        decisions = json("""{}"""),
        jobIdOf = { booking, collection -> Maybe(if (collection == "bookings") booking["projectId"]?.jsonPrimitive?.content else null) },
    )

    @Test fun eachRowIsTheRulebooksWithItsTitleMessageDayAndPriority() = runTest {
        assertEquals(
            listOf(
                NoticeRow("leave-clash-2026-12-08-ollie-h1", NoticeRow.LEAVE, "2026-12-08", "Booked during annual leave",
                    "Ollie Op is booked C1 One 07:30–16:00 on Tuesday 8 December while on full-day annual leave.", severity = "high", rule = nodeRows[0].jsonObject),
                NoticeRow("leave-clash-2026-12-09-mia-h2", NoticeRow.LEAVE, "2026-12-09", "Booked during annual leave",
                    "Mia Manager is booked Office 07:30–16:00 on Wednesday 9 December while on AM annual leave (07:30–11:45).", severity = "high", rule = nodeRows[1].jsonObject),
            ),
            rows(engine()),
        )
    }

    /**
     * The 1.148.0 hand-off: `leavePeopleFrom` does not join two logins on one email, so the rule gets the folded roster
     * and its aliases. Without the fold node gives Mia's second login a false "Half-day unbooked" and no clash.
     */
    @Test fun theRuleGetsTheFoldedRosterItsAliasesAndEveryList() = runTest {
        rows(engine())
        val asked = rowsAsked!!
        assertEquals(folded.getValue("people"), asked["users"])
        assertEquals(folded.getValue("userIdAliases"), asked["userIdAliases"])
        assertEquals(JsonArray(labour), asked["bookings"])
        assertEquals(JsonArray(manager), asked["managerSiteBookings"])
        assertEquals(JsonArray(emptyList()), asked["operatives"])
        // The jobs as `{ id, jobNumber, siteName }`, the id as stored.
        assertEquals(Json.parseToJsonElement("""[{"id":"job-1","jobNumber":"C1","siteName":"One"}]"""), asked["projects"])
        // Each leave record as `labourHolidayInput` gave it.
        assertEquals(JsonArray(leave.map { JsonObject(it + ("asInput" to JsonPrimitive(true))) }), asked["leave"])
        assertEquals(JsonPrimitive(false), asked["includeWeekends"])
        assertEquals(Json.parseToJsonElement("""["gone"]"""), asked["excludedUserIds"])
        assertEquals(JsonPrimitive("2026-12-08"), asked["startDayKey"])
        assertEquals(JsonPrimitive("2026-12-21"), asked["endDayKey"])
        assertEquals(JsonPrimitive("Europe/London"), asked["timeZone"])
        assertEquals(Json.parseToJsonElement("""["2026-12-25"]"""), asked["bankHolidayDayKeys"])
    }

    /** iOS `leaveRows`: in scope by the person under any id, or by the job of a clashing booking. */
    @Test fun eachRowIsAskedAboutTheScopeWithItsPeopleAndJobs() = runTest {
        val listed = rows(engine(outOfScope = setOf("mia")))!!
        assertEquals(listOf("leave-clash-2026-12-08-ollie-h1"), listed.map { it.key })
        assertEquals(Json.parseToJsonElement("""{"jobIds":["job-1"],"personIds":["ollie","ollie"]}"""), scopeAsked[0])
        // A manager booking at the office is on no job.
        assertEquals(Json.parseToJsonElement("""{"jobIds":[],"personIds":["mia","mia"]}"""), scopeAsked[1])
    }

    @Test fun aDismissedRowIsLeftOutAsTheRulebookSays() = runTest {
        assertEquals(listOf("leave-clash-2026-12-09-mia-h2"), rows(engine(dismissed = setOf("leave-clash-2026-12-08-ollie-h1")))!!.map { it.key })
    }

    @Test fun anyRuleWithoutAnAnswerIsNoListNeverAnEmptyOne() = runTest {
        assertNull(rows(engine(roster = null)))
        assertNull(rows(engine(holiday = false)))
        assertNull(rows(engine(rows = null)))
        assertNull(rows(engine(scopeAnswers = false)))
        assertNull(rows(engine(active = false)))
        // A row without its title is not shown with Kotlin words.
        assertNull(rows(engine(rows = Json.parseToJsonElement("""[{"id":"leave-x","dayKey":"2026-12-08","message":"m"}]"""))))
    }
}
