package us.projectplanner.android.rulebook

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * Known issue #125: list wrappers that now go to the real packed rulebook in trips ([batchInTrips]) give, for a list
 * longer than one trip, exactly the answers the same rows give one at a time, in the list's order. The one-at-a-time
 * answers are the reference, so no rule is written here; the few fixed values were read with node from the packed
 * 1.122.2.
 */
@RunWith(AndroidJUnit4::class)
class ListTripsEngineTest {
    private val engine get() = TestEngine.engine

    private fun person(i: Int) = objOf(
        """{"id":"u$i","email":"person$i@example.test","name":"Person $i","role":"${if (i % 3 == 0) "manager" else "operative"}",""" +
            """"assignedManagerUserIds":${if (i % 2 == 0) "[\"u0\"]" else "[]"}}""",
    )

    private val many = (0 until 260).map(::person)

    @Test fun taskViewerRolesForMoreThanOneTripAreTheOneAtATimeAnswers() = runTest {
        val all = answered(engine.taskViewerRoles(many))
        assertEquals(260, all.size)
        assertEquals(many.map { answered(engine.taskViewerRoles(listOf(it))).single() }, all)
    }

    @Test fun personIdSetsAndLineManagerLabelsCarryTheWholeRosterInEveryTrip() = runTest {
        val sets = answered(engine.personIdSets(many, many))
        assertEquals(many.map { answered(engine.personIdSets(listOf(it), many)).single() }, sets)
        assertEquals(listOf("u259"), sets.last())
        val labels = answered(engine.lineManagerLabels(many, many))
        assertEquals(many.map { answered(engine.lineManagerLabels(listOf(it), many)).single() }, labels)
        assertEquals("Person 0", labels[258])
        assertEquals("Not set", labels[259])
    }

    @Test fun moneyForMoreThanOneTripIsTheSingleWrappersText() = runTest {
        val amounts = (0 until 260).map { it * 12.5 - 100 }
        val texts = answered(engine.formatMoneyEach(amounts, "EUR"))
        assertEquals(amounts.map { answered(engine.formatMoney(it, "EUR")) }, texts)
        assertEquals("€3,137.50", texts.last())
    }

    @Test fun hiddenFromMoreThanOneTripFollowsTheHideList() = runTest {
        val people = (0 until 260).map { listOf("u$it") }
        val hidden = JsonArray(listOf("u5", "U250", "user:u259").map(::JsonPrimitive))
        val seen = answered(engine.jobHiddenFromPeople(hidden, people))
        assertEquals(people.map { answered(engine.jobHiddenFromPeople(hidden, listOf(it))).single() }, seen)
        // The rulebook matches ids without case or the `user:` prefix (as in ComplianceAndJobViewContractTest).
        assertEquals(listOf("u5", "u250", "u259"), people.filterIndexed { i, _ -> seen[i] }.map { it[0] })
    }

    @Test fun rosterSegmentsForMoreThanOneTripAreTheOneAtATimeAnswers() = runTest {
        val all = answered(engine.userRosterSegments(many))
        assertEquals(many.map { answered(engine.userRosterSegments(listOf(it))).single() }, all)
    }

    /** Known issue #1761 (3): a page that asks from the main thread does not have its lists measured there. */
    @Test fun theRealEngineMeasuresOffTheMainThread() = runTest {
        val rules = engine // started, and not on the main thread
        fun onMain() = Looper.myLooper() == Looper.getMainLooper()
        val asked = AtomicReference<Boolean?>()
        val measured = AtomicReference<Boolean?>()
        val answers = CompletableDeferred<List<RuleAnswer>>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            // Unconfined: it starts here, on the main thread, and never holds it.
            CoroutineScope(Dispatchers.Unconfined).launch {
                asked.set(onMain())
                val calls = many.take(3).map { RuleCall("taskViewerRole", JsonArray(listOf(it))) }
                answers.completeWith(runCatching { rules.batchInTrips(calls, TripSize { measured.set(onMain()); 2 }) })
            }
        }
        assertEquals(many.take(3).map { answered(rules.taskViewerRoles(listOf(it))).single() }, answers.await().map { it.valueOrNull() })
        assertEquals("asked on the main thread", true, asked.get())
        assertEquals("measured off it", false, measured.get())
    }

    // MARK: - Asked in trips since known issues #1720 and #1761: each answer is the one-by-one wrapper's

    @Test fun jobsAndPlacesOfManyBookings() = runTest {
        val bookings = (0 until 260).map { i ->
            when (i % 3) {
                0 -> objOf("""{"collection":"bookings","projectId":" J$i "}""")
                1 -> objOf("""{"collection":"managerSiteBookings","locationType":"project","locationId":"j$i"}""")
                else -> objOf("""{"collection":"managerSiteBookings","locationType":"office","locationId":"x"}""")
            }
        }
        val jobs = engine.bookingJobIdEach(bookings)
        assertEquals(bookings.map { engine.bookingJobId(it) }, jobs)
        assertEquals("an office is an answer: no job", Maybe<String>(null), jobs[2])
        assertEquals(Maybe("j1"), jobs[1])

        val places = (0 until 260).map { i ->
            objOf(if (i % 2 == 0) """{"townCity":"Town $i","postcode":"ls1 1aa"}""" else """{"siteAddress":"$i High St"}""")
        } + objOf("{}")
        val lines = engine.projectLocalityTexts(places)
        assertEquals(places.map { engine.projectLocalityText(it) }, lines)
        assertEquals(listOf("Town 0 LS1 1AA", "1 High St", " "), listOf(lines[0], lines[1], lines.last()))
    }

    @Test fun whoMayReplaceManyBookings() = runTest {
        val manager = objOf("""{"role":{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false},"uid":"m1","ids":["m1"],"email":"m1@x.test"}""")
        val asked = (0 until 260).map { i ->
            objOf("""{"collection":"bookings","projectId":"job$i"}""") to when (i % 3) {
                0 -> objOf("""{"managerIds":["m1"]}""")
                1 -> objOf("""{"managerIds":["m2"]}""")
                else -> null
            }
        }
        val may = answered(engine.canDeleteBookings(manager, asked, emptyList()))
        assertEquals(asked.map { (booking, job) -> answered(engine.canDeleteBooking(manager, booking, job, emptyList())) }, may)
        assertEquals("the job they manage; another's; no job", listOf(true, false, false), may.take(3))
    }

    @Test fun manyPeoplesBookingIds() = runTest {
        val operatives = (0 until 40).map { objOf("""{"id":"op$it","email":"PERSON$it@example.test"}""") }
        val some = many.take(40)
        val ids = answered(engine.overtimePersonIdsEach(some, some, operatives))
        assertEquals(some.map { answered(engine.overtimePersonIds(it, some, operatives)) }, ids)
        assertEquals(listOf("u7", "op7"), ids[7])
    }

    @Test fun whoManyBookingsAreFiledUnder() = runTest {
        val context = objOf(
            """{"organizationId":"o1","operatives":[{"id":"OP-1","data":{"id":"OP-1","email":"ann@x.test","isActive":true}}],""" +
                """"users":[{"id":"U-1","data":{"organizationId":"o1","email":"ann@x.test","ghost":false,"passwordSet":true,""" +
                """"isActive":true,"firstName":"Ann","surname":"Ay"}}],"matchUsersByEmail":true}""",
        )
        val chosen = listOf("OP-1", "OP-9", "") + (0 until 260).map { "OP-$it" }
        val filed = engine.bookingPersonIdsForWrite(context, chosen)
        assertEquals(chosen.map { engine.bookingPersonIdForWrite(context, it) }, filed)
        assertEquals(listOf("U-1", "OP-9", ""), filed.take(3))
    }

    @Test fun manyClashesUnderOneSetOfApprovals() = runTest {
        val decisions = objOf("""{"approvedKeys":["b1|c1","mgr-2"],"resolvedKeys":["b1|c1","mgr-2","mgr-3"],"acceptedClashes":["b4|c4"]}""")
        val groups = (0 until 260).map { objOf("""{"resolutionKey":"mgr-$it","bookingAId":"b$it","bookingBId":"c$it","pairs":[{"bookingAId":"b$it","bookingBId":"c$it"}]}""") }
        val approved = answered(engine.clashGroupsApproved(groups, decisions))
        assertEquals(groups.map { answered(engine.isClashGroupApproved(it, decisions)) }, approved)
        assertEquals(listOf(1, 4), approved.indices.filter { approved[it] })
        assertEquals(groups.map { answered(engine.isClashApproved(it, decisions)) }, answered(engine.clashesApproved(groups, decisions)))
        val active = answered(engine.isWarningActiveEach(groups, decisions))
        assertEquals(groups.map { answered(engine.isWarningActive(it, decisions)) }, active)
        assertEquals("a resolved one is not active", false, active[3])
    }

    @Test fun manyStoredBookingsKeepTheirPlaces() = runTest {
        val zone = "Europe/London"
        val documents = (0 until 260).map { i ->
            StoredDocument("b$i", objOf(
                if (i % 50 == 1) """{"projectId":"j1"}"""
                else """{"operativeId":"op$i","userId":"u$i","projectId":"j1","locationType":"project","locationId":"j1","timeSlot":"AM","status":"confirmed","date":{"seconds":${1_796_724_000 + i},"nanoseconds":0}}""",
            ))
        }
        for (manager in listOf(false, true)) {
            suspend fun one(document: StoredDocument) =
                answered(if (manager) engine.parseManagerSiteBookings(listOf(document), zone) else engine.parseBookings(listOf(document), zone)).singleOrNull()
            val placed = answered(engine.parseBookingsInPlace(documents, manager, zone))
            assertEquals(documents.map { one(it) }, placed)
            assertEquals("those the reader leaves out", (0 until 260).filter { it % 50 == 1 }, placed.indices.filter { placed[it] == null })
        }
    }
}
