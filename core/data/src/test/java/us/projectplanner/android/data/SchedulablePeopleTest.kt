package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.schedulablePeople
import us.projectplanner.android.rulebook.schedulablePersonKind
import java.io.File

/**
 * Who the Schedule booking wizard lists is the rulebook's `schedulablePeople` (RULEBOOK §37, 1.125.0, P193): one entry
 * per person, by name, read into [SchedulablePerson] as given. Every answer is the pack's ([SCHEDULABLE_PEOPLE_ANSWERS],
 * generated with node from rulebook 1.125.0), or the cross-platform contract's own; the rule itself runs on the emulator
 * (core/rulebook BookingWizardRulesTest, ScheduleRequestsEngineTest). Before 1.125.0 Android copied iOS
 * `ScheduleBookablePersonBuilder` step by step (a stopgap).
 */
class SchedulablePeopleTest {
    private class Canned(answers: Map<String, String>) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer("$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer((if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    private val engine = Canned(SCHEDULABLE_PEOPLE_ANSWERS)

    private fun input(name: String) = Json.parseToJsonElement(SCHEDULABLE_PEOPLE_INPUTS.getValue(name)).jsonObject

    private suspend fun people(name: String, e: RulebookEngine = engine): List<SchedulablePerson>? {
        val i = input(name)
        fun list(key: String) = i.getValue(key).jsonArray.map { it.jsonObject }
        return e.schedulablePeople(list("operatives"), list("users"), i.getValue("jobId").jsonPrimitive.content, list("bookings"))
            ?.map(SchedulablePerson::of)
    }

    @Test
    fun theListIsTheRulebooksByNameOnePerPerson() = runTest {
        val people = people("BASE")!!
        // Pat (every account pending) and Old (an inactive row) are never offered; Bob's row has no email and no
        // account, so it shows (1.125.0).
        assertEquals(listOf("Ada Admin", "Ann Ay", "Bob Bee", "Max Mo", "Sol Solo"), people.map { it.name })
        val ann = people.first { it.name == "Ann Ay" }
        assertEquals("OP-1", ann.key)
        assertEquals("OP-1", ann.personId)
        assertEquals(listOf("OP-1", "U-1"), ann.personIds)
        assertEquals("Joiner", ann.trade)
        assertEquals("Operative", ann.role)
        assertEquals("operative", ann.kind)
        assertEquals(true, ann.onJob)
        val bob = people.first { it.name == "Bob Bee" }
        assertNull("an empty email is no email", bob.email)
        assertEquals("Steel fixer", bob.trade)
        assertEquals(false, bob.onJob)
        val max = people.first { it.name == "Max Mo" }
        assertEquals("U-2", max.personId)
        assertEquals("Manager", max.role)
        assertEquals("manager", max.kind)
        // A cancelled booking does not hold its day: Max is not "on this job".
        assertEquals(false, max.onJob)
        assertEquals("Admin", people.first().role)
        assertEquals("—", max.trade)
    }

    @Test
    fun theLevelNotASwitchDecidesOperativeOrManager() = runTest {
        // The operative role with the Manager switch on, and the manager role in operative mode, are operatives.
        val people = people("SWITCHES")!!
        assertEquals(listOf("operative", "operative", "manager"), people.map { it.kind })
        assertEquals(listOf("Operative", "Operative", "Manager"), people.map { it.role })
        val users = input("SWITCHES").getValue("users").jsonArray.map { it.jsonObject }
        assertEquals(listOf(Answered("operative"), Answered("operative"), Answered("manager")), users.map { engine.schedulablePersonKind(it) })
    }

    @Test
    fun noRulebookAnswerListsNobody() = runTest {
        assertNull(people("BASE", Canned(emptyMap())))
        assertNull(Canned(emptyMap()).schedulablePersonKind(JsonObject(emptyMap())))
    }

    /**
     * The production input: the stored `operatives` and `users` documents each get their document id, and each loaded
     * labour booking goes in as its `operativeId`, `projectId` and `status` only (the pack's recorded call matches it
     * exactly, but for the empty list of managers' own bookings beside it, which adds nobody). A `users` listener that
     * failed with nothing read runs no rule and lists nobody.
     */
    @Test
    fun theWizardsInputIsTheStoredDocumentsWithTheirIds() = runTest {
        val i = input("BASE")
        fun stored(key: String) = i.getValue(key).jsonArray.map {
            val row = it.jsonObject
            StoredDocument(row.getValue("id").jsonPrimitive.content, JsonObject(row - "id"))
        }
        val labour = i.getValue("bookings").jsonArray.map { JsonObject(it.jsonObject + ("date" to JsonPrimitive(1L)) + ("notes" to JsonPrimitive("x"))) }
        val users = PlannedRows(stored("users"), fromCache = false, failedSources = 0)
        val asWizardAsks = Canned(SCHEDULABLE_PEOPLE_ANSWERS.mapKeys { it.key.removeSuffix("}]") + ""","managerSiteBookings":[]}]""" })
        val people = ScheduleBookingData.schedulablePeopleOf(asWizardAsks, users, stored("operatives"), labour, emptyList(), "job-1")
        assertEquals(people("BASE"), people)

        var asked = false
        val watching = object : RulebookEngine by engine {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                asked = true
                return engine.call(function, args, memo)
            }
        }
        val failed = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        assertEquals(emptyList<SchedulablePerson>(), ScheduleBookingData.schedulablePeopleOf(watching, failed, stored("operatives"), labour, emptyList(), "job-1"))
        assertEquals(false, asked)
    }

    /** `schedulablePeople`'s contract cases (`CrossPlatformContract.json`) with managers' own bookings. */
    private val managerCases by lazy {
        Json.parseToJsonElement(File("../rulebook/src/androidTest/assets/CrossPlatformContract.json").readText())
            .jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("schedulablePeople") && "managerSiteBookings" in it.getValue("input").jsonObject }
    }

    /** A field stored as null and one that is missing are the same to the rule. */
    private fun withoutNulls(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterValues { it !is JsonNull }.mapValues { withoutNulls(it.value) })
        is JsonArray -> JsonArray(e.map(::withoutNulls))
        else -> e
    }

    /**
     * A manager's booking is in `managerSiteBookings`, so "On this job" needs those too: they go to the rule as stored
     * (RULEBOOK 1.168.0, P713), beside the labour ones, and which of them are on the job is its answer: not an office
     * day, a working-from-home day or a cancelled booking, and a former login counts for the person.
     */
    @Test
    fun aManagersBookingCountsForOnThisJob() = runTest {
        assertEquals(2, managerCases.size)
        for (case in managerCases) {
            val input = case.getValue("input").jsonObject
            val rows = { key: String -> input.getValue(key).jsonArray.map { it.jsonObject } }
            val packed = object : RulebookEngine by engine {
                override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                    assertEquals("schedulablePeople", function)
                    assertEquals(withoutNulls(JsonArray(listOf(input))), withoutNulls(args))
                    return RuleAnswer.Value(case.getValue("expected"))
                }
            }
            val users = PlannedRows(
                rows("users").map { StoredDocument(it.getValue("id").jsonPrimitive.content, JsonObject(it - "id")) },
                fromCache = false, failedSources = 0,
            )
            val managers = rows("managerSiteBookings").mapIndexed { i, booking -> StoredDocument("M-$i", booking) }
            val people = ScheduleBookingData.schedulablePeopleOf(packed, users, emptyList(), rows("bookings"), managers, "job-1")!!
            // Mo and Pip are booked on the job; Nat and Ola are not.
            assertEquals(listOf("Mo Lee" to true, "Nat Orr" to false, "Ola Pye" to false, "Pip Quin" to true), people.map { it.name to it.onJob })
            // No answer: nobody is listed on a guess.
            assertNull(ScheduleBookingData.schedulablePeopleOf(Canned(emptyMap()), users, emptyList(), rows("bookings"), managers, "job-1"))
        }
    }
}
