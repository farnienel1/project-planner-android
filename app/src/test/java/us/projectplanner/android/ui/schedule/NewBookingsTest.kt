package us.projectplanner.android.ui.schedule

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
import org.junit.Assert.assertFalse
import org.junit.Test
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.JobScheduleState
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Which new bookings a job's Scheduling page offers ([NewBookings]). Until 26 Dec it asked `canWriteBooking` alone, so
 * "Book people" and Quick Add booked onto an inactive job, which web refuses (`bookableJobs`, RULEBOOK §21). The answers here
 * are scripted as the packed rules give them for these cases; core/rulebook's BookLabourRulesTest asks the real ones.
 */
class NewBookingsTest {
    /** `canWriteBooking` says [mayWrite] by collection; `bookableJobs` keeps a job it may write that is not inactive. */
    private class Rules(private val mayWrite: (String) -> Boolean?, private val answersBookable: Boolean = true) : RulebookEngine {
        val contexts = mutableListOf<JsonObject>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            val value: JsonElement? = when (function) {
                "canWriteBooking" -> mayWrite((args[1].jsonObject.getValue("collection") as JsonPrimitive).content)?.let(::JsonPrimitive)
                "bookableJobs" -> {
                    contexts += args[2].jsonObject
                    val may = mayWrite((args[2].jsonObject.getValue("bookingCollection") as JsonPrimitive).content)
                    if (!answersBookable) null else JsonArray(args[0].jsonArray.filter { may == true && it.jsonObject["isLive"] != JsonPrimitive(false) })
                }
                else -> null
            }
            return value?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(function)
        }
    }

    private val manager = JsonObject(mapOf("id" to JsonPrimitive("m1")))
    private fun page(live: Boolean, viewer: JsonObject? = JsonObject(emptyMap())) = JobScheduleState.Ready(
        job = JsonObject(mapOf("id" to JsonPrimitive("job-1"), "isLive" to JsonPrimitive(live))),
        todayKey = "2026-12-14", weekStartKey = "2026-12-14", dayKeys = emptyList(), people = emptyList(), subcontractors = emptyList(),
        legend = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0, viewer = viewer, managers = listOf(manager),
    )

    private suspend fun ask(rules: Rules, page: JobScheduleState.Ready) = NewBookings.of(rules, page, "job-1", smallWorks = false)
    private val collections = listOf(BookingCollection.LABOUR, BookingCollection.MANAGER_SCHEDULE)

    /** Fails without the fix: people and managers could be booked. */
    @Test fun anInactiveJobTakesNoNewPeopleOrManagersAndThePageSaysSo() = runTest {
        val rules = Rules({ true })
        val answer = ask(rules, page(live = false))
        assertEquals(NewBookings(people = false, managers = false, sub = true, notBookable = true), answer)
        assertEquals("no tile opens Quick Add", collections.associateWith { false }, answer.quickAdd)
        // Asked as web asks it: the job alone, no bookings, a labour booking.
        val asked = rules.contexts.single()
        val none = JsonArray(emptyList())
        assertEquals(listOf(none, none, JsonPrimitive("bookings"), JsonArray(listOf(manager))), listOf("bookings", "managerSiteBookings", "bookingCollection", "managers").map { asked[it] })
    }

    @Test fun aLiveJobIsAsBefore() = runTest {
        val answer = ask(Rules({ true }), page(live = true))
        assertEquals(NewBookings(people = true, managers = true, sub = true, notBookable = false), answer)
        assertEquals(collections.associateWith { true }, answer.quickAdd)
        assertEquals(NewBookings(people = true, managers = false, sub = false, notBookable = false), ask(Rules({ it == BookingCollection.LABOUR }), page(live = true)))
    }

    /** Somebody who may not write bookings here is offered none, and told nothing of the job (known issue #797). */
    @Test fun whoMayNotBookHereIsNotToldTheJobIsInactive() = runTest {
        val rules = Rules({ false })
        assertEquals(NewBookings(people = false, managers = false, sub = false, notBookable = false), ask(rules, page(live = false)))
        assertEquals("not asked", 0, rules.contexts.size)
    }

    @Test fun withoutAnAnswerNobodyBooks() = runTest {
        val silent = ask(Rules({ true }, answersBookable = false), page(live = true))
        assertEquals(NewBookings(people = null, managers = null, sub = true, notBookable = false), silent)
        assertFalse(silent.quickAdd.values.any { it })
        assertEquals(NewBookings(null, null, null, notBookable = false), ask(Rules({ null }), page(live = true)))
        assertEquals("the viewer is loading", NewBookings(null, null, null, notBookable = false), ask(Rules({ true }), page(live = true, viewer = null)))
    }
}
