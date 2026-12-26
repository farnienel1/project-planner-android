package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The deadline write wrappers (DeadlineWriteRules.kt, P241 / P242) and `deadlineList` (DeadlineListRules.kt) answer from
 * the real packed rulebook exactly as the contract's own samples.
 */
@RunWith(AndroidJUnit4::class)
class DeadlineWriteRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content
    private fun JsonObject.input() = getValue("input").jsonObject
    private fun JsonObject.rowArgs() = getValue("args").jsonArray
    private fun JsonElement?.textOrNull() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun by(row: JsonElement?): DeadlineChangeBy = (row as JsonObject).let { by ->
        DeadlineChangeBy(by["author"].textOrNull()!!, by.getValue("atMs").jsonPrimitive.double.toLong(), by["newIds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty())
    }

    /** The contract's `{ ok, item, message }` as this app reads it. */
    private fun change(expected: JsonElement?): DeadlineChange = (expected as JsonObject).let { row ->
        if (row["ok"]?.jsonPrimitive?.booleanOrNull == true) DeadlineChange.Changed(row.getValue("item").jsonObject)
        else DeadlineChange.Refused(row["message"].textOrNull()!!)
    }

    @Test fun theFormSavesAsTheContract() = runTest {
        // The app never asks for the two exceptions (a due day before the start day; the audit line on a new deadline).
        val asked = samples("deadlineFormSave").filter { it.input().keys.none { key -> key == "allowDueBeforeStart" || key == "siteAuditLineOnCreate" } }
        assertTrue(asked.size >= 5)
        assertTrue(
            "1.187.0: a stored one with no due date stays without",
            asked.any { it.input()["existing"] is JsonObject && it.input().getValue("form").jsonObject["dueDayKey"].textOrNull().isNullOrEmpty() && it.getValue("expected").jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true },
        )
        asked.forEach { sample ->
            val i = sample.input()
            assertEquals(
                sample.name(), change(sample["expected"]),
                engine.deadlineFormSave(i["existing"] as? JsonObject, i.getValue("form").jsonObject, i.getValue("context").jsonObject, by(i["by"]), i.getValue("timeZone").jsonPrimitive.content),
            )
        }
    }

    @Test fun theFormOpensAsTheContract() = runTest {
        samples("deadlineFormValues").forEach { sample ->
            val a = sample.rowArgs()
            val options = a[1].jsonObject
            assertEquals(sample.name(), sample["expected"], engine.deadlineFormValues(a[0] as? JsonObject, options.getValue("nowMs").jsonPrimitive.double.toLong(), options.getValue("timeZone").jsonPrimitive.content))
        }
    }

    /** What was typed over somebody else's newer copy, a deadline deleted meanwhile included. */
    @Test fun theOpenFormOverANewerCopyAnswersAsTheContract() = runTest {
        val samples = samples("deadlineFormOverNewer")
        assertTrue("one was deleted", samples.any { it.input()["newer"] == JsonNull })
        // 1.179.0 (P793): a file somebody else attached is named, and one this form stored itself is not.
        val stored = samples.filter { it.input()["pickedFileURL"].textOrNull() != null }.map { s -> s.getValue("expected").jsonObject.getValue("both").jsonArray.any { it.jsonPrimitive.content == "file" } }
        assertEquals("a file named, and not", setOf(true, false), stored.toSet())
        samples.forEach { sample ->
            val i = sample.input()
            val expected = sample.getValue("expected").jsonObject
            assertEquals(
                sample.name(),
                DeadlineFormOver(expected.getValue("form").jsonObject, expected.getValue("both").jsonArray.map { it.jsonPrimitive.content }, expected["message"].textOrNull()!!),
                engine.deadlineFormOverNewer(
                    i["opened"] as? JsonObject, i.getValue("typed").jsonObject, i["newer"] as? JsonObject, i.getValue("timeZone").jsonPrimitive.content,
                    pickedFileName = i["pickedFileName"].textOrNull(), pickedFileURL = i["pickedFileURL"].textOrNull(),
                ),
            )
        }
    }

    @Test fun aNewDayAnswersAsTheContract() = runTest {
        samples("deadlineRescheduled").forEach { sample ->
            val a = sample.rowArgs()
            val to = a[1].jsonObject
            assertEquals(
                sample.name(), change(sample["expected"]),
                engine.deadlineRescheduled(a[0].jsonObject, to["dueDayKey"].textOrNull(), to["reason"].textOrNull(), to["note"].textOrNull(), by(a[2]), a[3].jsonPrimitive.content),
            )
        }
    }

    @Test fun progressCompleteAndReopenAnswerAsTheContract() = runTest {
        samples("deadlineProgressed").forEach { s -> assertEquals(s.name(), s["expected"], engine.deadlineProgressed(s.rowArgs()[0].jsonObject, s.rowArgs()[1].jsonPrimitive.int, by(s.rowArgs()[2]))) }
        samples("deadlineCompleted").forEach { s -> assertEquals(s.name(), s["expected"], engine.deadlineCompleted(s.rowArgs()[0].jsonObject, by(s.rowArgs()[1]))) }
        samples("deadlineReopened").filter { it.rowArgs().size == 2 }.also { assertTrue(it.isNotEmpty()) }
            .forEach { s -> assertEquals(s.name(), s["expected"], engine.deadlineReopened(s.rowArgs()[0].jsonObject, by(s.rowArgs()[1]))) }
    }

    @Test fun everySavePlanSampleAnswersAsTheContract() = runTest {
        // The app never queues a save, so it never asks for `addOnly`.
        val asked = samples("deadlineListSavePlan").filter { "addOnly" !in it.input() }
        assertTrue(asked.size >= 8)
        asked.forEach { sample ->
            val i = sample.input()
            fun rows(name: String) = (i[name] as? JsonArray) ?: JsonArray(emptyList())
            assertEquals(
                sample.name(), sample["expected"],
                engine.deadlineListSavePlan(
                    i.getValue("projectId").jsonPrimitive.content, rows("stored"), rows("base").map { it.jsonObject }, rows("next").map { it.jsonObject },
                    i["loaded"]?.jsonArray,
                ),
            )
        }
    }

    @Test fun theNoticesAnswerAsTheContract() = runTest {
        samples("deadlineAssignedNotices").forEach { sample ->
            val i = sample.input()
            assertEquals(
                sample.name(), sample["expected"],
                engine.deadlineAssignedNotices(
                    i.getValue("deadline").jsonObject, i["previousAssigneeIds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                    i.getValue("projectName").jsonPrimitive.content, i.getValue("createdBy").jsonPrimitive.content,
                    i.getValue("actor").jsonObject, i.getValue("roster").jsonArray.map { it.jsonObject },
                )?.let(::JsonArray),
            )
        }
    }

    @Test fun theReasonsAndTheirErrorAnswer() = runTest {
        val reasons = engine.deadlineRescheduleReasons()!!
        assertTrue("Weather" in reasons && "Other" in reasons)
        assertEquals(Maybe(null), engine.deadlineRescheduleReasonError("Weather", null))
        assertEquals(Maybe("Choose a reason for the new date."), engine.deadlineRescheduleReasonError(null, null))
        assertEquals(Maybe("Add a note to say why."), engine.deadlineRescheduleReasonError("Other", " "))
        assertEquals("Reopen", engine.deadlineReopenLabel())
    }

    /** Rows are read one by one in stored order; a row with no id is no deadline, and a missing due date stays missing. */
    @Test fun storedRowsAreReadInStoredOrder() = runTest {
        val raws = listOf(
            JsonObject(mapOf("id" to JsonPrimitive("B"), "title" to JsonPrimitive("Later"), "due" to JsonPrimitive(1797552000000.0))),
            JsonObject(mapOf("title" to JsonPrimitive("No id"))),
            JsonObject(mapOf("id" to JsonPrimitive("A"), "title" to JsonPrimitive("Undated"))),
        )
        val read = engine.parseDeadlineItems(raws, "JOB-1", "Europe/London")!!
        assertEquals(listOf("B", "A"), read.map { it.item.getValue("id").jsonPrimitive.content })
        assertEquals(listOf(raws[0], raws[2]), read.map { it.raw })
        assertEquals("2026-12-18", read[0].item.getValue("dueDayKey").jsonPrimitive.content)
        assertEquals(JsonNull, read[1].item["dueMs"])
        assertEquals(JsonNull, read[1].item["dueDayKey"])
        assertEquals(emptyList<DeadlineCopy>(), engine.parseDeadlineItems(emptyList(), "JOB-1", "Europe/London"))
    }

    // MARK: - The list

    @Test fun everyListSampleAnswersAsTheContract() = runTest {
        val lists = samples("deadlineList")
        assertTrue("1.187.0: the chosen trade as it is spelled in the choices", lists.any { it.getValue("expected").jsonObject["tradeValue"].textOrNull() == "Electrical" })
        lists.forEach { sample ->
            val i = sample.input()
            assertEquals(
                sample.name(), sample["expected"],
                engine.deadlineList(
                    // A row that could not be read is null in one sample; the app never lists one.
                    items = i.getValue("items").jsonArray.mapNotNull { it as? JsonObject },
                    choices = DeadlineListChoices(
                        tab = i["tab"].textOrNull(), search = i["search"].textOrNull().orEmpty(), trade = i["trade"].textOrNull(), location = i["location"].textOrNull(),
                        responsible = i["responsible"].textOrNull(), criticalOnly = (i["criticalOnly"] as? JsonPrimitive)?.booleanOrNull == true,
                        grouping = i["grouping"].textOrNull(), sort = i["sort"].textOrNull(),
                    ),
                    canManage = (i["canManage"] as? JsonPrimitive)?.booleanOrNull == true,
                    contextKind = i["contextKind"].textOrNull().orEmpty(),
                    roster = (i["roster"] as? JsonArray)?.map { it.jsonObject }.orEmpty(),
                    nowMs = i.getValue("nowMs").jsonPrimitive.double.toLong(),
                    timeZone = i["timeZone"].textOrNull().orEmpty(),
                ),
            )
        }
    }

    /**
     * 1.164.0 (owner, 24 Dec): a deadline stored with no due date has none: "No due date", last under Later, not on the
     * timeline. Two due the same day go A to Z, whatever hour or order they are stored with, and a job with no deadlines
     * says so with a filter on.
     */
    @Test fun aDeadlineWithNoDueDateReadsAsHavingNone() = runTest {
        fun row(id: String, title: String, due: Long?) = JsonObject(listOfNotNull("id" to JsonPrimitive(id), "title" to JsonPrimitive(title), due?.let { "due" to JsonPrimitive(it) }).toMap())
        val read = engine.parseDeadlineItems(listOf(row("U", "Undated", null), row("B", "Second", 1799366400000), row("A", "First", 1799420400000)), "job-1", "Europe/London")!!
        assertEquals(listOf(JsonNull, JsonNull), listOf("dueMs", "dueDayKey").map { read[0].item[it] ?: JsonNull })
        val choices = engine.deadlineListWords()!!.noFilters.copy(tab = "all", grouping = "date", sort = "due")
        suspend fun list(items: List<JsonObject>, choices: DeadlineListChoices) =
            engine.deadlineList(items, choices, canManage = true, contextKind = "Project", roster = emptyList(), nowMs = 1798102800000, timeZone = "Europe/London")!!
        val answer = list(read.map { it.item }, choices)
        val later = answer.getValue("groups").jsonArray.single().jsonObject
        assertEquals("later", later["id"].textOrNull())
        assertEquals(
            listOf("A" to "Due in 15 days", "B" to "Due in 15 days", "U" to "No due date"),
            later.getValue("rows").jsonArray.map { it.jsonObject }.map { it["id"].textOrNull() to it.getValue("view").jsonObject["dueText"].textOrNull() },
        )
        assertEquals(listOf("A", "B"), answer.getValue("timeline").jsonObject.getValue("rows").jsonArray.map { it.jsonObject["id"].textOrNull() })
        val empty = list(emptyList(), choices.copy(criticalOnly = true)).getValue("empty").jsonObject
        assertTrue("$empty", "No deadlines yet" in empty.toString())
    }

    /** 1.187.0: the trades of the form, the deadline's own first when it is not on the list; every sample of the contract. */
    @Test fun theFormsTradesAsTheContract() = runTest {
        val samples = samples("deadlineFormTrades")
        assertEquals(listOf(null, "Electrician", "Electrical"), samples.map { it["input"].textOrNull() })
        for (sample in samples) {
            val said = sample.getValue("expected").jsonArray.map { it.textOrNull() }
            assertEquals(sample["name"].textOrNull(), said, engine.deadlineFormTrades(sample["input"].textOrNull()))
        }
    }

    @Test fun theListsWordsAndChoicesAnswer() = runTest {
        val words = engine.deadlineListWords()!!
        assertEquals(listOf("due", "critical", "leastProgress", "trade", "responsible"), words.sorts.map { it.first })
        assertEquals(listOf("date", "location", "trade", "assignee"), words.groupings.map { it.first })
        assertEquals("Everyone", words.noFilters.responsible)
        assertNull("no tab, order or grouping is part of the filters", words.noFilters.tab ?: words.noFilters.sort ?: words.noFilters.grouping)
        DEADLINE_LIST_COPY_KEYS.forEach { assertTrue(it, !words.copy[it].isNullOrBlank()) }
    }

    private companion object {
        /** The words of `DEADLINE_LIST_COPY` the screen draws. */
        val DEADLINE_LIST_COPY_KEYS = listOf(
            "searchPlaceholder", "criticalOnly", "criticalPath", "addDeadline", "clearFilters", "hideCompleted", "showCompleted", "timelineToday", "timelineNote",
        )
    }
}
