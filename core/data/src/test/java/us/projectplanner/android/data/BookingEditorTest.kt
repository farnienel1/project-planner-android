package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.MemoryOutboxFile
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.cannedBookingRules
import us.projectplanner.android.data.offline.deletePayload
import us.projectplanner.android.data.offline.saveEntry
import us.projectplanner.android.data.offline.savePayload
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

/*
 * The booking editor's routing (wave 3 slice 3B) with a stand-in engine (WriteFakes.kt, BookingFakes.kt) and a fake
 * sink. The canned answers copy what the packed canonical-business.js answers for the inputs used here, checked with
 * node (scratch harness): the readers' `{ ok, booking }` rows, `canWriteBooking` (admins every booking, managers the
 * jobs whose `managerIds` hold their id, operatives never), the builders' `{ set, remove }` (only changed fields, the
 * slot group together), `overtimeMultiplierWriteFields`, the reopen notice's recipients and words, and
 * `notificationCreateFields`. Two simplifications: a stored booking's fingerprint is its `fp` field (as BookingFakes),
 * and `overtimeLineReopened` answers from its `reviews` only. The real rulebook answers every wrapper on the emulator
 * (core/rulebook BookingEditRulesTest, BookingOfflineRulesTest).
 */

private fun JsonElement?.txt(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private val slotGroup = listOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved")

/** `bookingUpdateWriteFields` & co. for these inputs: changed fields only, the slot group together, null removes. */
private fun diff(before: JsonElement, next: JsonObject): JsonElement {
    val stored = before as? JsonObject ?: return JsonObject(mapOf("set" to JsonObject(emptyMap()), "remove" to JsonArray(emptyList())))
    val changed = next.keys.filter { (stored[it] ?: JsonNull) != next[it] }.toMutableSet()
    if (changed.any { it in slotGroup }) changed += next.keys.filter { it in slotGroup }
    val set = LinkedHashMap<String, JsonElement>()
    val remove = mutableListOf<JsonElement>()
    for (key in next.keys.filter { it in changed }) {
        val v = next[key]!!
        if (v is JsonNull) { if (stored.containsKey(key)) remove += JsonPrimitive(key) } else set[key] = v
    }
    return JsonObject(mapOf("set" to JsonObject(set), "remove" to JsonArray(remove)))
}

/** The readers' rows for these documents (`dateMs` from the stored `date` seconds). An `unreadable` document fails. */
private fun parsed(id: JsonElement, data: JsonObject, keys: List<String>): JsonObject? {
    if (data["unreadable"] != null) return null
    val seconds = data["date"]?.jsonObject?.get("seconds")?.jsonPrimitive?.longOrNull ?: return null
    val row = LinkedHashMap<String, JsonElement>()
    row["id"] = id
    row["dateMs"] = JsonPrimitive(seconds * 1000)
    keys.forEach { k -> data[k]?.let { row[k] = it } }
    return JsonObject(row)
}

private val labourKeys = listOf("operativeId", "projectId", "timeSlot", "workStartTime", "workEndTime", "isBreakRemoved", "status", "otMultiplierOverride")
private val managerKeys = listOf("userId", "locationType", "locationId", "timeSlot", "workStartTime", "workEndTime", "isBreakRemoved", "otMultiplierOverride")

private fun may(a: JsonArray): JsonElement {
    val viewer = a[0].jsonObject
    val booking = a[1].jsonObject
    val role = viewer["role"]!!.jsonObject
    val uid = viewer["uid"].txt()
    if (role["isOperativeMode"]?.jsonPrimitive?.booleanOrNull == true) return JsonPrimitive(false)
    if (role["isAdmin"]?.jsonPrimitive?.booleanOrNull == true) return JsonPrimitive(true)
    if (role["isManager"]?.jsonPrimitive?.booleanOrNull != true) return JsonPrimitive(false)
    val ownPlace = booking["collection"].txt() == "managerSiteBookings" &&
        booking["locationType"].txt() !in setOf("project", "small_work")
    if (ownPlace) return JsonPrimitive(booking["userId"].txt() == uid)
    val job = a[2] as? JsonObject ?: return JsonPrimitive(false)
    return JsonPrimitive(job["managerIds"]!!.jsonArray.any { it.txt() == uid })
}

internal val cannedEditRules: Map<String, (JsonArray) -> JsonElement> = cannedBookingRules + mapOf(
    "parseBookingDocument" to { a ->
        parsed(a[0], a[1].jsonObject, labourKeys)?.let { JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to it)) }
            ?: JsonObject(mapOf("ok" to JsonPrimitive(false)))
    },
    "parseManagerSiteBookingDocument" to { a ->
        parsed(a[0], a[1].jsonObject, managerKeys)?.let { JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to it)) }
            ?: JsonObject(mapOf("ok" to JsonPrimitive(false)))
    },
    "parseSubcontractorBookingDocument" to { a -> parsed(a[0], a[1].jsonObject, listOf("projectId", "timeSlot", "workStartTime", "workEndTime")) ?: JsonNull },
    "canWriteBooking" to { a -> may(a) },
    "canDeleteBooking" to { a -> may(a) },
    "bookingRemoveAction" to { a -> JsonPrimitive(if ((may(a) as JsonPrimitive).booleanOrNull == true) "delete" else "none") },
    "bookingUpdateWriteFields" to { a -> diff(a[0], a[1].jsonObject) },
    "managerSiteBookingUpdateWriteFields" to { a -> diff(a[0], a[1].jsonObject) },
    "subcontractorBookingWriteFields" to { a -> diff(a[0], a[1].jsonObject) },
    "BOOKING_SLOT_WRITE_GROUP" to { _ -> JsonArray(slotGroup.map(::JsonPrimitive)) },
    // As web payeOvertime.ts: null → the organisation's rate (removed when one is stored); the same rate → nothing.
    "overtimeMultiplierWriteFields" to { a ->
        val stored = (a[0] as? JsonPrimitive)?.doubleOrNull
        val next = (a[1] as? JsonPrimitive)?.doubleOrNull
        val empty = JsonArray(emptyList())
        when {
            next == null -> JsonObject(mapOf("set" to JsonObject(emptyMap()), "remove" to if (stored != null) JsonArray(listOf(JsonPrimitive("otMultiplierOverride"))) else empty))
            stored == next -> JsonObject(mapOf("set" to JsonObject(emptyMap()), "remove" to empty))
            else -> JsonObject(mapOf("set" to JsonObject(mapOf("otMultiplierOverride" to JsonPrimitive(next))), "remove" to empty))
        }
    },
    "bookingDeleteFingerprint" to { a -> a[0].jsonObject["fp"] ?: JsonPrimitive("") },
    "bookingDeleteSignedTimesheetWarning" to { a ->
        val day = a[0].jsonPrimitive.content
        val signed = a[1].jsonArray.map { it.jsonObject }.any { s ->
            s["signed"]?.jsonPrimitive?.booleanOrNull == true && day >= s["startDayKey"].txt()!! && day <= s["endDayKey"].txt()!!
        }
        if (signed) JsonPrimitive("This day is on a signed timesheet.") else JsonNull
    },
    // Midnight UTC in November is the same day in London.
    "dayKeyInOrganizationZone" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.take(10)) },
    "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
    // Notice rules for this roster: op1 (PAYE, line manager lm1), lm1, m1 (the actor).
    "notificationRecipientAccountId" to { a -> if (a[0].jsonPrimitive.content in setOf("op1", "row-op1")) JsonPrimitive("op1") else JsonNull },
    "isPayeAccount" to { a -> JsonPrimitive(a[0].jsonObject["employmentType"].txt()?.lowercase() == "paye") },
    "overtimeLineReopened" to { a ->
        val input = a[0].jsonObject
        val id = input["before"]!!.jsonObject["id"].txt()
        val review = (input["reviews"] as? JsonArray)?.map { it.jsonObject }?.firstOrNull { it["bookingId"].txt() == id }
        JsonObject(mapOf("reopened" to JsonPrimitive(review != null), "returned" to JsonPrimitive(review?.get("requestId").txt() != null)))
    },
    "overtimeReopenedRecipients" to { a ->
        val input = a[0].jsonObject
        val ids = listOf("op1") + if (input["returned"]!!.jsonPrimitive.booleanOrNull == true) listOf("lm1") else emptyList()
        JsonArray(ids.filter { it != input["actor"].txt() }.map(::JsonPrimitive))
    },
    "overtimeReopenedMessage" to { a ->
        val input = a[0].jsonObject
        val job = input["jobNumber"].txt()?.let { " ($it)" } ?: ""
        val message = if (input["forLineManager"]!!.jsonPrimitive.booleanOrNull == true) {
            "${input["personName"].txt()}'s booking on Tue 24 Nov$job changed after you returned their overtime. They need to check it and send it again."
        } else {
            "Your booking on Tue 24 Nov$job changed. Check that overtime line and send it again."
        }
        JsonObject(mapOf("title" to JsonPrimitive("Overtime line reopened"), "message" to JsonPrimitive(message)))
    },
    "notificationRelatedId" to { a -> a[1].jsonObject["bookingId"] ?: JsonNull },
    "SCHEDULED_NOTIFICATION_TYPES" to { _ ->
        JsonArray(listOf("deadline_reminder", "deadline_due", "timesheet_submission_reminder").map(::JsonPrimitive))
    },
    "notificationCreateFields" to { a ->
        val input = a[0].jsonObject
        if (a[1] !is JsonNull) JsonNull else JsonObject(mapOf("set" to JsonObject(mapOf(
            "organizationId" to input["organizationId"]!!,
            "type" to input["type"]!!,
            "title" to input["title"]!!,
            "message" to input["message"]!!,
            "userId" to input["userId"]!!,
            "relatedId" to (input["relatedId"] ?: JsonNull),
            "requiresPermission" to JsonNull,
            "deepLinkUserId" to (input["deepLinkUserId"] ?: JsonNull),
            "isRead" to JsonPrimitive(false),
            "createdAt" to input["serverTimestamp"]!!,
            "actorUserId" to input["actorUserId"]!!,
            "dayKey" to input["dayKey"]!!,
        ))))
    },
)

class BookingEditorTest {
    private val engine = CannedEngine(cannedEditRules)
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val session = Session(
        uid = "m1", email = "m1@x.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private var ids = 0

    private fun TestScope.editor(e: CannedEngine = engine) = BookingEditor(
        e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), store, online, backgroundScope,
        inFlightWaitMillis = 3_000, now = { 7L }, newId = { "q${ids++}" }, newNotificationId = { "N${ids++}" },
    )

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })
    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it) })
        else -> error("unsupported $v")
    }

    private val manager = obj(
        "role" to obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to true, "isOperativeMode" to false),
        "uid" to "m1", "ids" to listOf("m1"),
    )
    private val operative = obj(
        "role" to obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to false, "isOperativeMode" to true),
        "uid" to "op1", "ids" to listOf("op1"),
    )
    private val myJob = obj("managerIds" to listOf("m1"))
    private val otherJob = obj("managerIds" to listOf("m2"))
    private val mine = BookingAccess(manager, myJob, emptyList())

    private fun labour(fp: String = "fp1", rate: Double? = null) = EditableBooking("bookings", "b1", obj(
        "operativeId" to "op1", "projectId" to "job1", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0),
        "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00", "isBreakRemoved" to false,
        "status" to "Confirmed", "otMultiplierOverride" to rate, "fp" to fp,
    ))

    private val times = obj("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:00", "workEndTime" to "17:00", "isBreakRemoved" to false)

    // MARK: - Who may

    @Test fun aRefusedEditWritesAndQueuesNothing() = runTest {
        val e = editor()
        assertEquals(BookingEditResult.NotAllowed, e.saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times))
        assertEquals(BookingEditResult.NotAllowed, e.saveEdit(session, BookingAccess(operative, myJob, emptyList()), labour(), times))
        online.value = false
        assertEquals(BookingEditResult.NotAllowed, e.saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times))
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun anEditMovingTheBookingToAJobTheViewerDoesNotManageIsRefused() = runTest {
        val move = obj("projectId" to "job2")
        assertEquals(
            BookingEditResult.NotAllowed,
            editor().saveEdit(session, BookingAccess(manager, myJob, emptyList(), movedToJob = otherJob), labour(), move),
        )
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRefusedDeleteWritesAndQueuesNothing() = runTest {
        val e = editor()
        assertEquals(BookingEditResult.NotAllowed, e.delete(session, BookingAccess(manager, otherJob, emptyList()), labour()))
        online.value = false
        assertEquals(BookingEditResult.NotAllowed, e.delete(session, BookingAccess(manager, otherJob, emptyList()), labour()))
        assertTrue(sink.committed.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun theRemoveControlIsTheRulebooks() = runTest {
        val e = editor()
        assertEquals("delete", e.removeAction(mine, labour(), "Europe/London"))
        assertEquals("none", e.removeAction(BookingAccess(manager, otherJob, emptyList()), labour(), "Europe/London"))
        assertEquals(true, e.mayEdit(mine, labour(), "Europe/London"))
    }

    // MARK: - No answer

    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        val noBuilder = editor(CannedEngine(cannedEditRules - "bookingUpdateWriteFields"))
        assertEquals(BookingEditResult.RulesUnavailable, noBuilder.saveEdit(session, mine, labour(), times))
        val noPermission = editor(CannedEngine(cannedEditRules - "canWriteBooking"))
        assertEquals(BookingEditResult.RulesUnavailable, noPermission.saveEdit(session, mine, labour(), times))
        val noReader = editor(CannedEngine(cannedEditRules - "parseBookingDocument"))
        assertEquals(BookingEditResult.RulesUnavailable, noReader.saveEdit(session, mine, labour(), times))
        assertEquals(BookingEditResult.RulesUnavailable, noReader.delete(session, mine, labour()))
        assertNull(noReader.removeAction(mine, labour(), "Europe/London"))
        val noTombstone = editor(CannedEngine(cannedEditRules - "bookingTombstoneWriteFields"))
        assertEquals(BookingEditResult.RulesUnavailable, noTombstone.delete(session, mine, labour()))
        online.value = false
        val noFingerprint = editor(CannedEngine(cannedEditRules - "bookingDeleteFingerprint"))
        assertEquals(BookingEditResult.RulesUnavailable, noFingerprint.saveEdit(session, mine, labour(), times))
        assertEquals(BookingEditResult.RulesUnavailable, noFingerprint.delete(session, mine, labour()))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aBookingItsReaderRejectsIsNotWritten() = runTest {
        val broken = EditableBooking("bookings", "b1", obj("unreadable" to true))
        assertEquals(BookingEditResult.Unreadable, editor().saveEdit(session, mine, broken, times))
        assertTrue(sink.written.isEmpty())
    }

    // MARK: - Edit online

    @Test fun anOnlineEditSendsExactlyTheBuildersFieldsWithMetadata() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, labour(), times))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/bookings/b1", path)
        assertEquals(
            mapOf(
                "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:00", "workEndTime" to "17:00", "isBreakRemoved" to false,
                "updatedBy" to "m1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
        // The builder had the stored booking as `before` and only the changed fields as `next`.
        assertTrue("bookingUpdateWriteFields" in engine.calls)
    }

    @Test fun theOvertimeRateRidesOnTheSameWrite() = runTest {
        val result = editor().saveEdit(session, mine, labour(rate = 1.5), obj(), rate = OvertimeRateChoice(2.0))
        assertEquals(BookingEditResult.Confirmed, result)
        assertEquals(2.0, sink.written.single().second["otMultiplierOverride"])
        // Back to the organisation's rate: the stored override is removed.
        editor().saveEdit(session, mine, labour(rate = 1.5), obj(), rate = OvertimeRateChoice(null))
        assertEquals("DELETE", sink.written.last().second["otMultiplierOverride"])
    }

    @Test fun anUnchangedEditWritesNothing() = runTest {
        val same = obj("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00", "isBreakRemoved" to false)
        assertEquals(BookingEditResult.NothingToSave, editor().saveEdit(session, mine, labour(), same))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditCarryingADateAsAnInstantWaitsForP51() = runTest {
        val moved = obj("date" to obj("seconds" to 1795564800L, "nanoseconds" to 0))
        val result = editor().saveEdit(session, mine, labour(), moved)
        assertTrue(result is BookingEditResult.WaitsForUpdate)
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aManagerBookingTakesTimesAndBreakOnlyUntilP52() = runTest {
        val own = EditableBooking("managerSiteBookings", "s1", obj(
            "userId" to "m1", "locationType" to "office", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0),
            "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00", "isBreakRemoved" to false,
        ))
        val access = BookingAccess(manager, null, emptyList())
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, access, own, times))
        assertEquals("organizations/o1/managerSiteBookings/s1", sink.written.single().first)
        assertTrue(editor().saveEdit(session, access, own, obj("locationType" to "home")) is BookingEditResult.WaitsForUpdate)
        assertEquals(1, sink.written.size)
    }

    @Test fun aBookingDeletedElsewhereIsRefusedWithTheRulebooksText() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("not-found"))
        assertEquals(
            BookingEditResult.Refused("This was deleted on another device."),
            editor().saveEdit(session, mine, labour(), times),
        )
    }

    // MARK: - Edit offline

    @Test fun anOfflineEditIsQueuedWithItsBaseline() = runTest {
        online.value = false
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, labour(fp = "fp-synced"), times))
        assertTrue(sink.written.isEmpty())
        val entry = store.entries.value.single()
        assertEquals(OutboxOperation.BOOKING_SAVE, entry.operation)
        assertEquals("booking.edit", entry.actionId)
        assertEquals("m1", entry.userId)
        val payload = entry.savePayload()
        assertFalse(payload.isCreate)
        assertEquals("b1", payload.documentId)
        assertEquals(setOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), payload.set.keys)
        assertEquals("fp-synced", payload.baselineFingerprint)
        assertEquals("Europe/London", payload.timeZone)
        assertEquals(labour(fp = "fp-synced").stored, payload.previous)
    }

    @Test fun anOnlineEditOfABookingWithAQueuedChangeGoesAfterIt() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "b1", set = mapOf("notes" to "x")), id = "older").copy(userId = "m1"))
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, labour(), times))
        assertTrue(sink.written.isEmpty())
        // The two edits joined into the older entry (RULEBOOK §2), so the order is kept.
        assertEquals(setOf("notes", "timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), store.entries.value.single().savePayload().set.keys)
    }

    @Test fun aSubcontractorEditIsOnlineOnly() = runTest {
        online.value = false
        val sub = EditableBooking("subcontractorBookings", "c1", obj(
            "projectId" to "job1", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0), "timeSlot" to "CUSTOM_HOURS",
        ))
        assertEquals(
            BookingEditResult.OnlineOnly("Connect to the internet to change this"),
            editor().saveEdit(session, mine, sub, times),
        )
        assertTrue(store.entries.value.isEmpty())
        online.value = true
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, sub, times))
        assertEquals("organizations/o1/subcontractorBookings/c1", sink.written.single().first)
    }

    // MARK: - Delete

    @Test fun anOnlineDeleteWritesTheDeleteAndItsTombstoneTogether() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().delete(session, mine, labour()))
        val writes = sink.committed.single()
        assertEquals("organizations/o1/bookings/b1" to null, writes[0])
        assertEquals("organizations/o1/deletedBookings/b1", writes[1].first)
        // Only the tombstone's fields and the server `deletedAt`: no write metadata (RULEBOOK §2).
        assertEquals(
            mapOf("bookingId" to "b1", "collection" to "bookings", "deletedBy" to "m1", "deletedFrom" to "android", "deletedAt" to "SERVER_TIME"),
            writes[1].second,
        )
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun anOnlineDeleteThatLosesTheConnectionIsQueued() = runTest {
        sink.transactionErrors.addLast(Refusal("unavailable"))
        assertEquals(BookingEditResult.Queued, editor().delete(session, mine, labour()))
        assertEquals(OutboxOperation.BOOKING_DELETE, store.entries.value.single().operation)
    }

    @Test fun anOfflineDeleteIsQueuedWithItsFingerprint() = runTest {
        online.value = false
        assertEquals(BookingEditResult.Queued, editor().delete(session, mine, labour(fp = "fp-synced")))
        assertTrue(sink.committed.isEmpty())
        val entry = store.entries.value.single()
        assertEquals(OutboxOperation.BOOKING_DELETE, entry.operation)
        assertEquals("booking.delete", entry.actionId)
        assertEquals("fp-synced", entry.deletePayload().fingerprint)
    }

    @Test fun deletingABookingCreatedOfflineSendsNothing() = runTest {
        online.value = false
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "b1", isCreate = true)).copy(userId = "m1"))
        assertEquals(BookingEditResult.DroppedLocal, editor().delete(session, mine, labour()))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aSubcontractorDeleteIsOnlineOnly() = runTest {
        online.value = false
        val sub = EditableBooking("subcontractorBookings", "c1", obj(
            "projectId" to "job1", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0),
        ))
        assertEquals(BookingEditResult.OnlineOnly("Connect to the internet to change this"), editor().delete(session, mine, sub))
        assertTrue(store.entries.value.isEmpty())
        online.value = true
        assertEquals(BookingEditResult.Confirmed, editor().delete(session, mine, sub))
        assertEquals("organizations/o1/subcontractorBookings/c1" to null, sink.committed.single()[0])
    }

    @Test fun anOfflineDeleteWaitsForAReplayOfTheSameBookingInFlight() = runTest {
        online.value = false
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "b1", baseline = "fp-old"), id = "sending").copy(userId = "m1"))
        assertTrue(store.claim("sending") != null)
        assertTrue(store.bookingInFlight("bookings", "B1"))
        val e = editor()
        val delete = async { e.delete(session, mine, labour(fp = "fp-now")) }
        testScheduler.runCurrent()
        assertFalse(delete.isCompleted)
        // The replay finishes and leaves the queue: then the delete is queued.
        store.remove("sending")
        store.release("sending")
        testScheduler.runCurrent()
        assertEquals(BookingEditResult.Queued, delete.await())
        assertEquals("fp-now", store.entries.value.single().deletePayload().fingerprint)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun theWaitForAReplayInFlightIsBounded() = runTest {
        online.value = false
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "b1"), id = "stuck").copy(userId = "m1"))
        store.claim("stuck")
        val e = editor()
        val delete = async { e.delete(session, mine, labour()) }
        testScheduler.advanceTimeBy(2_999)
        testScheduler.runCurrent()
        assertFalse(delete.isCompleted)
        testScheduler.advanceTimeBy(2)
        testScheduler.runCurrent()
        assertEquals(BookingEditResult.Queued, delete.await())
        // The entry being sent is never taken by the delete; it stays, the delete after it.
        assertEquals(listOf(OutboxOperation.BOOKING_SAVE, OutboxOperation.BOOKING_DELETE), store.entries.value.map { it.operation })
    }

    @Test fun theSignedTimesheetWarningIsTheRulebooks() = runTest {
        val sheets = listOf(obj("startDayKey" to "2026-11-23", "endDayKey" to "2026-11-29", "signed" to true))
        assertEquals("This day is on a signed timesheet.", editor().deleteWarning(labour(), "Europe/London", sheets)?.value)
        assertNull(editor().deleteWarning(labour(), "Europe/London", emptyList())!!.value)
    }

    // MARK: - Notices

    private val roster = listOf(
        obj("id" to "op1", "email" to "op1@x.test", "employmentType" to "PAYE", "assignedManagerUserIds" to listOf("lm1")),
        obj("id" to "lm1", "email" to "lm1@x.test", "employmentType" to "PAYE"),
        obj("id" to "m1", "email" to "m1@x.test"),
    )

    private fun notices(returned: Boolean = true) = OvertimeNoticeInputs(
        organization = obj("country" to "GB"),
        roster = roster,
        operatives = emptyList(),
        jobNumber = "J-1",
        jobName = "Station Road",
        personName = { if (it == "op1") "Ann Op" else null },
        overtimeRecords = { OvertimeRecords(listOf(obj("bookingId" to "b1", "requestId" to if (returned) "r1" else null)), emptyList()) },
    )

    @Test fun aReopenedLineTellsThePersonAndTheirLineManager() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, labour(), times, notices = notices()))
        testScheduler.runCurrent()
        val rows = sink.sets.filter { it.first.startsWith("organizations/o1/notifications/") }
        assertEquals(2, rows.size)
        rows.forEach { (_, _, merge) -> assertFalse(merge) }
        val person = rows.single { it.second["userId"] == "op1" }.second
        assertEquals(
            mapOf(
                "organizationId" to "o1", "type" to "overtime_request_reviewed", "title" to "Overtime line reopened",
                "message" to "Your booking on Tue 24 Nov (J-1) changed. Check that overtime line and send it again.",
                "userId" to "op1", "relatedId" to "b1", "requiresPermission" to null, "deepLinkUserId" to null,
                "isRead" to false, "actorUserId" to "m1", "dayKey" to "2026-11-24", "createdAt" to "SERVER_TIME",
            ),
            person,
        )
        val lineManager = rows.single { it.second["userId"] == "lm1" }.second
        assertEquals("overtime_request_submitted", lineManager["type"])
        assertEquals("op1", lineManager["deepLinkUserId"])
        assertTrue((lineManager["message"] as String).startsWith("Ann Op's booking"))
        // Inbox rows carry no write metadata (RULEBOOK §13).
        assertFalse("updatedFrom" in person)
    }

    @Test fun aLineNotReopenedSendsNothing() = runTest {
        val quiet = OvertimeNoticeInputs(
            obj(), roster, emptyList(), null, null, { null }, { OvertimeRecords(emptyList(), emptyList()) },
        )
        editor().saveEdit(session, mine, labour(), times, notices = quiet)
        testScheduler.runCurrent()
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun aRefusedOrQueuedEditSendsNoNotice() = runTest {
        editor().saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times, notices = notices())
        online.value = false
        editor().saveEdit(session, mine, labour(), times, notices = notices())
        testScheduler.runCurrent()
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun anOnlineDeleteTellsThePersonOnly() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().delete(session, mine, labour(), notices = notices(returned = false)))
        testScheduler.runCurrent()
        val rows = sink.sets.filter { it.first.startsWith("organizations/o1/notifications/") }
        assertEquals(listOf("op1"), rows.map { it.second["userId"] })
    }
}
