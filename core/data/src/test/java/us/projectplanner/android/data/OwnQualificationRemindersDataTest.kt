package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.OwnQualificationReminder
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text

/**
 * "Qualification reminders" on the Tasks hub (RULEBOOK 1.179.0 §34, P791): plumbing only. The rulebook is a stand-in that
 * records what it is asked; the real rows and words are asked on the emulator (`OwnRemindersAndFiltersTest`, `TasksDataTest`).
 */
class OwnQualificationRemindersDataTest {
    private class Rules(private val silent: String? = null, private val nothing: Boolean = false) : RulebookEngine {
        val calls = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c.function to c.args
            val answer = if (c.function == silent) null else answer(c.function, c.args)
            answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no answer: ${c.function}")
        }

        private fun answer(function: String, args: JsonArray): JsonElement? = when (function) {
            "assignedQualificationExpiries" -> JsonArray(listOf(JsonObject(mapOf("qualificationId" to JsonPrimitive("q-" + args[0].jsonObject.text("id"))))))
            // The stand-in's order: the rows given, last first.
            "ownQualificationReminders" -> if (nothing) JsonArray(emptyList()) else JsonArray(args[0].jsonObject.getValue("operatives").jsonArray.reversed().map {
                val id = it.jsonObject.text("id")
                JsonObject(mapOf("id" to JsonPrimitive("r-$id"), "title" to JsonPrimitive("title $id"), "text" to JsonPrimitive("text $id")))
            })
            "OWN_QUALIFICATION_REMINDERS_HEADING" -> JsonPrimitive("Heading")
            else -> null
        }
    }

    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
    private fun viewer(operativeMode: Boolean = true) = ViewerState.Ready(ReadViewer(
        JsonObject(mapOf("role" to JsonObject(mapOf("isOperativeMode" to JsonPrimitive(operativeMode))))),
        listOf("ollie"), null, enforcedReads = false, operativeOwnLeave = false, allOwnBookingIds = listOf("ollie", "op-old", "op-new"),
    ))
    private val operatives = Live.Rows(
        listOf(obj("id" to "OP-OLD", "name" to "Olly", "email" to " Olly@Example.test "), obj("id" to "op-pat", "name" to "Pat"), obj("id" to "op-new", "name" to "Olly")),
        fromCache = false, failedSources = 0,
    )
    private val nowMs = 1_796_724_000_000L // 2026-12-08T10:00:00Z

    private suspend fun build(rules: Rules, viewer: ViewerState = viewer(), operatives: Live = this.operatives) =
        OwnQualificationRemindersData.build(rules, "Europe/London", viewer, operatives, nowMs)

    @Test fun everyRowOfTheirAccountGoesToTheRulebookAndItsOrderStays() = runTest {
        val rules = Rules()
        assertEquals(
            OwnQualificationReminders.Shown("Heading", listOf(
                OwnQualificationReminder("r-op-new", "title op-new", "text op-new"), OwnQualificationReminder("r-OP-OLD", "title OP-OLD", "text OP-OLD"),
            )),
            build(rules),
        )
        val input = rules.calls.single { it.first == "ownQualificationReminders" }.second[0].jsonObject
        assertEquals("Europe/London", input.text("timeZone"))
        assertEquals(DailyOverviewInput.iso(nowMs), input.text("referenceIso"))
        val rows = input.getValue("operatives").jsonArray.map { it.jsonObject }
        assertEquals("never Pat's; an id in another letter case is still theirs", listOf("OP-OLD", "op-new"), rows.map { it.text("id") })
        assertEquals(setOf("id", "isActive", "email", "name", "expiries"), rows[0].keys)
        assertEquals("olly@example.test", rows[0].text("email"))
        assertEquals("q-OP-OLD", rows[0].getValue("expiries").jsonArray.single().jsonObject.text("qualificationId"))
    }

    /** iOS `userStore.isOperativeMode()`. */
    @Test fun nobodyOutsideOperativeModeHasThem() = runTest {
        val rules = Rules()
        assertEquals(OwnQualificationReminders.None, build(rules, viewer(operativeMode = false)))
        assertTrue(rules.calls.isEmpty())
    }

    @Test fun nothingToShowIsNoSection() = runTest {
        assertEquals(OwnQualificationReminders.None, build(Rules(nothing = true)))
        assertEquals("no row of theirs", OwnQualificationReminders.None, build(Rules(), operatives = Live.Rows(listOf(obj("id" to "op-pat")), fromCache = false, failedSources = 0)))
    }

    @Test fun aMissingAnswerIsNeverNothingToRenew() = runTest {
        for (silent in listOf("assignedQualificationExpiries", "ownQualificationReminders", "OWN_QUALIFICATION_REMINDERS_HEADING")) {
            assertEquals(silent, OwnQualificationReminders.RulesUnavailable, build(Rules(silent)))
        }
    }

    /** The tasks under it wait for the same answers, and say so themselves. */
    @Test fun untilThePersonIsKnownThereIsNoSection() = runTest {
        for (unknown in listOf(ViewerState.Loading, ViewerState.RulesUnavailable)) assertEquals(OwnQualificationReminders.None, build(Rules(), viewer = unknown))
        assertEquals(OwnQualificationReminders.None, build(Rules(), operatives = Live.RulesUnavailable))
    }
}
