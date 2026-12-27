package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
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
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.cannedPendingBookingOverlay
import us.projectplanner.android.data.offline.deleteEntry
import us.projectplanner.android.data.offline.saveEntry
import us.projectplanner.android.data.offline.savePayload
import us.projectplanner.android.data.offline.withPendingBookings
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.time.LocalDate

/**
 * [bookingPlanContext]'s Replace offer: `canDeleteBooking` for each stored booking near the days, asked about the job
 * that booking is on ([jobOfBooking]). Stand-in rulebook answers; the real `canDeleteBooking` is tested on the emulator
 * (core/rulebook BookingEditRulesTest).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookingPlanContextTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val session = Session("m1", null, "org-1", "TEST", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "addCalendarDayKeys" to { a -> JsonPrimitive(LocalDate.parse(a[0].jsonPrimitive.content).plusDays(a[1].jsonPrimitive.content.toLong()).toString()) },
        "organizationDayStartMs" to { a -> JsonPrimitive(LocalDate.parse(a[0].jsonPrimitive.content).toEpochDay() * 86_400_000) },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) },
        "bookingJobId" to { a -> a[0].jsonObject["projectId"] ?: a[0].jsonObject["locationId"] ?: JsonNull },
        "offlinePendingBookingOverlay" to cannedPendingBookingOverlay,
        // The job's managers, as for a manager; no job: no.
        "canDeleteBooking" to { a -> JsonPrimitive((a[2] as? JsonObject)?.getValue("managerIds")?.jsonArray.orEmpty().any { it == a[0].jsonObject["uid"] }) },
    )

    private object None : PlannedListener {
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = none
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String) = none
    }

    /** The plan's reader: each booking with the `mayDelete` it was given. */
    private object Reader : BookingSaving {
        override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?): BookingSavePlan? = error("not asked")
        override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String) =
            Answered(BookingSaveExisting(id, collection, "OP-1", MONDAY, "FULL DAY", mayDelete = mayDelete))
        override suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport = error("not asked")
    }

    private fun live(collection: String, vararg bookings: Pair<String, String?>): Live.Rows {
        val person = if (collection == "bookings") "operativeId" else "userId"
        val job = if (collection == "bookings") "projectId" else "locationId"
        val stored = bookings.map { (id, named) ->
            StoredDocument(id, json("""{"$person":"OP-1","$job":"J1"${named?.let { ""","jobCollection":"$it"""" }.orEmpty()}}"""))
        }
        // The rows as their reader gives them: a manager's booking has its collection filled in from its place type.
        val rows = stored.map { JsonObject(it.data + mapOf("id" to JsonPrimitive(it.id), "dayKey" to JsonPrimitive(MONDAY), "jobCollection" to (it.data["jobCollection"] ?: JsonPrimitive("smallWorks")))) }
        return Live.Rows(rows, fromCache = false, failedSources = 0, stored = stored)
    }

    /** Who may be offered Replace, by booking id, for the manager m1. */
    private suspend fun TestScope.offered(
        project: String, small: String, twinId: String = "J1", silent: Set<String> = emptySet(), waiting: List<OutboxEntry> = emptyList(),
    ): Map<String, Boolean>? {
        val engine = CannedEngine(rules - silent)
        val org = OrganizationData(engine, None, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 0L })
        val sources = ScheduleSources(engine, org, None, session, backgroundScope, nowMs = { 0L })
        // The labour list as the pages have it: this phone's waiting changes over the server's ([ScheduleSources.bookings]).
        val labour = engine.withPendingBookings(
            live("bookings", "small" to "smallWorks", "project" to "projects", "old" to null), waiting, "bookings", session.organizationId, session.uid,
        ) { documents -> documents.map { JsonObject(it.data + mapOf("id" to JsonPrimitive(it.id), "dayKey" to JsonPrimitive(MONDAY))) } } ?: return null
        return bookingPlanContext(
            engine, sources, Reader, session, listOf(MONDAY), listOf("OP-1"),
            labour = labour,
            schedule = live("managerSiteBookings", "mgr-small" to "smallWorks", "mgr-old" to null),
            viewer = json("""{"uid":"m1"}"""),
            jobs = listOf(json("""{"id":"J1","collection":"projects","managerIds":["$project"]}""")),
            twinSmallWorks = listOf(json("""{"id":"$twinId","collection":"smallWorks","managerIds":["$small"]}""")),
            managers = emptyList(), users = emptyList(), operatives = emptyList(), storedUsers = emptyList(), storedOperatives = emptyList(),
        )?.existing?.associate { it.id to it.mayDelete }
    }

    /** One id as a project and as a small work: each booking is judged by the managers of the one it names; one that names none by the project's. */
    @Test fun replaceIsOfferedToTheManagersOfTheJobTheBookingIsOn() = runTest {
        for (twinId in listOf("J1", "j1")) {
            assertEquals(
                twinId, mapOf("small" to true, "project" to false, "old" to false, "mgr-small" to true, "mgr-old" to false), offered(project = "other", small = "m1", twinId = twinId),
            )
            assertEquals(
                twinId, mapOf("small" to false, "project" to true, "old" to true, "mgr-small" to false, "mgr-old" to true), offered(project = "m1", small = "other", twinId = twinId),
            )
        }
    }

    /** Known issue #144 (12): somebody booked on this phone with no signal is asked about before they are booked again. */
    @Test fun aWaitingBookingIsAskedAbout() = runTest {
        val create = saveEntry(savePayload("n1", isCreate = true, set = mapOf("operativeId" to "OP-1", "projectId" to "J1", "jobCollection" to "projects")))
            .copy(organizationId = "org-1", userId = "m1")
        assertEquals(
            mapOf("small" to false, "project" to true, "old" to true, "n1" to true, "mgr-small" to false, "mgr-old" to true),
            offered(project = "m1", small = "other", waiting = listOf(create)),
        )
    }

    @Test fun aBookingWaitingToBeDeletedIsNot() = runTest {
        val delete = deleteEntry("project").copy(organizationId = "org-1", userId = "m1")
        assertEquals(setOf("small", "old", "mgr-small", "mgr-old"), offered(project = "m1", small = "other", waiting = listOf(delete))!!.keys)
        assertNull("no answer: no plan", offered(project = "m1", small = "other", waiting = listOf(delete), silent = setOf("offlinePendingBookingOverlay")))
    }

    @Test fun withoutARulebookAnswerThereIsNoPlan() = runTest {
        assertNull(offered(project = "m1", small = "other", twinId = "j1", silent = setOf("normalizeDocumentId")))
        assertNull(offered(project = "m1", small = "other", silent = setOf("canDeleteBooking")))
    }

    /** The plan's bookings of OP-1 on Monday: [each] of a kind, every one on the job J1. */
    private suspend fun TestScope.plan(engine: CannedEngine, each: Int): Map<String, Boolean>? {
        val org = OrganizationData(engine, None, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 0L })
        val sources = ScheduleSources(engine, org, None, session, backgroundScope, nowMs = { 0L })
        return bookingPlanContext(
            engine, sources, Reader, session, listOf(MONDAY), listOf("OP-1", "op-1b"),
            labour = live("bookings", *Array(each) { "b$it" to "projects" }), schedule = live("managerSiteBookings", *Array(each) { "m$it" to "smallWorks" }),
            viewer = json("""{"uid":"m1"}"""), jobs = listOf(json("""{"id":"j1","collection":"projects","managerIds":["m1"]}""")),
            twinSmallWorks = listOf(json("""{"id":"j1","collection":"smallWorks","managerIds":["other"]}""")),
            managers = emptyList(), users = emptyList(), operatives = emptyList(), storedUsers = emptyList(), storedOperatives = emptyList(),
        )?.existing?.associate { it.id to it.mayDelete }
    }

    /** Known issue #1720. Failed before: every booking was asked about by itself, in four trips and more. */
    @Test fun manyBookingsTakeNoMoreTripsThanOne() = runTest {
        val one = CannedEngine(rules)
        assertEquals(mapOf("b0" to true, "m0" to false), plan(one, each = 1))
        val many = CannedEngine(rules)
        val all = plan(many, each = 60)!!
        assertEquals("in the lists' order, the labour ones first", List(60) { "b$it" } + List(60) { "m$it" }, all.keys.toList())
        assertEquals(List(60) { true } + List(60) { false }, all.values.toList())
        assertEquals(one.trips.size, many.trips.size)
        for (rule in listOf("bookingJobId", "canDeleteBooking")) assertEquals(rule, List(120) { rule }, many.trips.single { rule in it })
    }

    /** One question of many without an answer does what it did when each was asked by itself. */
    @Test fun oneBookingWithoutAnAnswerDoesAsBefore() = runTest {
        fun about(function: String, id: String) = { asked: String, args: JsonArray -> asked == function && args.any { (it as? JsonObject)?.get("id") == JsonPrimitive(id) } }
        assertEquals(
            "its job is not known, so only an admin may replace it; the others are as they were",
            mapOf("b0" to true, "b1" to false, "b2" to true, "m0" to false, "m1" to false, "m2" to false), plan(CannedEngine(rules, about("bookingJobId", "b1")), each = 3),
        )
        assertNull("whether it may be replaced is not known: no plan", plan(CannedEngine(rules, about("canDeleteBooking", "b1")), each = 3))
        assertNull("nor whose it is", plan(CannedEngine(rules) { asked, args -> asked == "normalizeDocumentId" && args[0] == JsonPrimitive("op-1b") }, each = 3))
        assertNull("nor which job has its id", plan(CannedEngine(rules) { asked, args -> asked == "normalizeDocumentId" && args[0] == JsonPrimitive("J1") }, each = 3))
    }

    private companion object {
        const val MONDAY = "2026-12-14"
    }
}
