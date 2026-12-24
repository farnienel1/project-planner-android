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
 * "Timesheet needs sign-off" once the person has signed ([TimesheetSubmittedNotifier]). The notice is the contract's own
 * `timesheetSubmittedNotice` answer ("named"); the real rules answer on the emulator (`TimesheetSignRulesTest`).
 */
class TimesheetSubmittedNotifierTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val person = json("""{"id":"U-1","firstName":"Sam","surname":"Lee"}""")
    private val session = Session("U-1", null, "org1", "Acme", "Europe/London", "operative", person, JsonObject(emptyMap()))
    private val signed = SubmittedTimesheet(person, "2026-11-16", 0, 1796061600000)
    private val notice = json(
        """{"id":"596DA478-03FE-48A4-AA13-6638D1ACC3A0","type":"timesheet_pending_manager_signoff","title":"Timesheet needs sign-off",
            "message":"Sam Lee submitted a timesheet that needs your signature.","userId":"M-9","deepLinkUserId":"U-1","deepLinkWeekStartMs":1794787200000}""",
    )
    private val roster = listOf(person, json("""{"id":"M-9"}"""))
    private val written = mutableListOf<Triple<String, String, JsonObject>>()
    private var asked: JsonObject? = null

    private fun TestScope.notifier(
        recipients: JsonElement? = JsonArray(listOf(JsonPrimitive("M-9"))), answer: JsonElement? = notice, people: List<JsonObject>? = roster,
    ) = TimesheetSubmittedNotifier(
        CannedEngine(buildMap {
            recipients?.let { put("timesheetSubmittedRecipients") { _: JsonArray -> it } }
            answer?.let { put("timesheetSubmittedNotice") { a: JsonArray -> asked = a[0].jsonObject; it } }
        }),
        rosters = { org -> people.takeIf { org == "org1" } },
        rows = { org, actor, inputs, _ -> inputs.forEach { written += Triple(org, actor, it) }; NoticeReport(written = inputs.size) },
        scope = backgroundScope,
    )

    @Test fun theLineManagerGetsTheRulesNotice() = runTest {
        notifier().submitted(session, signed)
        runCurrent()
        // The whole row: the security rules refuse one without the organisation or the signed-in account as its actor.
        val row = JsonObject(notice + mapOf("organizationId" to JsonPrimitive("org1"), "actorUserId" to JsonPrimitive("U-1")))
        assertEquals(listOf(Triple("org1", "U-1", row)), written)
        assertEquals(
            json("""{"subject":$person,"recipientId":"M-9","periodStartDayKey":"2026-11-16","timeZone":"Europe/London","revision":0,"signedAtMs":1796061600000}"""),
            asked,
        )
    }

    @Test fun nobodyIsToldWhenTheRuleNamesNobodyOrHasNoNotice() = runTest {
        assertEquals(NoticeReport(), notifier(recipients = JsonArray(emptyList())).send(session, signed))
        assertEquals(NoticeReport(), notifier(answer = JsonNull).send(session, signed))
        assertTrue(written.isEmpty())
    }

    @Test fun noAnswerOrNoPeopleWritesNothing() = runTest {
        assertEquals(NoticeReport(rulesUnavailable = true), notifier(recipients = null).send(session, signed))
        assertEquals(NoticeReport(rulesUnavailable = true), notifier(answer = null).send(session, signed))
        assertEquals(NoticeReport(notWritten = 1), notifier(people = null).send(session, signed))
        assertTrue(written.isEmpty())
    }
}
