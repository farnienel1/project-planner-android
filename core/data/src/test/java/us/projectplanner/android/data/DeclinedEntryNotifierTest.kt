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
 * Whoever signs hears that an entry like a declined one is there again ([DeclinedEntryNotifier], rulebook 1.190.0, points 14 and 15).
 * The real rule answers on the emulator (`TimesheetSmallFaultRulesTest`).
 */
class DeclinedEntryNotifierTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val person = json("""{"id":"U-1","firstName":"Sam","surname":"Lee"}""")
    private val roster = listOf(person, json("""{"id":"M-9"}"""))
    private val session = Session("U-1", null, "org1", "Acme", "Europe/London", "operative", person, JsonObject(emptyMap()))
    private val before = json("""{"revision":1,"expenseEntries":[]}""")
    private val after = json("""{"revision":1,"expenseEntries":[{"id":"E2"}]}""")
    private val change = ChangedTimesheetEntries("U-1", "2026-12-16", "GBP", before, after)
    private val notice = json("""{"id":"N-1","type":"t","title":"Declined entry added again","userId":"M-9"}""")
    private val written = mutableListOf<Triple<String, String, JsonObject>>()
    private var asked: JsonObject? = null

    private fun TestScope.notifier(answer: JsonElement? = JsonArray(listOf(notice)), name: Boolean = true, people: List<JsonObject>? = roster) = DeclinedEntryNotifier(
        CannedEngine(buildMap {
            if (name) put("personSignatureName") { _: JsonArray -> JsonPrimitive("Sam Lee") }
            answer?.let { put("timesheetDeclinedEntryNotices") { a: JsonArray -> asked = a[0].jsonObject; it } }
        }),
        rosters = { org -> people.takeIf { org == "org1" } },
        rows = { org, actor, inputs, _ -> inputs.forEach { written += Triple(org, actor, it) }; NoticeReport(written = inputs.size) },
        scope = backgroundScope,
    )

    @Test fun whoeverSignsGetsTheRulesNotice() = runTest {
        notifier().changed(session, change)
        runCurrent()
        // The whole row: the security rules refuse one without the organisation or the signed-in account as its actor.
        assertEquals(listOf(Triple("org1", "U-1", JsonObject(notice + mapOf("organizationId" to JsonPrimitive("org1"), "actorUserId" to JsonPrimitive("U-1"))))), written)
        assertEquals(
            json("""{"subject":{"id":"U-1","firstName":"Sam","surname":"Lee","displayName":"Sam Lee"},"before":$before,"after":$after,"periodStartDayKey":"2026-12-16",
                "timeZone":"Europe/London","revision":1,"currency":"GBP","roster":${JsonArray(roster)}}"""),
            asked,
        )
    }

    @Test fun nobodyIsToldWhenTheRuleHasNoNoticeOrNoAnswer() = runTest {
        assertEquals(NoticeReport(), notifier(answer = JsonArray(emptyList())).send(session, change))
        assertEquals(NoticeReport(rulesUnavailable = true), notifier(answer = null).send(session, change))
        assertEquals(NoticeReport(rulesUnavailable = true), notifier(name = false).send(session, change))
        assertEquals(NoticeReport(notWritten = 1), notifier(people = null).send(session, change))
        assertEquals(NoticeReport(notWritten = 1), notifier().send(session, change.copy(personId = "GONE")))
        assertTrue(written.isEmpty())
    }
}
