package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.ReplacedBookingPayload
import us.projectplanner.android.data.offline.cannedPendingBookingOverlay
import us.projectplanner.android.data.offline.deleteEntry
import us.projectplanner.android.data.offline.replaceEntry
import us.projectplanner.android.data.offline.saveEntry
import us.projectplanner.android.data.offline.savePayload
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * The booking lists Book labour, Schedule booking and a job's Scheduling go by ([ScheduleSources.bookings],
 * [ScheduleSources.managerBookings]): the server's with this phone's queue over them. Plumbing only: the rulebook's
 * answers are stand-ins; the real rules run on the emulator (`BookLabourDataTest`, `ScheduleDataTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleSourcesQueueTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
    private fun doc(id: String, text: String) = StoredDocument(id, json(text).jsonObject)
    private val session = Session("u1", null, "o1", "TEST", "UTC", "admin", json("""{"id":"u1"}""").jsonObject, JsonObject(emptyMap()))

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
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
        "offlinePendingBookingOverlay" to cannedPendingBookingOverlay,
    )

    private fun read(a: JsonArray) = JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(a[1].jsonObject + ("id" to a[0]))))

    private class Listener(val labour: MutableStateFlow<PlannedRows>, val site: PlannedRows) : PlannedListener {
        override val retryAsks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = when (queries.single().collection) {
            "bookings" -> labour
            "managerSiteBookings" -> flowOf(site)
            else -> none
        }
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String) = none
    }

    private inner class Rig(test: TestScope, waiting: List<OutboxEntry>? = emptyList()) {
        val answers = rules.toMutableMap()
        val engine = CannedEngine(answers)
        val queue = waiting?.let { MutableStateFlow(it) }
        val listener = Listener(
            MutableStateFlow(PlannedRows(listOf(doc("b1", """{"operativeId":"OP-1","timeSlot":"FULL DAY"}"""), doc("b2", """{"operativeId":"OP-2"}""")), fromCache = true, failedSources = 1)),
            PlannedRows(listOf(doc("m1", """{"userId":"u1"}""")), fromCache = false, failedSources = 0),
        )
        private val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(listOf("1970-01-01")), test.backgroundScope, nowMs = { 0L })
        private val sources = ScheduleSources(engine, org, listener, session, test.backgroundScope, { 0L }, queue)
        var labour: Live? = null
        var site: Live? = null
        var server: Live? = null

        init {
            test.backgroundScope.launch { sources.bookings.collect { labour = it } }
            test.backgroundScope.launch { sources.managerBookings.collect { site = it } }
            test.backgroundScope.launch { org.bookings.collect { server = it } }
            test.runCurrent()
        }

        fun ids(live: Live?) = (live as Live.Rows).items.map { it.text("id") }
        fun storedIds(live: Live?) = (live as Live.Rows).stored.map { it.id }
    }

    @Test fun theListsFollowTheQueue() = runTest {
        val rig = Rig(this)
        assertEquals(listOf("b1", "b2"), rig.ids(rig.labour))
        assertFalse("nothing waiting: the rule is not asked", "offlinePendingBookingOverlay" in rig.engine.calls)

        // Booked with no signal, an edit of another, and a manager's own booking deleted.
        rig.queue!!.value = listOf(
            saveEntry(savePayload("n1", isCreate = true, set = mapOf("operativeId" to "OP-3"))),
            saveEntry(savePayload("B1", set = mapOf("timeSlot" to "AM"))),
            deleteEntry("m1", collection = "managerSiteBookings"),
        )
        runCurrent()
        assertEquals(setOf("b1", "b2", "n1"), rig.ids(rig.labour).toSet())
        // The rows and their stored documents are the same bookings, under the same ids.
        assertEquals(rig.ids(rig.labour).toSet(), rig.storedIds(rig.labour).toSet())
        assertEquals(3, rig.storedIds(rig.labour).size)
        val edited = (rig.labour as Live.Rows).items.single { it.text("id") == "b1" }
        assertEquals("AM" to "OP-1", edited.text("timeSlot") to edited.text("operativeId"))
        assertEquals("AM", (rig.labour as Live.Rows).stored.single { it.id == "b1" }.data.text("timeSlot"))
        assertEquals(emptyList<String>(), rig.ids(rig.site))
        assertEquals(emptyList<String>(), rig.storedIds(rig.site))

        // A Replace takes one out and puts one in; the pages that show what is synced still read the server's list.
        rig.queue.value = listOf(replaceEntry("n2", listOf(ReplacedBookingPayload("bookings", "b2", "fp1"))))
        runCurrent()
        assertEquals(setOf("b1", "n2"), rig.ids(rig.labour).toSet())
        assertEquals(listOf("m1"), rig.ids(rig.site))
        assertEquals(listOf("b1", "b2"), rig.ids(rig.server))

        // Sent: the queue is empty again.
        rig.queue.value = emptyList()
        runCurrent()
        assertEquals(listOf("b1", "b2"), rig.ids(rig.labour))
    }

    /** What says whether the list may be trusted is the download's, whatever waits. */
    @Test fun theDownloadWindowIsKept() = runTest {
        val rig = Rig(this, listOf(saveEntry(savePayload("n1", isCreate = true))))
        val server = rig.server as Live.Rows
        val labour = rig.labour as Live.Rows
        assertEquals(DownloadStart.From(86_400_000L), labour.window)
        assertEquals(server.copy(items = labour.items, stored = labour.stored), labour)
        assertEquals(true to 1, labour.fromCache to labour.failedSources)
    }

    @Test fun withoutAQueueTheyAreTheServersLists() = runTest {
        val rig = Rig(this, waiting = null)
        assertEquals(rig.server, rig.labour)
        assertEquals(listOf("m1"), rig.ids(rig.site))
        assertFalse("offlinePendingBookingOverlay" in rig.engine.calls)
    }

    @Test fun noAnswerIsRulesUnavailableAndIsAskedAgain() = runTest {
        val rig = Rig(this)
        rig.answers -= "offlinePendingBookingOverlay"
        rig.queue!!.value = listOf(saveEntry(savePayload("n1", isCreate = true)))
        runCurrent()
        assertEquals(Live.RulesUnavailable, rig.labour)
        rig.answers["offlinePendingBookingOverlay"] = cannedPendingBookingOverlay
        rig.listener.retryAsks.tryEmit(Unit)
        runCurrent()
        assertEquals(setOf("b1", "b2", "n1"), rig.ids(rig.labour).toSet())
    }
}
