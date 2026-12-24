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

/** The person is told a revision is ready to sign ([TimesheetRevisionNotifier]) with canned rulebook answers. */
class TimesheetRevisionNotifierTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val person = json("""{"id":"U-1","firstName":"Sam","surname":"Lee"}""")
    private val pat = json("""{"id":"M-9","firstName":"Pat","surname":"Lee"}""")
    private val session = Session("M-9", null, "org1", "Acme", "Europe/London", "manager", pat, JsonObject(emptyMap()))
    private val revision = RevisionToSign(person, "timesheet_U-1_1794787200_rev1", "2026-11-16")
    private val written = mutableListOf<Triple<String, String, JsonObject>>()
    private val asked = mutableMapOf<String, JsonArray>()

    private val rules = mapOf<String, JsonElement>(
        "timesheetRevisionNoticeKey" to JsonPrimitive("timesheetRevision|timesheet_U-1_1794787200_rev1"),
        "timesheetRevisionToSignRecipients" to JsonArray(listOf(JsonPrimitive("U-1"))),
        "TIMESHEET_REVISION_NOTICE_TYPE" to JsonPrimitive("timesheet_revision_to_sign"),
        "TIMESHEET_REVISION_NOTICE_TITLE" to JsonPrimitive("Timesheet revision"),
        "TIMESHEET_REVISION_NOTICE_MESSAGE" to JsonPrimitive("Your timesheet has a revision to sign"),
        "notificationDocumentId" to JsonPrimitive("596DA478-03FE-48A4-AA13-6638D1ACC3A0"),
        "organizationDayStartMs" to JsonPrimitive(1794787200000),
    )

    private fun TestScope.notifier(answers: Map<String, JsonElement> = rules, people: List<JsonObject>? = listOf(person, pat)) = TimesheetRevisionNotifier(
        CannedEngine(answers.mapValues { (name, answer) -> { a: JsonArray -> asked[name] = a; answer } }),
        rosters = { org -> people.takeIf { org == "org1" } },
        rows = { org, actor, inputs, _ -> inputs.forEach { written += Triple(org, actor, it) }; NoticeReport(written = inputs.size) },
        scope = backgroundScope,
    )

    @Test fun thePersonGetsTheRulesNoticeOnceForEachRevision() = runTest {
        notifier().toSign(session, revision)
        runCurrent()
        val row = json(
            """{"id":"596DA478-03FE-48A4-AA13-6638D1ACC3A0","type":"timesheet_revision_to_sign","title":"Timesheet revision",
                "message":"Your timesheet has a revision to sign","userId":"U-1","deepLinkUserId":"U-1","deepLinkWeekStartMs":1794787200000,
                "dayKey":"2026-11-16","organizationId":"org1","actorUserId":"M-9"}""",
        )
        assertEquals(listOf(Triple("org1", "M-9", row)), written)
        assertEquals(JsonArray(listOf(person, pat, JsonArray(listOf(person, pat)))), asked["timesheetRevisionToSignRecipients"])
        assertEquals(JsonPrimitive("timesheetRevision|timesheet_U-1_1794787200_rev1|U-1"), asked["notificationDocumentId"]!![0])
    }

    @Test fun nobodyIsToldWhenTheRuleNamesNobodyOrHasNoNotice() = runTest {
        assertEquals(NoticeReport(), notifier(rules + ("timesheetRevisionToSignRecipients" to JsonArray(emptyList()))).send(session, revision))
        assertEquals(NoticeReport(), notifier(rules + ("timesheetRevisionNoticeKey" to JsonNull)).send(session, revision))
        assertTrue(written.isEmpty())
    }

    @Test fun noAnswerOrNoPeopleWritesNothing() = runTest {
        for (rule in rules.keys) assertEquals(rule, NoticeReport(rulesUnavailable = true), notifier(rules - rule).send(session, revision))
        assertEquals(NoticeReport(notWritten = 1), notifier(people = null).send(session, revision))
        assertTrue(written.isEmpty())
    }
}
