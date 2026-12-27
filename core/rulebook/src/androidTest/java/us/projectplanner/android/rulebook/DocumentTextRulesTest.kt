package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** DocumentTextRules.kt against the real packed rulebook: every sample the contract gives of its functions. */
@RunWith(AndroidJUnit4::class)
class DocumentTextRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it["function"]?.jsonPrimitive?.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    @Test fun theDayAndTimeAreTheContracts() = runTest {
        val rows = samples("savedReportTimeText").filter { "dayOnly" !in it.getValue("input").jsonObject }
        for ((zone, inZone) in rows.groupBy { it.getValue("input").jsonObject.getValue("timeZone").jsonPrimitive.content }) {
            val moments = inZone.map { (it.getValue("input").jsonObject["generatedAtMs"] as? JsonPrimitive)?.doubleOrNull }
            assertEquals(zone, inZone.map { it.getValue("expected").jsonPrimitive.contentOrNull }, engine.dayAndTimeTextEach(moments, zone))
        }
        assertEquals(emptyList<String>(), engine.dayAndTimeTextEach(emptyList(), "Europe/London"))
    }

    @Test fun aFileNameIsTheContracts() = runTest {
        for (sample in samples("fileNameSafeText")) {
            val value = sample.getValue("args").jsonArray.first() as? JsonPrimitive ?: continue
            if (value.isString) assertEquals(sample.toString(), sample.getValue("expected").jsonPrimitive.content, engine.fileNameSafeText(value.content))
        }
    }

    @Test fun aLongFileNameIsTheContracts() = runTest {
        for (sample in samples("fileNameWithin")) {
            val (name, max) = sample.getValue("args").jsonArray.map { it.jsonPrimitive }
            assertEquals(sample.toString(), sample.getValue("expected").jsonPrimitive.content, engine.fileNameWithin(name.content, max.int))
        }
    }
}
