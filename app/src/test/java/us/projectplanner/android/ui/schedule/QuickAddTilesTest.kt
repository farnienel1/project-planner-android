package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BankHolidayYears
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.QuickAddPerson
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleBookingState
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.ScheduleHoursPrefill
import us.projectplanner.android.data.ScheduleQuickAddSource
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PersonDayHours
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Which empty tiles open Quick Add, and what TalkBack reads on them (slice S6; iOS `saveTarget` + `ScheduleGridTapGate`
 * and `SchedulingV2BookingCell`): a row opens when `scheduleQuickAddTarget` books its person in a collection
 * `canWriteBooking` lets the viewer write; an unresolved row never does; a tap while Quick Add is open does nothing;
 * the labels are `scheduleEmptyDayLabel`'s. Plumbing only: who is bookable where is the rulebook's (tested against the
 * packed script in core/rulebook's ScheduleQuickAddRulesTest).
 */
class QuickAddTilesTest {
    /** `scheduleQuickAddTargets` for the rows, scripted by row key ([answer] null: no answer). */
    private class Source(private val answer: Map<String, String>?) : ScheduleQuickAddSource {
        val asked = mutableListOf<Map<String, List<String>>>()
        override fun state(): Flow<ScheduleBookingState> = emptyFlow()
        override suspend fun collections(snapshot: ScheduleBookingSnapshot, rows: Map<String, List<String>>): Map<String, String>? {
            asked += rows
            return answer?.filterKeys { it in rows }
        }
        override suspend fun person(snapshot: ScheduleBookingSnapshot, session: Session, personIds: List<String>): Answered<QuickAddPerson>? = null
        override suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKey: String): JsonObject? = null
        override suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKey: String): Answered<ScheduleHoursPrefill>? = null
        override suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKey: String): Boolean? = null
        override suspend fun dayHours(snapshot: ScheduleBookingSnapshot, person: QuickAddPerson, dayKey: String, newBooking: JsonObject?): PersonDayHours? = null
        override suspend fun input(
            snapshot: ScheduleBookingSnapshot,
            session: Session,
            person: QuickAddPerson,
            dayKey: String,
            hours: ScheduleHoursChoice,
            notes: String?,
            decisions: Map<String, us.projectplanner.android.rulebook.BookingConflictAnswer>,
            saver: BookingSaving,
        ): BookingSaveInput? = null
    }

    /** `scheduleEmptyDayLabel`, worded as the packed 1.128.0 script words it for these inputs (taken with node). */
    private class Labels(private val silent: Boolean = false) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun of(call: RuleCall): RuleAnswer {
            if (silent || call.function != "scheduleEmptyDayLabel") return RuleAnswer.NoAnswer(call.function)
            val input = call.args.first() as JsonObject
            val name = (input["personName"] as JsonPrimitive).content
            val day = if ((input["dayKey"] as JsonPrimitive).content == DAY) "Wednesday 16 December" else "Thursday 17 December"
            val quick = (input["canQuickAdd"] as JsonPrimitive).content == "true"
            return RuleAnswer.Value(JsonPrimitive("$name, $day, not booked" + if (quick) ". Quick add a booking." else ""))
        }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = of(RuleCall(function, args))
        override suspend fun batch(calls: List<RuleCall>) = calls.map(::of)
    }

    private val booked = JsonObject(mapOf("tone" to JsonPrimitive("standard")))

    private fun row(key: String, name: String, accountId: String? = null, operativeId: String? = null, managerId: String? = null, unresolved: Boolean = false) =
        GridRow(key, name, unresolved, listOf(GridCell(DAY, null, null), GridCell(NEXT, booked, null)), accountId = accountId, operativeId = operativeId, managerId = managerId)

    private val ann = row("account:u-1", "Ann Op", accountId = "U-1", operativeId = "OP-1")
    private val max = row("account:u-2", "Max Mo", accountId = "U-2", managerId = "U-2")
    private val bob = row("operative:op-2", "Bob Bee", operativeId = "OP-2")
    private val nobody = row("id:x", "Unknown person", unresolved = true)
    private val rows = listOf(ann, max, bob, nobody)

    /** U-1 and OP-2 are booked in `bookings`, U-2 in `managerSiteBookings`; the unresolved row is never asked. */
    private val targets = mapOf(ann.key to "bookings", max.key to "managerSiteBookings")

    private val snapshot = ScheduleBookingSnapshot(
        job = JsonObject(emptyMap()), jobCollection = "projects", todayKey = DAY, now = 0L, organization = JsonObject(emptyMap()),
        users = emptyList(), operatives = emptyList(), managers = emptyList(), jobs = emptyList(),
        labour = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        schedule = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        leave = emptyList(), storedUsers = emptyList(), storedOperatives = emptyList(), viewer = null,
        bankHolidays = BankHolidayYears(), people = emptyList(), fromCache = false, failedSources = 0,
    )

    @Test
    fun aRowOpensOnlyWhereTheViewerMayWriteItsCollection() = runTest {
        val source = Source(targets)
        val labourOnly = QuickAddTiles.people(source, snapshot, rows, mapOf("bookings" to true, "managerSiteBookings" to false))
        assertEquals(setOf(ann.key), labourOnly)
        // The row's account, Operatives row and manager ids go to `scheduleQuickAddTarget`; the unresolved row does not.
        assertEquals(mapOf(ann.key to listOf("U-1", "OP-1"), max.key to listOf("U-2"), bob.key to listOf("OP-2")), source.asked.single())
        val both = QuickAddTiles.people(Source(targets), snapshot, rows, mapOf("bookings" to true, "managerSiteBookings" to true))
        assertEquals(setOf(ann.key, max.key), both)
    }

    @Test
    fun aViewerWhoMayWriteNothingIsNotAsked() = runTest {
        val source = Source(targets)
        assertTrue(QuickAddTiles.people(source, snapshot, rows, mapOf("bookings" to false, "managerSiteBookings" to false)).isEmpty())
        assertTrue(source.asked.isEmpty())
    }

    @Test
    fun noAnswerOpensNothing() = runTest {
        assertTrue(QuickAddTiles.people(Source(null), snapshot, rows, mapOf("bookings" to true)).isEmpty())
    }

    @Test
    fun aTapWhileQuickAddIsOpenDoesNothing() {
        val cell = ann.cells.first()
        assertTrue(QuickAddTiles.opens(somethingOpen = false, people = setOf(ann.key), row = ann, cell = cell))
        assertFalse(QuickAddTiles.opens(somethingOpen = true, people = setOf(ann.key), row = ann, cell = cell))
        assertFalse(QuickAddTiles.opens(somethingOpen = false, people = setOf(ann.key), row = ann, cell = ann.cells.last()))
        assertFalse(QuickAddTiles.opens(somethingOpen = false, people = emptySet(), row = ann, cell = cell))
    }

    @Test
    fun everyEmptyTileOfAPersonRowGetsTheRulebooksLabel() = runTest {
        val labels = QuickAddTiles.labels(Labels(), rows, quickAdd = setOf(ann.key))
        assertEquals(
            mapOf(
                ann.key to mapOf(DAY to "Ann Op, Wednesday 16 December, not booked. Quick add a booking."),
                max.key to mapOf(DAY to "Max Mo, Wednesday 16 December, not booked"),
                bob.key to mapOf(DAY to "Bob Bee, Wednesday 16 December, not booked"),
            ),
            labels,
        )
        assertTrue(QuickAddTiles.labels(Labels(silent = true), rows, quickAdd = setOf(ann.key)).isEmpty())
    }

    private companion object {
        const val DAY = "2026-12-16"
        const val NEXT = "2026-12-17"
    }
}
