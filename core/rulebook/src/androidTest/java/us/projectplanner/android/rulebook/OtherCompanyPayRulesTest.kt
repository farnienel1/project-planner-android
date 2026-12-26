package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The wrappers of OtherCompanyPayRules.kt against the real rulebook: every sample of the contract, asked together and alone. */
@RunWith(AndroidJUnit4::class)
class OtherCompanyPayRulesTest {
    private val engine get() = TestEngine.engine

    private fun contract(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    @Test fun whoseThePayIsKeptHere() = runTest {
        for ((ask, samples) in contract("payKeptInCompanyProfile").groupBy { sample ->
            val input = sample.getValue("input").jsonObject
            input.getValue("organizationId").jsonPrimitive.content to (input["privatePay"]?.jsonPrimitive?.booleanOrNull == true)
        }) {
            val homes = samples.map { it.getValue("input").jsonObject["homeOrganizationId"] }
            val expected = samples.map { it.getValue("expected").jsonPrimitive.boolean }
            assertEquals(expected, engine.payKeptInCompanyProfiles(ask.first, homes, ask.second))
            assertEquals(expected, homes.map { engine.payKeptInCompanyProfile(ask.first, it, ask.second) })
        }
        assertEquals(emptyList<Boolean>(), engine.payKeptInCompanyProfiles("A", emptyList(), privatePay = false))
    }

    @Test fun whoseTypeNobodyChoseHere() = runTest {
        for ((organization, samples) in contract("employmentTypeNotChosen").groupBy { it.getValue("input").jsonObject.getValue("organizationId").jsonPrimitive.content }) {
            val people = samples.map { it.getValue("input").jsonObject.let { input -> input["homeOrganizationId"] to input["employmentType"]?.jsonPrimitive?.contentOrNull } }
            assertEquals(samples.map { it.getValue("expected").jsonPrimitive.boolean }, engine.employmentTypesNotChosen(organization, people))
        }
        assertEquals("Not set", engine.textConstant("EMPLOYMENT_TYPE_NOT_SET_LABEL"))
    }

    @Test fun theLinesAsTheyWereSigned() = runTest {
        for (sample in contract("timesheetLinesAsSigned")) {
            val input = sample.getValue("input").jsonObject
            assertEquals(
                sample.getValue("name").jsonPrimitive.content, sample.getValue("expected"),
                engine.timesheetLinesAsSigned(input.getValue("lines").jsonArray, input["sheet"] as? JsonObject, input["change"] as? JsonObject),
            )
        }
    }

    @Test fun theNoteBeforeAnybodySigns() = runTest {
        for (sample in contract("timesheetRateMissingNote")) {
            val expected = Answered(sample.getValue("expected").takeIf { it != JsonNull }?.jsonPrimitive?.content)
            assertEquals(sample.getValue("name").jsonPrimitive.content, expected, engine.timesheetRateMissingNote(sample.getValue("input").jsonArray))
        }
    }

    /** One of the contract's lines without a rate here, and the same day once it is paid as it was signed. */
    @Test fun aDayWithoutARateSaysSo() = runTest {
        val sample = contract("timesheetLinesAsSigned").first()
        val today = sample.getValue("input").jsonObject.getValue("lines").jsonArray.first().jsonObject
        val signed = (sample.getValue("expected") as JsonArray).first().jsonObject
        assertEquals(JsonPrimitive(true), today["rateMissing"])
        val texts = engine.timesheetHoursRateLines(listOf(today, signed), "GBP")!!
        assertEquals("1.00 day · Rate not set", texts[0])
        assertTrue(texts[1], "250" in texts[1] && "Rate not set" !in texts[1])
        assertEquals(emptyList<String>(), engine.timesheetHoursRateLines(emptyList(), "GBP"))
        assertEquals("This person's pay here could not be read. Check your connection and try again.", engine.textConstant("PAY_NOT_READ_MESSAGE"))
    }
}
