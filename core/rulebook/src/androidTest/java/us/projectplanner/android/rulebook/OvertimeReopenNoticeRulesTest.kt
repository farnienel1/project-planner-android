package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The overtime reopen notice (`overtimeReopenedNotifications`, RULEBOOK §25, 1.146.0 P72), the account a notice goes to
 * (`notificationRecipientAccountId`, §13) and the name stored on a signature or report (`personSignatureName`, §8, P79)
 * answer from the real packed rulebook. Every CrossPlatformContract.json `ruleCalls` entry of the first and last goes
 * through its wrapper and reads back as the contract's answer.
 */
@RunWith(AndroidJUnit4::class)
class OvertimeReopenNoticeRulesTest {
    private val engine get() = TestEngine.engine

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun obj(json: String) = Json.parseToJsonElement(json).jsonObject
    private fun JsonObject.rows(name: String) = (this[name] as? JsonArray)?.map { it.jsonObject }
    private fun JsonObject.str(name: String) = getValue(name).jsonPrimitive.content

    private suspend fun ask(input: JsonObject, after: JsonObject? = input["after"]?.takeUnless { it is JsonNull }?.jsonObject, readable: Boolean = true) =
        engine.overtimeReopenedNotifications(
            organizationId = input.str("organizationId"),
            before = input.getValue("before").jsonObject,
            after = after,
            organization = input.getValue("organization").jsonObject,
            timeZone = input.str("timeZone"),
            roster = input.rows("roster")!!,
            operatives = input.rows("operatives")!!,
            // The app passes the users rows for the person's name; they are the roster.
            users = input.rows("roster")!!,
            actorUserId = input.str("actorUserId"),
            reviews = if (readable) input.rows("reviews") else null,
            requests = if (readable) input.rows("requests") else null,
            changeId = input["changeId"]?.jsonPrimitive?.content,
        )

    @Test fun everyContractReopenNoticeReadsThroughTheWrapper() = runTest {
        val entries = contract("overtimeReopenedNotifications")
        assertTrue("entries: ${entries.size}", entries.size >= 3)
        for (e in entries) {
            assertEquals(e["name"].toString(), e.getValue("expected"), ask(e.getValue("input").jsonObject)?.let { JsonArray(it) })
        }
    }

    /** A deleted booking, by an editor who may not read the person's overtime records: the person only. */
    @Test fun aDeleteWithoutTheRecordsTellsThePerson() = runTest {
        val input = contract("overtimeReopenedNotifications").first().getValue("input").jsonObject
        val rows = ask(input, after = null, readable = false)!!
        assertEquals(listOf("U-1"), rows.map { it.str("userId") })
        assertEquals("overtime_request_reviewed", rows.single().str("type"))
    }

    /** Each row is a whole `notificationCreateDocument` input once it has an id; a row already stored is refused. */
    @Test fun eachRowIsACreateDocumentInput() = runTest {
        for (row in ask(contract("overtimeReopenedNotifications").first().getValue("input").jsonObject)!!) {
            val id = engine.notificationDocumentId("overtimeReopened|q1|b9|${row.str("userId")}")!!
            val input = JsonObject(row + ("id" to JsonPrimitive(id)))
            val document = (engine.notificationCreateDocument(input, "missing") as CreateDocumentAnswer.Ok).document
            assertEquals(row["deepLinkUserId"], document.set["deepLinkUserId"])
            assertEquals(listOf("createdAt"), document.serverTimeFields)
            assertTrue(engine.notificationCreateDocument(input, "exists") is CreateDocumentAnswer.Refused)
        }
    }

    @Test fun aNoticeGoesToTheAccountWhicheverIdTheBookingHolds() = runTest {
        val roster = listOf(
            obj("""{"id":"U-1","email":"ann@site.test","isActive":true,"passwordSet":true,"formerUserIds":["old-ann"]}"""),
            obj("""{"id":"U-2","email":"bo@site.test","isActive":true,"passwordSet":true}"""),
        )
        val operatives = listOf(obj("""{"id":"op-ann","email":"Ann@site.test"}"""))
        for (id in listOf("U-1", "u-1", "old-ann", "op-ann")) assertEquals(id, Answered("U-1"), engine.notificationRecipientAccountId(id, roster, operatives))
        // Nobody's account is an answer, not a missing one.
        val nobody = engine.notificationRecipientAccountId("gone", roster, operatives)
        assertNotNull(nobody)
        assertEquals(null, nobody!!.value)
    }

    @Test fun everyContractSignatureNameReadsThroughTheWrapper() = runTest {
        val entries = contract("personSignatureName")
        assertTrue("entries: ${entries.size}", entries.size >= 2)
        for (e in entries) assertEquals(e["name"].toString(), e.str("expected"), engine.personSignatureName(e.getValue("input").jsonObject))
        // A person read by the users reader without a name, and one with neither a name nor an email.
        val nameless = engine.parseUserDocument("u1", obj("""{"email":"sam@site.test"}"""), null, "Europe/London")!!
        assertEquals("sam@site.test", engine.personSignatureName(nameless))
        assertEquals("", engine.personSignatureName(obj("""{"id":"u1"}""")))
    }
}
