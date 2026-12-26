package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The wrappers of rulebook 1.190.0 for stored dates, an operative's jobs and the Health & Safety words, from the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class JobsAndStoredDatesRulesTest {
    private val engine get() = TestEngine.engine

    /** Each contract sample of [function]: its name, its arguments and what it expects. */
    private fun samples(function: String, atLeast: Int): List<Triple<String, List<JsonElement>, JsonElement>> {
        val rows = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
        assertTrue("$function samples: ${rows.size}", rows.size >= atLeast)
        return rows.map { Triple(it.getValue("name").jsonPrimitive.content, (it["args"] as? JsonArray) ?: listOf(it.getValue("input")), it.getValue("expected")) }
    }

    @Test fun aRecordWithADateNoCalendarHasIsNotAFigure() = runTest {
        val samples = samples("recordDatesOffCalendar", 20)
        for ((name, args, expected) in samples) {
            val record = listOf(StoredDocument("r1", args[1].jsonObject))
            assertEquals(name, expected.jsonPrimitive.boolean, engine.recordDatesOffCalendar(args[0].jsonPrimitive.content, record))
        }
        // One list at once, each document's own answer in order, and the same from what is kept.
        val leave = samples.filter { it.second[0].jsonPrimitive.content == "holidayBookings" }
        val records = leave.mapIndexed { i, (_, args, _) -> StoredDocument("r$i", args[1].jsonObject) }
        val kept = KeptReads()
        repeat(2) { assertEquals(leave.map { it.third.jsonPrimitive.boolean }, engine.recordDatesOffCalendarEach("holidayBookings", records, kept)) }
        assertEquals("a list no figure is worked out from", false, engine.recordDatesOffCalendar("projects", listOf(StoredDocument("r1", objOf("""{"startDate":1796601600000000000}""")))))
    }

    @Test fun aChangeOfEmploymentTypeWithNoDayIsPayNotKnown() = runTest {
        val samples = samples("employmentTypeChangeUnread", 3)
        assertEquals(samples.map { it.third.jsonPrimitive.boolean }, engine.employmentTypeChangeUnread(samples.map { it.second[0].jsonObject }))
        assertEquals(listOf(false), engine.employmentTypeChangeUnread(listOf(null)))
    }

    @Test fun theJobsAnOperativeLoads() = runTest {
        for ((name, args, expected) in samples("jobReadIds", 4)) {
            val viewer = args[0] as? JsonObject ?: continue // Nobody signed in: this app never asks.
            assertEquals(name, expected.jsonArray.map { it.jsonPrimitive.content }, engine.jobReadIds(viewer, args[1].jsonObject))
        }
    }

    @Test fun theWordsOfTheHealthAndSafetyLists() = runTest {
        val samples = samples("healthSafetyCategoryText", 4)
        assertEquals(samples.map { it.third.jsonPrimitive.content }, engine.healthSafetyCategoryTexts(samples.map { it.second[0].jsonPrimitive.content }))
        assertEquals("Issuable to client", engine.healthSafetyIssuableText())
        val uploads = arrOf("""[{"id":"up-1","title":"Hot works","category":"General","source":"uploaded","status":"draft","purpose":"Why"}]""")
        val list = answered(engine.toolboxTalkPicker(JsonArray(emptyList()), uploads, search = "Hot works", trade = null))
        assertEquals("a row's own words come with the list", list.groups.flatMap { it.talks }.map { it.id }.toSet(), list.facts.keys)
        val own = list.facts.getValue("up-1")
        assertEquals(ToolboxTalkRowFacts("Why", own.tradeText, "Draft", approved = false, uploaded = true), own)
        assertTrue(own.tradeText, own.tradeText.isNotEmpty())
    }
}
