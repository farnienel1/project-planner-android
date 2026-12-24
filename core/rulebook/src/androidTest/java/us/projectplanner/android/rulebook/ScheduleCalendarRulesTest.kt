package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * My Schedule's "Add this week to Calendar" wrappers (ScheduleCalendarRules.kt, rulebook 1.153.0, P430) answer from the
 * real packed rulebook exactly as the contract's own samples, night bookings and both clock changes included.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleCalendarRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content
    private fun JsonObject.input() = getValue("input").jsonObject
    private fun JsonObject.text(key: String) = get(key)?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull

    @Test fun everyWeekSampleAnswersAsTheContract() = runTest {
        samples("scheduleCalendarEvents").forEach { sample ->
            val expected = sample.getValue("expected").jsonObject
            val week = engine.scheduleCalendarEvents(sample.input())
            assertEquals(sample.name(), expected.getValue("events").jsonArray.map { it.jsonObject }, week?.events)
            assertEquals(sample.name(), expected.getValue("leftOutMessage").jsonPrimitive.content, week?.leftOutMessage)
        }
    }

    @Test fun everyFileSampleAnswersAsTheContract() = runTest {
        samples("scheduleCalendarIcs").forEach { sample ->
            val input = sample.input()
            val events = input.getValue("events").jsonArray.map { it.jsonObject }
            // The contract's null name is the plain "My Schedule", which the wrapper takes as an empty one.
            val text = engine.scheduleCalendarIcs(events, input.text("calendarName").orEmpty(), input.text("stampIso").orEmpty())
            assertEquals(sample.name(), sample.getValue("expected").jsonPrimitive.content, text)
        }
    }

    @Test fun theNameAndTheFileNameAnswerAsTheContract() = runTest {
        samples("scheduleCalendarName").forEach { sample ->
            val name = sample.getValue("args").jsonArray[0].takeUnless { it is JsonNull }?.jsonPrimitive?.content
            assertEquals(sample.name(), sample.getValue("expected").jsonPrimitive.content, engine.scheduleCalendarName(name))
        }
        samples("scheduleCalendarFileName").forEach { sample ->
            val day = sample.getValue("args").jsonArray[0].jsonPrimitive.content
            assertEquals(sample.name(), sample.getValue("expected").jsonPrimitive.content, engine.scheduleCalendarFileName(day))
        }
    }

    @Test fun theWordsAreTheIPhones() = runTest {
        assertEquals(ScheduleCalendarCopy("Add this week to Calendar", "No bookings this week to add."), engine.scheduleCalendarCopy())
    }
}
