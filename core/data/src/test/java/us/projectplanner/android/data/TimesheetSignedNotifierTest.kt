package us.projectplanner.android.data

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * The person and their other line managers are told a timesheet was signed off ([TimesheetSignedNotifier]) with canned rulebook answers; the real rules
 * answer on the emulator (`TimesheetCounterSignRulesTest`, `ManagerTimesheetRulesEmulatorTest`).
 */
class TimesheetSignedNotifierTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val person = json("""{"id":"U-1","firstName":"Sam","surname":"Lee"}""")
    private val pat = json("""{"id":"M-9","firstName":"Pat","surname":"Lee"}""")
    private val session = Session("M-9", null, "org1", "Acme", "Europe/London", "manager", pat, JsonObject(emptyMap()))
    private val signed = SignedTimesheet(person, "2026-11-16", "2026-11-30", 1, 1796061600000, "Pat Lee", changedByReviewer = true, payChanged = false)
    private val written = mutableListOf<Triple<String, String, JsonObject>>()
    private val asked = mutableMapOf<String, JsonArray>()

    private fun row(id: String, type: String, userId: String) = json(
        """{"id":"$id","type":"$type","title":"Timesheet signed","message":"Pat Lee changed and signed your timesheet.","userId":"$userId",
            "deepLinkUserId":"U-1","deepLinkWeekStartMs":1794787200000}""",
    )
    private val own = row("596DA478-03FE-48A4-AA13-6638D1ACC3A0", "timesheet_signed_by_manager", "U-1")
    private val peer = row("7A0D1C52-5A52-4B7E-8E44-0F3D5E3B7B11", "line_manager_peer_update", "M-2")

    private val rules = mapOf<String, JsonElement>(
        "timesheetSignedNotices" to JsonArray(listOf(own, peer)),
    )

    /** [row] as it is written: with where and by whom. */
    private fun stored(row: JsonObject) = Triple("org1", "M-9", JsonObject(row + mapOf("organizationId" to JsonPrimitive("org1"), "actorUserId" to JsonPrimitive("M-9"))))

    private fun TestScope.notifier(answers: Map<String, JsonElement> = rules, people: List<JsonObject>? = listOf(person, pat)) = TimesheetSignedNotifier(
        CannedEngine(answers.mapValues { (name, answer) -> { a: JsonArray -> asked[name] = a; answer } }),
        rosters = { org -> people.takeIf { org == "org1" } },
        rows = { org, actor, inputs, _ -> inputs.forEach { written += Triple(org, actor, it) }; NoticeReport(written = inputs.size) },
        scope = backgroundScope,
    )

    /** The rule's own rows, whole, with where and by whom they are written. */
    @Test fun everybodyGetsTheRulesNotice() = runTest {
        notifier().signed(session, signed)
        runCurrent()
        assertEquals(listOf(stored(own), stored(peer)), written)
        // One notice for each signature: its moment and the revision are in what the rule is given.
        assertEquals(
            JsonObject(json(
                """{"signedByName":"Pat Lee","periodStartDayKey":"2026-11-16","periodEndDayKey":"2026-11-30","timeZone":"Europe/London","revision":1,
                    "signedAtMs":1796061600000,"changedByReviewer":true,"payChanged":false}""",
            ) + mapOf("subject" to person, "signer" to pat, "roster" to JsonArray(listOf(person, pat)))),
            asked["timesheetSignedNotices"]!![0],
        )
    }

    /** Known issue #152 (4), P671: each other line manager is told once, and the row names the sheet that was signed, not their own. */
    @Test fun theOtherLineManagersAreToldOnceAndTheRowNamesTheSheet() = runTest {
        assertEquals(NoticeReport(written = 2), notifier().send(session, signed))
        assertEquals(listOf("U-1" to "U-1", "M-2" to "U-1"), written.map { (_, _, row) -> listOf("userId", "deepLinkUserId").map { (row[it] as JsonPrimitive).content }.let { it[0] to it[1] } })
        assertEquals(2, written.map { it.third["id"] }.toSet().size)
    }

    @Test fun onlyWhomTheRuleNamesIsTold() = runTest {
        assertEquals("they signed it themself: only the others", NoticeReport(written = 1), notifier(rules + ("timesheetSignedNotices" to JsonArray(listOf(peer)))).send(session, signed))
        assertEquals(listOf(stored(peer)), written)
        written.clear()
        assertEquals("no day", NoticeReport(), notifier(rules + ("timesheetSignedNotices" to JsonArray(emptyList()))).send(session, signed))
        assertTrue(written.isEmpty())
    }

    @Test fun noAnswerOrNoPeopleWritesNothing() = runTest {
        for (rule in rules.keys) assertEquals(rule, NoticeReport(rulesUnavailable = true), notifier(rules - rule).send(session, signed))
        assertEquals(NoticeReport(notWritten = 1), notifier(people = null).send(session, signed))
        assertTrue(written.isEmpty())
    }
}
