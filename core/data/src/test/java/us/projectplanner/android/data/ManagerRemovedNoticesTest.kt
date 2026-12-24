package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * "Manager removed from jobs" to the admins (known issue #150 (4)): one row each, never to the person who did it, with
 * the rulebook's own words. The answers are the rulebook's for these people (checked against the packed script; the
 * words again in `UserEditRulesTest`, emulator).
 */
class ManagerRemovedNoticesTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = json("""{"id":"a1","firstName":"Ada","surname":"Admin","role":"admin","isActive":true}""")
    private val otherAdmin = json("""{"id":"a3","firstName":"Amy","surname":"Admin","role":"admin","isActive":true}""")
    private val max = json("""{"id":"max","firstName":"Max","surname":"Mode","email":"max@x.test","role":"manager"}""")
    private val session = Session(
        uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = "admin", user = admin, userDocument = admin,
    )

    private val answers = mapOf<String, (JsonArray) -> JsonElement>(
        "companyActivityRecipients" to { a ->
            assertEquals("the person who did it", json("""{"id":"a1"}"""), a[0])
            JsonArray((a[1] as JsonArray).map { (it as JsonObject).getValue("id") }.filter { it != JsonPrimitive("a1") })
        },
        "JOB_MANAGER_REMOVED_NOTICE_TYPE" to { JsonPrimitive("job_manager_removed") },
        "personSignatureName" to { a -> assertEquals(max, a[0]); JsonPrimitive("Max Mode") },
        "jobManagerRemovedNoticeText" to { a ->
            assertEquals(JsonArray(listOf(JsonPrimitive("Max Mode"), JsonPrimitive(2))), a)
            json("""{"title":"Manager removed from jobs","message":"Max Mode is no longer a manager and was removed from 2 jobs. Those jobs may have no manager now."}""")
        },
    )

    private suspend fun rows(answers: Map<String, (JsonArray) -> JsonElement> = this.answers, roster: List<JsonObject>? = listOf(admin, otherAdmin)): List<JsonObject> {
        val written = mutableListOf<JsonObject>()
        val notices = CompanyActivityNotices { rows, actor ->
            assertEquals("a1", actor)
            written += rows
            NoticeReport(written = rows.size)
        }
        ManagerRemovedNotices(CannedEngine(answers), { roster }, notices, newId = { "NEW" }).tell(session, max, 2)
        return written
    }

    @Test
    fun everyOtherAdminGetsOneRow() = runTest {
        assertEquals(
            listOf(json("""
                {"id":"NEW","organizationId":"org1","type":"job_manager_removed","title":"Manager removed from jobs",
                 "message":"Max Mode is no longer a manager and was removed from 2 jobs. Those jobs may have no manager now.",
                 "relatedId":"max","userId":"a3"}
            """)),
            rows(),
        )
    }

    @Test
    fun withNoRosterNoRecipientOrNoAnswerNothingIsWritten() = runTest {
        assertEquals(emptyList<JsonObject>(), rows(roster = null))
        assertEquals("the only admin did it", emptyList<JsonObject>(), rows(roster = listOf(admin)))
        for (missing in answers.keys) assertEquals(missing, emptyList<JsonObject>(), rows(answers - missing))
    }
}
