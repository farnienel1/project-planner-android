package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.text
import java.io.File

/** The stand-ins of the JVM tests ([cannedMemberDetails]) answer every sample of the contract as the rulebook does. */
class MemberDetailsFakesTest {
    private val samples = Json.parseToJsonElement(File("../rulebook/src/androidTest/assets/CrossPlatformContract.json").readText()).jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }

    @Test fun theStandInsAnswerTheContractsSamples() {
        for (function in listOf("detailsKeptHere", "memberDetailsPath", "organizationDetailsPerson", "memberDetailText", "memberLeaveCarriesOver")) {
            val all = samples.filter { it.text("function") == function }
            assertTrue(function, all.isNotEmpty())
            for (sample in all) {
                val args = sample["args"] as? JsonArray ?: JsonArray(listOf(sample.getValue("input")))
                assertEquals("$function: ${sample.text("name")}", sample["expected"], cannedMemberDetails.getValue(function)(args))
            }
        }
    }
}
