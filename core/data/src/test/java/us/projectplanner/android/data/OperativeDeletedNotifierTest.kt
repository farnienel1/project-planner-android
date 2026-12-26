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
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * The admins are told an operative was deleted ([OperativeDeletedNotifier], P481) with canned rulebook answers, in the shape of
 * the contract's `operativeDeletedNotice` samples; the real rule answers on the emulator (`UserDeleteRulesTest`).
 */
class OperativeDeletedNotifierTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val pat = json("""{"id":"M-9","firstName":"Pat","surname":"Lee"}""")
    private val roster = listOf(pat, json("""{"id":"A-1","firstName":"Ada"}"""), json("""{"id":"A-2","firstName":"Bo"}"""))
    private val session = Session("M-9", null, "org1", "Acme", "Europe/London", "manager", pat, JsonObject(emptyMap()))
    private val sam = json("""{"id":"O-1","firstName":"Sam","surname":"Jones","email":"sam@x.test","role":{"isOperativeMode":true}}""")
    private val notice = json(
        """{"type":"operative_deleted","title":"Operative deleted","message":"Sam Jones was deleted.","relatedId":"O-1",
            "rows":[{"userId":"A-1","id":null},{"userId":"A-2","id":null}]}""",
    )
    private val asked = mutableListOf<JsonObject>()
    private val written = mutableListOf<Pair<String, JsonObject>>()
    private var ids = 0

    private fun TestScope.notifier(answer: JsonElement? = notice, people: List<JsonObject>? = roster, fails: Boolean = false) = OperativeDeletedNotifier(
        CannedEngine(if (answer == null) emptyMap() else mapOf("operativeDeletedNotice" to { a: JsonArray -> asked += a[0].jsonObject; answer })),
        rosters = { org -> people.takeIf { org == "org1" } },
        notices = { rows, actor -> if (fails) error("no connection") else rows.forEach { written += actor to it }; NoticeReport(written = rows.size) },
        scope = backgroundScope,
        newId = { "NEW-${++ids}" },
    )

    @Test fun theAdministratorsAreToldOnce() = runTest {
        notifier().deleted(session, sam)
        runCurrent()
        fun row(id: String, to: String) = json(
            """{"id":"$id","organizationId":"org1","type":"operative_deleted","title":"Operative deleted","message":"Sam Jones was deleted.","relatedId":"O-1","userId":"$to"}""",
        )
        assertEquals(listOf("M-9" to row("NEW-1", "A-1"), "M-9" to row("NEW-2", "A-2")), written)
        // The person as they were, and the one who deleted them.
        assertEquals(JsonObject(mapOf("person" to sam, "actor" to pat, "roster" to JsonArray(roster))), asked.single())
    }

    /** 1.188.0, point 81: somebody deleted, added again and deleted again is told of twice, never as a row that is there already. */
    @Test fun aSecondDeletionIsANewNotice() = runTest {
        repeat(2) { notifier().send(session, sam) }
        assertEquals(listOf("A-1", "A-2", "A-1", "A-2"), written.map { it.second["userId"]!!.jsonPrimitive.content })
        assertEquals("a new id each", 4, written.map { it.second["id"] }.distinct().size)
    }

    @Test fun nobodyIsToldAboutAManager() = runTest {
        assertEquals("the rule's own null", NoticeReport(), notifier(JsonNull).send(session, sam))
        assertEquals("no other admin", NoticeReport(), notifier(JsonObject(notice + ("rows" to JsonArray(emptyList())))).send(session, sam))
        assertTrue(written.isEmpty())
    }

    @Test fun noAnswerNoPeopleOrAFailedWriteIsLeftThere() = runTest {
        assertEquals(NoticeReport(rulesUnavailable = true), notifier(answer = null).send(session, sam))
        assertEquals(NoticeReport(notWritten = 1), notifier(people = null).send(session, sam))
        // Thrown by the writer: nothing comes out of it.
        notifier(fails = true).deleted(session, sam)
        runCurrent()
        assertTrue(written.isEmpty())
    }
}
