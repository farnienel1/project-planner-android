package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Weekly report wrappers (WeeklyReportRules.kt, RULEBOOK §7 1.143.0) answer from the real packed rulebook: every
 * `ruleCalls` entry of CrossPlatformContract.json for them goes through the typed wrapper and must give the contract's
 * answer. `weeklyReportFeedWeeks` has no contract entry; its case is the answer node printed from the same packed
 * script (23 Dec 2026, mirror 1.143.0).
 */
@RunWith(AndroidJUnit4::class)
class WeeklyReportRulesTest {
    private val engine get() = TestEngine.engine

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.textOrNull(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    @Test fun theOrganizationIsTheContractsSettings() = runTest {
        val calls = ruleCalls("weeklyReportOrganization")
        assertTrue(calls.isNotEmpty())
        for (c in calls) {
            val args = c.getValue("args").jsonArray
            val answer = engine.weeklyReportOrganization(args[0].jsonObject, args[1].jsonPrimitive.long)
            assertEquals(c.text("name"), CanonicalJson.write(c["expected"]), CanonicalJson.write(answer))
        }
    }

    @Test fun theFiguresAreTheContractsFigures() = runTest {
        val calls = ruleCalls("weeklyReportFigures")
        assertTrue(calls.size >= 3)
        for (c in calls) {
            val answer = engine.weeklyReportFigures(c.getValue("input").jsonObject)
            assertEquals(c.text("name"), CanonicalJson.write(c["expected"]), CanonicalJson.write(answer))
        }
    }

    /**
     * Each field of each section against the contract's raw JSON, read here without [WeeklyReportSection.of], so a field
     * the wrapper misnames or drops (`note`, `tones`, `weights`, `totalRows`) fails (review of #354).
     */
    @Test fun theSectionsAreTheContractsSections() = runTest {
        val calls = ruleCalls("weeklyReportSections")
        assertTrue(calls.size >= 3)
        var notes = 0
        var tones = 0
        var weights = 0
        for (c in calls) {
            val name = c.text("name")
            val raw = c.getValue("expected").jsonArray.map { it.jsonObject }
            val sections = engine.weeklyReportSections(c.getValue("input").jsonObject)!!
            assertEquals(name, raw.size, sections.size)
            for ((want, got) in raw.zip(sections)) {
                val at = "$name / ${want.text("key")}"
                assertEquals(at, want.text("key"), got.key)
                assertEquals(at, want.text("title"), got.title)
                assertEquals(at, want.getValue("columns").jsonArray.map { it.jsonPrimitive.content }, got.columns)
                assertEquals(at, want.getValue("rows").jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }, got.rows)
                assertEquals(at, want.getValue("totalRows").jsonArray.map { it.jsonPrimitive.content.toInt() }.toSet(), got.totalRows)
                assertEquals(at, want.textOrNull("empty"), got.empty)
                assertEquals(at, want.textOrNull("note"), got.note)
                assertEquals(at, (want["tones"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList<String?>(), got.tones)
                assertEquals(at, (want["weights"] as? JsonArray)?.map { it.jsonPrimitive.content.toDouble() }, got.weights)
                if (want.containsKey("note")) notes++
                if (want.containsKey("tones")) tones++
                if (want.containsKey("weights")) weights++
            }
        }
        // The contract carries every optional field at least once, so none of the checks above is empty.
        assertTrue(notes > 0 && tones > 0 && weights > 0)
    }

    @Test fun theSectionsComeInTheRulebooksOrder() = runTest {
        val c = ruleCalls("weeklyReportSections").first { it.text("name") == "an admin, nothing signed" }
        val sections = engine.weeklyReportSections(c.getValue("input").jsonObject)!!
        assertEquals("warnings", sections.first().key)
        assertEquals("paySummary", sections.last().key)
        val project = sections.first { it.key == "project" }
        assertEquals(setOf(1), project.totalRows)
        assertEquals("No project bookings", project.empty)
    }

    @Test fun theWordsAreTheContractsWords() = runTest {
        for (c in ruleCalls("weeklyReportPeriodText")) {
            val input = c.getValue("input").jsonObject
            assertEquals(c.text("name"), c.text("expected"), engine.weeklyReportPeriodText(input.text("startDayKey"), input.text("endDayKey")))
        }
        val labels = ruleCalls("weeklyReportGeneratedLabel")
        assertTrue(labels.size >= 2)
        for (c in labels) {
            val input = c.getValue("input").jsonObject
            assertEquals(c.text("name"), c.text("expected"), engine.weeklyReportGeneratedLabel(input.getValue("atMs").jsonPrimitive.long, input.text("timeZone")))
        }
        for (c in ruleCalls("weeklyReportFileName")) {
            val input = c.getValue("input").jsonObject
            assertEquals(c.text("name"), c.text("expected"), engine.weeklyReportFileName(input.text("periodStartDayKey"), input.text("extension")))
        }
    }

    @Test fun theGenerateCheckIsTheContractsCheck() = runTest {
        val calls = ruleCalls("weeklyReportGenerateCheck")
        assertTrue(calls.size >= 8)
        for (c in calls) {
            val e = c.getValue("expected").jsonObject
            val want = WeeklyReportGenerateCheck(e.getValue("ready").jsonPrimitive.content.toBoolean(), e.textOrNull("reason"), e.textOrNull("message"))
            assertEquals(c.text("name"), want, engine.weeklyReportGenerateCheck(c.getValue("input").jsonObject))
        }
    }

    @Test fun theSignedWeekStaysAsTheContractSays() = runTest {
        val calls = ruleCalls("weeklyReportFeedKeepsSignedWeek")
        assertTrue(calls.size >= 4)
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.weeklyReportFeedKeepsSignedWeek(
                revision = input.getValue("revision").jsonPrimitive.content.toInt(),
                exported = input.getValue("exported").jsonPrimitive.content.toBoolean(),
                change = input["change"]?.takeUnless { it is JsonNull }?.jsonObject,
            )
            assertEquals(c.text("name"), c.getValue("expected").jsonPrimitive.content.toBoolean(), answer)
        }
    }

    // MARK: - Node, 23 Dec 2026, mirror 1.143.0

    private fun s(value: String) = JsonPrimitive(value)

    private fun week(userId: String, trade: String, vararg lines: Pair<String, Int>) = JsonObject(mapOf(
        "userId" to s(userId), "personName" to s(userId), "role" to s("Operative"), "trade" to s(trade),
        "weekStart" to s("2026-11-16T00:00:00Z"), "weekEnd" to s("2026-11-22T00:00:00Z"),
        "override" to JsonObject(mapOf(
            "lines" to JsonArray(lines.map { (id, amount) -> JsonObject(mapOf("bookingId" to s(id), "amount" to JsonPrimitive(amount))) }),
            "priceWork" to JsonArray(emptyList()),
            "expenses" to JsonArray(emptyList()),
        )),
    ))

    private fun user(id: String, email: String, signedUp: Boolean) = JsonObject(mapOf(
        "id" to s(id), "email" to s(email), "passwordSet" to JsonPrimitive(signedUp), "isActive" to JsonPrimitive(true),
    ))

    @Test fun oneEmailsWeeksAreOneWeekKeptByTheSignedUpAccount() = runTest {
        val users = listOf(user("u1", "ada@site.test", false), user("u2", "ADA@site.test", true))
        val merged = engine.weeklyReportFeedWeeks(
            listOf(week("u1", "Electrician", "op-b1" to 240), week("u2", "General", "op-b1" to 240, "op-b2" to 120)),
            users,
            "Europe/London",
        )
        assertEquals(
            CanonicalJson.write(JsonArray(listOf(week("u2", "General", "op-b1" to 240, "op-b2" to 120)))),
            CanonicalJson.write(merged?.let { JsonArray(it) }),
        )
        assertEquals(emptyList<JsonObject>(), engine.weeklyReportFeedWeeks(emptyList(), users, "Europe/London"))
    }
}
