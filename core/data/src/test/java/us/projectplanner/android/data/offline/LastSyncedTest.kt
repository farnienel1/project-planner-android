package us.projectplanner.android.data.offline

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/** When the server last answered with an organisation's bookings: what "Last updated …" offline says (known issue #970, RULEBOOK §2). */
@OptIn(ExperimentalCoroutinesApi::class)
class LastSyncedTest {
    private class Store(val kept: MutableMap<String, Long> = mutableMapOf()) : LastSyncedStore {
        override fun get(organizationId: String): Long? = kept[organizationId]
        override fun set(organizationId: String, atMs: Long) { kept[organizationId] = atMs }
    }

    @Test fun theLastMomentIsKeptForEachOrganisation() = runTest {
        val store = Store()
        var now = 1_000L
        val synced = LastSynced(store) { now }
        assertNull("never on this phone", synced.at("org1").first())
        val seen = mutableListOf<Long?>()
        backgroundScope.launch { synced.at("org1").collect { seen += it } }
        runCurrent()
        synced.mark("org1")
        runCurrent()
        now = 2_000L
        synced.mark("org2")
        runCurrent()
        assertEquals("another organisation's answer is not this one's", listOf(null, 1_000L), seen)
        // The app was closed: a new one reads what the phone kept.
        assertEquals(listOf(1_000L, 2_000L), listOf("org1", "org2").map { LastSynced(store) { 9_000L }.at(it).first() })
    }

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    private fun read(a: JsonArray) = JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(a[1].jsonObject + ("id" to a[0]))))

    /** As `ScheduleSourcesQueueTest`'s stand-ins: an administrator who reads both lists of bookings whole. */
    private val engine = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
        "dayKeyInOrganizationZone" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.take(10)) },
        "addCalendarDayKeys" to { _ -> JsonPrimitive("1970-01-02") },
        "organizationDayStartMs" to { _ -> JsonPrimitive(86_400_000L) },
        "bookingLoadStart" to { _ -> json("""{"startDayKey":"1970-01-01","reload":false}""") },
        "taskViewerRole" to { _ -> json("""{"isAdmin":true}""") },
        "effectivePermissions" to { _ -> json("""{"projects":true,"smallWorks":true}""") },
        "personIdSet" to { _ -> json("""["u1"]""") },
        "bookingIdsForAccount" to { _ -> json("""["u1"]""") },
        "ownReadIdsForAccount" to { _ -> json("""["u1"]""") },
        "formerLoginReadIds" to { _ -> JsonArray(emptyList()) },
        "securitySwitchOn" to { _ -> JsonPrimitive(false) },
        "operativeOwnLeaveEnabled" to { _ -> JsonPrimitive(false) },
        "bookingQueryPlan" to { _ -> json("""{"queries":[{"collection":"bookings","kind":"all"},{"collection":"managerSiteBookings","kind":"all"}]}""") },
        "parseBookingDocument" to { a -> read(a) },
        "parseManagerSiteBookingDocument" to { a -> read(a) },
    ))

    private fun rows(fromCache: Boolean = false, failed: Int = 0) =
        PlannedRows(listOf(StoredDocument("b1", json("""{"operativeId":"OP-1"}""").jsonObject)), fromCache = fromCache, failedSources = failed)

    private class Listener(val labour: Flow<PlannedRows>, val schedule: Flow<PlannedRows>) : PlannedListener {
        /** Also for a plan that asks nothing, as the app's own listener: an empty answer at once, without the server. */
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = when (queries.singleOrNull()?.collection) {
            "bookings" -> labour
            "managerSiteBookings" -> schedule
            else -> none
        }
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String) = none
    }

    /** iOS marks it when `BookingStore` or `ManagerScheduleStore` had the server's rows, never for the phone's own copy. */
    @Test fun onlyTheServersBookingsCount() = runTest {
        val labour = MutableStateFlow(rows(fromCache = true))
        val schedule = MutableStateFlow(rows(fromCache = true))
        var heard = 0
        val session = Session("u1", null, "o1", "TEST", "UTC", "admin", json("""{"id":"u1"}""").jsonObject, JsonObject(emptyMap()))
        val org = OrganizationData(
            engine, Listener(labour, schedule), session, flowOf(null), flowOf(listOf("1970-01-01")), backgroundScope,
            nowMs = { 0L }, onBookingsFromServer = { heard++ },
        )
        backgroundScope.launch { org.bookings.collect {} }
        // A second page on the same list does not count it twice.
        backgroundScope.launch { org.bookings.collect {} }
        backgroundScope.launch { org.managerBookings.collect {} }
        runCurrent()
        assertEquals("the phone's own copy", 0, heard)
        labour.value = rows(failed = 1)
        runCurrent()
        assertEquals("a read that failed", 0, heard)
        labour.value = rows()
        runCurrent()
        assertEquals("the labour bookings", 1, heard)
        schedule.value = rows()
        runCurrent()
        assertEquals("the managers' schedule", 2, heard)
        labour.value = rows(fromCache = true)
        runCurrent()
        assertEquals("the signal went: the moment stays", 2, heard)
    }

    /**
     * The plan here does not name the managers' schedule (`bookingQueryPlan` without `ownManagerBookingIds`): that is an empty
     * list without the server. My Schedule and Home read it all the same: opened offline, they must not say "Last updated" now.
     */
    @Test fun aListTheServerIsNeverAskedForDoesNotCount() = runTest {
        val own = json("""{"queries":[{"collection":"bookings","kind":"own","field":"operativeId","op":"in","values":["u1"]}]}""")
        val labour = MutableStateFlow(rows(fromCache = true))
        var heard = 0
        val session = Session("u1", null, "o1", "TEST", "UTC", "operative", json("""{"id":"u1"}""").jsonObject, JsonObject(emptyMap()))
        val org = OrganizationData(
            CannedEngine(engine.answers + ("bookingQueryPlan" to { _: JsonArray -> own })), Listener(labour, flowOf(rows())), session,
            flowOf(null), flowOf(listOf("1970-01-01")), backgroundScope, nowMs = { 0L }, onBookingsFromServer = { heard++ },
        )
        val schedule = mutableListOf<Live?>()
        backgroundScope.launch { org.bookings.collect {} }
        backgroundScope.launch { org.managerBookings.collect { schedule += it } }
        runCurrent()
        assertEquals("the managers' schedule is there, and empty", emptyList<JsonObject>(), (schedule.last() as Live.Rows).items)
        assertEquals("nobody was asked", 0, heard)
        labour.value = rows()
        runCurrent()
        assertEquals("their own bookings", 1, heard)
    }
}
