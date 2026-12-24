package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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

/**
 * Who the Schedule booking wizard lists is the rulebook's `schedulablePeople` (RULEBOOK §37, 1.125.0, P193): one entry
 * per person, by name, read into [SchedulablePerson] as given. Every answer is the pack's ([SCHEDULABLE_PEOPLE_ANSWERS],
 * generated with node from rulebook 1.125.0); the rule itself runs on the emulator (core/rulebook
 * BookingWizardRulesTest). Before 1.125.0 Android copied iOS `ScheduleBookablePersonBuilder` step by step (a stopgap).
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
     * exactly). A `users` listener that failed with nothing read runs no rule and lists nobody.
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
        val people = ScheduleBookingData.schedulablePeopleOf(engine, users, stored("operatives"), labour, emptyList(), "job-1")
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

    /**
     * A manager's booking is in `managerSiteBookings`, so "On this job" needs those too: each goes in after the labour
     * ones as the person it is for (`userId`) and the job `bookingJobId` names, which is asked once per place. Max's
     * booking on job-1 is given here as a manager schedule booking, and the call is the pack's recorded one.
     */
    @Test
    fun aManagersBookingCountsForOnThisJob() = runTest {
        val i = input("BASE")
        fun stored(key: String) = i.getValue(key).jsonArray.map {
            val row = it.jsonObject
            StoredDocument(row.getValue("id").jsonPrimitive.content, JsonObject(row - "id"))
        }
        val bookings = i.getValue("bookings").jsonArray.map { it.jsonObject }
        val max = bookings.last()
        assertEquals("U-2", max.getValue("operativeId").jsonPrimitive.content)
        val schedule = listOf(JsonObject(mapOf(
            "id" to JsonPrimitive("M-1"), "userId" to max.getValue("operativeId"), "locationType" to JsonPrimitive("project"),
            "locationId" to max.getValue("projectId"), "status" to max.getValue("status"), "timeSlot" to JsonPrimitive("FULL DAY"),
        )))
        val users = PlannedRows(stored("users"), fromCache = false, failedSources = 0)
        val place = """bookingJobId [{"collection":"managerSiteBookings","locationType":"project","locationId":"job-1"}]"""
        val withPlace = Canned(SCHEDULABLE_PEOPLE_ANSWERS + (place to "\"job-1\""))
        assertEquals(people("BASE"), ScheduleBookingData.schedulablePeopleOf(withPlace, users, stored("operatives"), bookings.dropLast(1), schedule, "job-1"))
        // No answer for which job it is on: nobody is listed on a guess.
        assertNull(ScheduleBookingData.schedulablePeopleOf(engine, users, stored("operatives"), bookings.dropLast(1), schedule, "job-1"))
    }
}
