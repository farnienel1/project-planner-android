package us.projectplanner.android.data

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * The person is told their timesheet was signed off ([TimesheetSignedNotifier]) with canned rulebook answers; the real rules
 * answer on the emulator (`TimesheetCounterSignRulesTest`, `ManagerTimesheetRulesEmulatorTest`).
 */
class TimesheetSignedNotifierTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val person = json("""{"id":"U-1","firstName":"Sam","surname":"Lee"}""")
    private val pat = json("""{"id":"M-9","firstName":"Pat","surname":"Lee"}""")
    private val session = Session("M-9", null, "org1", "Acme", "Europe/London", "manager", pat, JsonObject(emptyMap()))
    private val signed = SignedTimesheet(person, "2026-11-16", 1, 1796061600000, "Pat Lee", changedByReviewer = true, payChanged = false)
    private val written = mutableListOf<Triple<String, String, JsonObject>>()
    private val asked = mutableMapOf<String, JsonArray>()

    private val rules = mapOf<String, JsonElement>(
        "timesheetSignedRecipients" to JsonArray(listOf(JsonPrimitive("U-1"))),
        "TIMESHEET_SIGNED_NOTICE_TYPE" to JsonPrimitive("timesheet_signed_by_manager"),
        "timesheetSignedNoticeText" to json("""{"title":"Timesheet signed","message":"Pat Lee changed and signed your timesheet."}"""),
        "timesheetNotificationDedupeKey" to JsonPrimitive("key-1"),
        "notificationDocumentId" to JsonPrimitive("596DA478-03FE-48A4-AA13-6638D1ACC3A0"),
        "organizationDayStartMs" to JsonPrimitive(1794787200000),
    )

    private fun TestScope.notifier(answers: Map<String, JsonElement> = rules, people: List<JsonObject>? = listOf(person, pat)) = TimesheetSignedNotifier(
        CannedEngine(answers.mapValues { (name, answer) -> { a: JsonArray -> asked[name] = a; answer } }),
        rosters = { org -> people.takeIf { org == "org1" } },
        rows = { org, actor, inputs, _ -> inputs.forEach { written += Triple(org, actor, it) }; NoticeReport(written = inputs.size) },
        scope = backgroundScope,
    )

    @Test fun thePersonGetsTheRulesNotice() = runTest {
        notifier().signed(session, signed)
        runCurrent()
        val row = json(
            """{"id":"596DA478-03FE-48A4-AA13-6638D1ACC3A0","type":"timesheet_signed_by_manager","title":"Timesheet signed",
                "message":"Pat Lee changed and signed your timesheet.","userId":"U-1","deepLinkUserId":"U-1","deepLinkWeekStartMs":1794787200000,
                "organizationId":"org1","actorUserId":"M-9"}""",
        )
        assertEquals(listOf(Triple("org1", "M-9", row)), written)
        assertEquals(JsonArray(listOf(person, pat, JsonArray(listOf(person, pat)))), asked["timesheetSignedRecipients"])
        assertEquals(json("""{"signedByName":"Pat Lee","changedByReviewer":true,"payChanged":false}"""), asked["timesheetSignedNoticeText"]!![0])
        // One notice for each signature: its moment and the revision are in the key.
        assertEquals(
            json("""{"type":"timesheet_signed_by_manager","subjectId":"U-1","periodStartDayKey":"2026-11-16","timeZone":"Europe/London","revision":1,"signedAtMs":1796061600000}"""),
            asked["timesheetNotificationDedupeKey"]!![0],
        )
    }

    @Test fun nobodyIsToldWhenTheRuleNamesNobodyOrHasNoNotice() = runTest {
        assertEquals(NoticeReport(), notifier(rules + ("timesheetSignedRecipients" to JsonArray(emptyList()))).send(session, signed))
        assertEquals(NoticeReport(), notifier(rules + ("timesheetNotificationDedupeKey" to JsonNull)).send(session, signed))
        assertTrue(written.isEmpty())
    }

    @Test fun noAnswerOrNoPeopleWritesNothing() = runTest {
        for (rule in rules.keys) assertEquals(rule, NoticeReport(rulesUnavailable = true), notifier(rules - rule).send(session, signed))
        assertEquals(NoticeReport(notWritten = 1), notifier(people = null).send(session, signed))
        assertTrue(written.isEmpty())
    }
}
