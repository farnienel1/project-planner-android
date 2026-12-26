package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.io.File

/**
 * The stand-ins of the JVM tests ([cannedStatusHere]) answer every sample of the contract as the rulebook does, so a call that
 * gives a rule the wrong person fails here too and not only on the emulator.
 */
class StatusHereFakesTest {
    private fun samples(function: String) =
        Json.parseToJsonElement(File("../rulebook/src/androidTest/assets/CrossPlatformContract.json").readText()).jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.text("function") == function }

    @Test fun theStandInsAnswerTheContractsSamples() {
        for (function in listOf("isActiveHere", "isSuperAdminHere", "ownStaffRows", "staffRowsActiveWrites")) {
            val all = samples(function)
            assertTrue(function, all.size >= 7)
            for (sample in all) assertEquals("$function: ${sample.text("name")}", sample["expected"], cannedStatusHere.getValue(function)(JsonArray(listOf(sample.getValue("input")))))
        }
    }

    /** The person as the samples give them: of the open company, their own beside it. Also from the session's copy, which has both. */
    @Test fun thePersonIsGivenAsTheSamplesGiveThem() {
        val sample = samples("ownStaffRows").first().getValue("input").jsonObject.getValue("user").jsonObject
        val (id, data) = sample.text("id")!! to sample.getValue("data").jsonObject
        val account = JsonObject(data - "homeOrganizationId" + ("organizationId" to JsonPrimitive("A")))
        assertEquals(StoredDocument(id, data), asStaffOf("B", StoredDocument(id, account)))
        assertEquals(StoredDocument(id, data), asStaffOf("B", StoredDocument(id, data)))
        assertEquals(JsonNull, asStaffOf("B", StoredDocument(id, JsonObject(emptyMap()))).data["homeOrganizationId"])
    }
}
