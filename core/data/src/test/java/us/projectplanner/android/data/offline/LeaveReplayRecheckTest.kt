package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LinkedRowInputs
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites

/**
 * A queued leave request is checked again before it is sent (S3): `leaveRequestCheck` over its own days and the
 * person's leave as the open session reads it, the request itself left out. A refusal ends it unsent and drops its
 * notices; a phone that cannot judge sends it, as iOS.
 */
class LeaveReplayRecheckTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    private var checkAnswer = true
    /** The records each check was given. */
    private val checked = mutableListOf<List<String?>>()
    private val engine = CannedEngine(cannedBookingRules + mapOf(
        // As the reader for the cases here: the stored dates read back as one organisation day.
        "parseHolidayDocuments" to { a ->
            JsonArray(a[0].jsonArray.map { doc ->
                val data = doc.jsonObject["data"]!!.jsonObject
                JsonObject(mapOf("id" to doc.jsonObject["id"]!!, "startDayKey" to JsonPrimitive("2026-12-17"), "endDayKey" to JsonPrimitive("2026-12-17"), "timeSlot" to (data["timeSlot"] ?: JsonNull), "status" to (data["status"] ?: JsonNull)))
            })
        },
        "leaveRecordDayKeys" to { a -> JsonArray(listOf(a[0].jsonObject["startDayKey"]!!)) },
        // As the rulebook: a pick on a day an earlier (not rejected) record covers is refused.
        "leaveRequestCheck" to { a ->
            if (!checkAnswer) JsonPrimitive("no") else {
                val input = a[0].jsonObject
                val records = input["records"]!!.jsonArray.map { it.jsonObject }
                checked += records.map { text(it["id"]) }
                val taken = records.filter { text(it["status"]) != "rejected" }.map { text(it["startDayKey"]) }.toSet()
                val clash = input["picks"]!!.jsonArray.any { text(it.jsonObject["dayKey"]) in taken }
                JsonObject(mapOf(
                    "refusal" to (if (clash) JsonPrimitive("One or more selected days already have an annual leave booking or request.") else JsonNull),
                    "warning" to JsonNull,
                ))
            }
        },
    ))
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val told = mutableListOf<Pair<String, Boolean>>()
    private val followUps = object : OutboxFollowUps {
        override fun settled(entry: OutboxEntry, confirmed: Boolean) {
            told += entry.entityId to confirmed
        }
    }
    private var records: List<JsonObject>? = emptyList()
    private val context = ReplaySessionContext()

    private fun record(id: String, status: String = "pending") = JsonObject(mapOf(
        "id" to JsonPrimitive(id), "startDayKey" to JsonPrimitive("2026-12-17"), "endDayKey" to JsonPrimitive("2026-12-17"), "status" to JsonPrimitive(status),
    ))

    private fun open(org: String = "o1", uid: String = "u1") = context.opened(object : OpenSessionReads {
        override val session = Session(
            uid = uid, email = null, organizationId = org, organizationName = "Acme", timeZone = "Europe/London",
            permissionLevel = "operative", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
        )
        override suspend fun bookingAccess(): ReplayBookingAccess? = null
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
        override suspend fun ownLeaveRecords(): List<JsonObject>? = records
    })

    private fun TestScope.replayer() = OutboxReplayer(
        store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        context = context, followUps = followUps,
    ) { 42L }

    private fun leaveEntry() = OutboxEntry(
        id = "l1",
        actionId = "annual_leave.request",
        operation = OutboxOperation.LEAVE_CREATE,
        organizationId = "o1",
        userId = "u1",
        entityId = "H-1",
        payload = Json.encodeToJsonElement(
            DocumentCreatePayload.serializer(),
            DocumentCreatePayload(
                "organizations/o1/holidayBookings/H-1",
                JsonObject(mapOf(
                    "id" to JsonPrimitive("H-1"), "startDate" to JsonPrimitive(1_797_811_200_000L), "endDate" to JsonPrimitive(1_797_811_200_000L),
                    "status" to JsonPrimitive("pending"), "timeSlot" to JsonPrimitive("AM"),
                )),
                withMetadata = true,
                serverTimeFields = listOf("createdAt", "updatedAt"),
                timestampFields = listOf("startDate", "endDate"),
                builder = "holidayRequestCreateDocument",
            ),
        ) as JsonObject,
        createdAtMs = 10L,
    )

    @Test fun aDayThatHasLeaveByNowIsRefusedUnsentAndTellsNobody() = runTest {
        open()
        records = listOf(record("H-OTHER"))
        store.enqueue(leaveEntry())
        assertEquals(ReplayReport(0, 0, 1), replayer().replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertEquals(listOf("H-1" to false), told)
    }

    @Test fun theRequestItselfIsLeftOutOfTheCheck() = runTest {
        open()
        records = listOf(record("h-1"), record("H-OLD", status = "rejected"))
        store.enqueue(leaveEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf(listOf<String?>("H-OLD")), checked)
        assertEquals("organizations/o1/holidayBookings/H-1", sink.sets.single().first)
        assertEquals(listOf("H-1" to true), told)
    }

    @Test fun withoutAnOpenSessionOfItsOrganisationItIsSentAsIOSDoes() = runTest {
        open(org = "o2")
        records = listOf(record("H-OTHER"))
        store.enqueue(leaveEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertTrue(checked.isEmpty())
        assertEquals(1, sink.sets.size)
    }

    @Test fun whenTheSessionsLeaveCannotBeReadItIsSent() = runTest {
        open()
        records = null
        store.enqueue(leaveEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(1, sink.sets.size)
    }

    @Test fun withoutACheckAnswerThePassStopsAndKeepsIt() = runTest {
        open()
        checkAnswer = false
        store.enqueue(leaveEntry())
        assertEquals(ReplayReport(0, 0, 0), replayer().replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertEquals(0, store.entries.value.single().attemptCount)
        assertTrue(told.isEmpty())
    }
}
