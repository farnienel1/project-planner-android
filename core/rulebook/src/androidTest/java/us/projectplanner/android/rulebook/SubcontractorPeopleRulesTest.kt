package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The people on a subcontractor booking (SubcontractorPeopleRules.kt) answer from the real packed rulebook (§1, §37,
 * 1.144.0 P75 and P218). Every `subcontractorBookingPeopleWriteFields` and `resolveSubcontractorBookingPeople` entry of
 * CrossPlatformContract.json's `ruleCalls` goes through its wrapper and reads back as the contract's answer.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorPeopleRulesTest {
    private val engine get() = TestEngine.engine

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    @Test fun everyContractPeopleWriteReadsThroughTheWrapper() = runTest {
        val entries = contract("subcontractorBookingPeopleWriteFields")
        assertTrue("entries: ${entries.size}", entries.size >= 3)
        for (e in entries) {
            val args = e.getValue("args").jsonArray
            val stored = args.getOrNull(2) as? JsonObject
            fun words(name: String) = stored?.let { s -> s.getValue(name).jsonArray.map { it.jsonPrimitive.content } }
            val got = engine.subcontractorBookingPeopleWriteFields(
                args[0].jsonArray.map { it.jsonPrimitive.content },
                args[1].takeUnless { it is JsonNull }?.jsonObject,
                words("bookedContactIds"),
                words("bookedOperativeNames"),
            )
            assertEquals(e["name"].toString(), e.getValue("expected"), got)
        }
    }

    @Test fun everyContractBookingsPeopleReadThroughTheWrapper() = runTest {
        val entries = contract("resolveSubcontractorBookingPeople")
        assertTrue("entries: ${entries.size}", entries.size >= 3)
        for (e in entries) {
            val args = e.getValue("args").jsonArray
            val got = engine.resolveSubcontractorBookingPeople(args[0].jsonObject, args[1].takeUnless { it is JsonNull }?.jsonObject)
            assertEquals(e["name"].toString(), e.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, got)
        }
    }

    /** The two go together: the reader's firm in, the edit builder's partial update out, and who then shows. */
    @Test fun theReadersFirmTheUpdateAndTheNamesShownAgree() = runTest {
        val firm = engine.parseSubcontractors(listOf(StoredDocument("F1", Json.parseToJsonElement(
            """{"name":"Acme Sparks","subcontractorType":"Electrical","contacts":[{"id":"C1","name":"Sam Steele"},{"id":"c2","name":"Ann Steele"}]}""",
        ).jsonObject)))!!.single()
        val stored = Json.parseToJsonElement("""{"subcontractorId":"F1","timeSlot":"FULL DAY","bookedContactIds":["c1"],"bookedOperativeNames":["Sam Steele"]}""").jsonObject
        val people = engine.subcontractorBookingPeopleWriteFields(listOf("c1", "c2"), firm)!!
        val update = engine.subcontractorBookingWriteFields(stored, people)!!
        assertEquals(people, update.getValue("set"))
        assertEquals(listOf("Sam Steele", "Ann Steele"), engine.resolveSubcontractorBookingPeople(people, firm))
        assertEquals(listOf("Sam Steele"), engine.resolveSubcontractorBookingPeople(stored, firm))
        // Nobody ticked: both lists emptied, firm-wide.
        val nobody = engine.subcontractorBookingWriteFields(stored, engine.subcontractorBookingPeopleWriteFields(emptyList(), firm)!!)!!
        assertEquals(Json.parseToJsonElement("""{"bookedContactIds":[],"bookedOperativeNames":[]}"""), nobody.getValue("set"))
    }
}
