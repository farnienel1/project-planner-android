package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.SessionListsReplayReads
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
 * slot group together), `overtimeMultiplierWriteFields` / `overtimeMultiplierValidationError` and `bookingJobId`. One
 * simplification: `bookingDeleteFingerprint` joins only the collection, slot and times (the real one reads every
 * editable field), so a fingerprint changes when the times do. The real rulebook answers every wrapper on the emulator
 * (core/rulebook BookingEditRulesTest, BookingOfflineRulesTest).
 */

/** The rulebook's words for a booking that is not this person's to change (1.187.0). */
private const val NOT_MANAGED = "You can only change bookings on jobs you manage."
private const val ONLY_MANAGERS = "Only admins and the job's managers can change bookings."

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
    "BOOKING_JOB_NOT_MANAGED_MESSAGE" to { _ -> JsonPrimitive(NOT_MANAGED) },
    "BOOKING_ADMINS_AND_MANAGERS_ONLY_MESSAGE" to { _ -> JsonPrimitive(ONLY_MANAGERS) },
    // staffAccess.ts `isStaffAccount`.
    "isStaffAccount" to { a ->
        fun on(name: String) = a[0].jsonObject.getValue(name).jsonPrimitive.booleanOrNull == true
        JsonPrimitive(!on("isOperativeMode") && (on("isSuperAdmin") || on("isAdmin") || on("isManager")))
    },
    "canWriteBooking" to { a -> may(a) },
    "canDeleteBooking" to { a -> may(a) },
    "bookingRemoveAction" to { a -> JsonPrimitive(if ((may(a) as JsonPrimitive).booleanOrNull == true) "delete" else "none") },
    "bookingUpdateWriteFields" to { a -> diff(a[0], a[1].jsonObject) },
    "bookingLeaveGroupWriteFields" to { a ->
        val grouped = !a[0].jsonObject["bookingGroupId"].txt().isNullOrBlank()
        JsonObject(mapOf("set" to JsonObject(emptyMap()), "remove" to JsonArray(if (grouped) listOf(JsonPrimitive("bookingGroupId")) else emptyList())))
    },
    "managerSiteBookingUpdateWriteFields" to { a -> diff(a[0], a[1].jsonObject) },
    "subcontractorBookingWriteFields" to { a -> diff(a[0], a[1].jsonObject) },
    "BOOKING_SLOT_WRITE_GROUP" to { _ -> JsonArray(slotGroup.map(::JsonPrimitive)) },
    "MANAGER_SITE_BOOKING_LOCATION_WRITE_GROUP" to { _ -> JsonArray(listOf("locationType", "locationId", "customLocationName", "jobCollection").map(::JsonPrimitive)) },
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
    // bookings.ts: the one list that has the id; in neither, or in both, it is not known.
    "jobCollectionForJobId" to { a ->
        fun inList(kind: String) = a[1].jsonObject.getValue(kind).jsonArray.any { it.txt() == a[0].txt() }
        when {
            inList("projects") == inList("smallWorks") -> JsonNull
            else -> JsonPrimitive(if (inList("projects")) "projects" else "smallWorks")
        }
    },
    // bookings.ts: the job's collection as given, a manager booking's from its place when none is; `{}` when unknown or no job.
    "bookingJobCollectionFields" to { a ->
        val b = a[0].jsonObject
        val place = b["locationType"].txt()
        val given = b["jobCollection"].txt()?.takeIf { it == "projects" || it == "smallWorks" }
        val kind = if (b["collection"].txt() != "managerSiteBookings") given
        else if (place == "project" || place == "small_work") given ?: if (place == "project") "projects" else "smallWorks"
        else null
        JsonObject(kind?.let { mapOf("jobCollection" to JsonPrimitive(it)) }.orEmpty())
    },
    // Content, not a label: a copy with other times has another fingerprint.
    "bookingDeleteFingerprint" to { a ->
        val b = a[0].jsonObject
        JsonPrimitive(listOf("collection", "timeSlot", "workStartTime", "workEndTime").joinToString("|") { b[it].txt().orEmpty() })
    },
    // As web: a manager booking names a job only at a project or small work; every other booking its `projectId`.
    "bookingJobId" to { a ->
        val b = a[0].jsonObject
        val id = if (b["collection"].txt() == "managerSiteBookings") {
            b["locationId"].txt()?.takeIf { b["locationType"].txt() in setOf("project", "small_work") }
        } else b["projectId"].txt()
        id?.takeIf { it.isNotBlank() }?.let(::JsonPrimitive) ?: JsonNull
    },
    // 1 to 3 in steps of 0.25 (`OVERTIME_MULTIPLIER_MESSAGE`); null is the organisation's rate.
    "overtimeMultiplierValidationError" to { a ->
        val n = (a[0] as? JsonPrimitive)?.doubleOrNull
        if (n == null || (n in 1.0..3.0 && (n * 4) % 1.0 == 0.0)) JsonNull
        else JsonPrimitive("Choose an overtime rate from 1 to 3 in steps of 0.25.")
    },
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

    /** Each "Booking cancelled" the editor asked for. */
    private val cancelled = mutableListOf<CancelledBooking>()

    /** Each booking change the editor told the overtime reopen notice of. */
    private val reopened = mutableListOf<ChangedBooking>()

    private fun editor(e: CannedEngine = engine, queue: OutboxStore = store) = BookingEditor(
        e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), queue, online,
        inFlightWaitMillis = 3_000, now = { 7L }, newId = { "q${ids++}" },
        cancelled = { cancelled += it },
        reopened = { reopened += it.copy(changeId = "") },
        loadedJobs = { loaded },
        lateRefusal = { asker, about -> refusedLate += asker.uid to about },
    )

    /** Each late refusal: who had saved, and which booking it was about. */
    private val refusedLate = mutableListOf<Pair<String, String>>()

    /** The jobs the open session has loaded; null: none yet. */
    private var loaded: ReplayBookingAccess? = null

    private fun loadedJobs(projects: List<String> = emptyList(), smallWorks: List<String> = emptyList(), twins: List<String> = emptyList()): ReplayBookingAccess {
        fun of(kind: String, ids: List<String>) = ids.map { obj("id" to it, "collection" to kind) }
        return ReplayBookingAccess(manager, of("projects", projects) + of("smallWorks", smallWorks), emptyList(), of("smallWorks", twins))
    }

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

    private fun labour(start: String = "07:30", rate: Double? = null) = EditableBooking("bookings", "b1", obj(
        "operativeId" to "op1", "projectId" to "job1", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0),
        "timeSlot" to "CUSTOM_HOURS", "workStartTime" to start, "workEndTime" to "16:00", "isBreakRemoved" to false,
        "status" to "Confirmed", "otMultiplierOverride" to rate,
    ))

    /** The canned `bookingDeleteFingerprint` of a labour booking with these times. */
    private fun fingerprint(start: String = "07:30", end: String = "16:00") = "bookings|CUSTOM_HOURS|$start|$end"

    private val times = obj("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:00", "workEndTime" to "17:00", "isBreakRemoved" to false)

    // MARK: - Who may

    /** 1.187.0: a manager is told the job is not theirs, anybody else that only admins and the job's managers may; without the words it is still a refusal. */
    @Test fun aRefusedChangeSaysWhy() = runTest {
        assertEquals("You can only change bookings on jobs you manage.", (editor().saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times) as BookingEditResult.NotAllowed).message)
        val silent = editor(CannedEngine(cannedEditRules - "BOOKING_JOB_NOT_MANAGED_MESSAGE"))
        assertEquals(BookingEditResult.NotAllowed(null), silent.saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times))
        assertEquals(BookingEditResult.NotAllowed(null), silent.delete(session, BookingAccess(manager, otherJob, emptyList()), labour()))
        // Whose account changes bookings is the rulebook's answer (`isStaffAccount`), never read off the role here.
        val asked = mutableListOf<JsonArray>()
        val told = editor(CannedEngine(cannedEditRules + ("isStaffAccount" to { a: JsonArray -> asked.add(a); JsonPrimitive(false) })))
        assertEquals(BookingEditResult.NotAllowed(ONLY_MANAGERS), told.saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times))
        assertEquals(listOf(JsonArray(listOf(manager.getValue("role")))), asked)
        val unanswered = editor(CannedEngine(cannedEditRules - "isStaffAccount"))
        assertEquals(BookingEditResult.NotAllowed(null), unanswered.saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times))
        assertTrue(sink.written.isEmpty() && store.entries.value.isEmpty())
    }

    @Test fun aRefusedEditWritesAndQueuesNothing() = runTest {
        val e = editor()
        assertEquals(BookingEditResult.NotAllowed(NOT_MANAGED), e.saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times))
        assertEquals(BookingEditResult.NotAllowed(ONLY_MANAGERS), e.saveEdit(session, BookingAccess(operative, myJob, emptyList()), labour(), times))
        online.value = false
        assertEquals(BookingEditResult.NotAllowed(NOT_MANAGED), e.saveEdit(session, BookingAccess(manager, otherJob, emptyList()), labour(), times))
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun anEditMovingTheBookingToAJobTheViewerDoesNotManageIsRefused() = runTest {
        val move = obj("projectId" to "job2")
        assertEquals(
            BookingEditResult.NotAllowed(NOT_MANAGED),
            editor().saveEdit(session, BookingAccess(manager, myJob, emptyList(), movedToJob = otherJob), labour(), move),
        )
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditMovingTheJobWithoutTheNewJobIsACallerError() = runTest {
        val result = editor().saveEdit(session, mine, labour(), obj("projectId" to "job2"))
        assertTrue(result is BookingEditResult.CallerError)
        // Naming the same job is not a move.
        assertEquals(BookingEditResult.NothingToSave, editor().saveEdit(session, mine, labour(), obj("projectId" to "job1")))
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aRefusedDeleteWritesAndQueuesNothing() = runTest {
        val e = editor()
        assertEquals(BookingEditResult.NotAllowed(NOT_MANAGED), e.delete(session, BookingAccess(manager, otherJob, emptyList()), labour()))
        online.value = false
        assertEquals(BookingEditResult.NotAllowed(NOT_MANAGED), e.delete(session, BookingAccess(manager, otherJob, emptyList()), labour()))
        assertTrue(sink.committed.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    /** A change that runs on once its page is left: another account's now, so it is neither sent nor put in their queue. */
    @Test fun aChangeIsNotSavedOrQueuedOnceAnotherAccountIsSignedIn() = runTest {
        var signedIn: String? = "m1"
        val e = BookingEditor(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), store, online, now = { 7L }, signedInUid = { signedIn })
        for (now in listOf("m2", null)) for (connected in listOf(true, false)) {
            signedIn = now
            online.value = connected
            assertEquals(BookingEditResult.AccountChanged, e.saveEdit(session, mine, labour(), times))
            assertEquals(BookingEditResult.AccountChanged, e.delete(session, mine, labour()))
        }
        assertTrue(sink.written.isEmpty() && sink.committed.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        signedIn = "m1"
        assertEquals("their own, still waiting offline", BookingEditResult.Queued, e.saveEdit(session, mine, labour(), times))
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
        val fullDay = JsonObject(times + mapOf("timeSlot" to JsonPrimitive("FULL DAY"), "workStartTime" to JsonNull, "workEndTime" to JsonNull))
        loaded = loadedJobs(projects = listOf("job1"))
        for (rule in listOf("BOOKING_SLOT_WRITE_GROUP", "bookingJobCollectionFields", "jobCollectionForJobId")) {
            assertEquals(rule, BookingEditResult.RulesUnavailable, editor(CannedEngine(cannedEditRules - rule)).saveEdit(session, mine, labour(), fullDay))
        }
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

    /**
     * Opened as a Full day with no times, while a colleague saves 12:00-18:00: the break turned off writes the Full day the
     * form shows, so the colleague's times go too. The rulebook's builder names no field this phone's copy never had.
     */
    @Test fun hoursTheFormDoesNotShowAreTakenAwayThoughThisPhoneNeverHadThem() = runTest {
        val fullDay = labour().let { it.copy(stored = JsonObject(it.stored - "workStartTime" - "workEndTime" + ("timeSlot" to JsonPrimitive("FULL DAY")))) }
        val next = obj("timeSlot" to "FULL DAY", "workStartTime" to null, "workEndTime" to null, "isBreakRemoved" to true)
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, fullDay, next))
        val fields = sink.written.single().second
        assertEquals(listOf("FULL DAY", "DELETE", "DELETE", true), slotGroup.map { fields[it] })
        // The overtime notice has the booking as it was and as it is.
        assertEquals(fullDay.stored to JsonObject(fullDay.stored + ("isBreakRemoved" to JsonPrimitive(true))), reopened.single().let { it.before to it.after })
        // The same hours again: nothing to save, so nothing is taken away.
        assertEquals(BookingEditResult.NothingToSave, editor().saveEdit(session, mine, fullDay, JsonObject(next + ("isBreakRemoved" to JsonPrimitive(false)))))
        // Only the rate: the hours are left alone.
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, fullDay, obj(), rate = OvertimeRateChoice(2.0)))
        assertTrue(sink.written.last().second.keys.none { it in slotGroup })
    }

    // MARK: - The job's collection (RULEBOOK §17: "written on create and edit by both apps")

    @Test fun anEditGivesABookingFromBeforeItsJobsCollection() = runTest {
        loaded = loadedJobs(projects = listOf("job2"), smallWorks = listOf("job1"))
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, labour(), times))
        assertEquals("smallWorks" to "07:00", sink.written.single().second.let { it["jobCollection"] to it["workStartTime"] })
        // Waiting to be sent, the same.
        online.value = false
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, labour(), times))
        assertEquals(JsonPrimitive("smallWorks"), store.entries.value.single().savePayload().set["jobCollection"])
    }

    /**
     * One id stored as a project and as a small work (older iPhone builds made such pairs): which of the two an old booking is on
     * is not known, so none is guessed, also for an admin whose page has the project. With "projects" on it the small work's
     * manager could no longer change it. A manager's own booking says it by its place. The same before the jobs are loaded.
     */
    @Test fun aJobStoredInBothCollectionsIsNeverGuessed() = runTest {
        val admin = obj("role" to obj("isSuperAdmin" to false, "isAdmin" to true, "isManager" to false, "isOperativeMode" to false), "uid" to "m1", "ids" to listOf("m1"))
        val project = BookingAccess(admin, obj("id" to "job1", "collection" to "projects", "managerIds" to listOf("m2")), emptyList())
        for (jobs in listOf(loadedJobs(projects = listOf("job1"), twins = listOf("job1")), null)) {
            loaded = jobs
            assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, project, labour(), times))
            assertFalse("jobCollection" in sink.written.last().second)
            assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, project, own("small_work"), times))
            assertEquals("smallWorks", sink.written.last().second["jobCollection"])
        }
    }

    /** The small works that could not be read are not "none": a job seen among the projects may be stored there too. */
    @Test fun aJobsListThatFailedSaysNothingOfAJobsKind() = runTest {
        val viewer = ViewerState.Ready(ReadViewer(manager, emptyList(), null, enforcedReads = false, operativeOwnLeave = false))
        val project = obj("id" to "job1", "collection" to "projects", "managerIds" to listOf("m1"))
        suspend fun saved(failed: Int): Any? {
            val jobs = Live.Rows(listOf(project), fromCache = failed > 0, failedSources = failed)
            val managers = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
            loaded = SessionListsReplayReads(session, flowOf(viewer), flowOf(jobs), flowOf(managers), { flowOf(AccountLoad.RulesUnavailable) }).bookingAccess()
            assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, labour(), times))
            return sink.written.last().second["jobCollection"]
        }
        assertEquals("projects", saved(failed = 0))
        assertNull(saved(failed = 1))
    }

    private fun own(place: String) = EditableBooking("managerSiteBookings", "s1", obj(
        "userId" to "m1", "locationType" to place, "locationId" to "job1", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0),
        "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00", "isBreakRemoved" to false,
    ))

    @Test fun aManagersOwnBookingGetsItFromItsPlaceAndAnOfficeDayNone() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, own("small_work"), times))
        assertEquals("smallWorks", sink.written.last().second["jobCollection"])
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, own("office"), times))
        assertFalse("jobCollection" in sink.written.last().second)
    }

    @Test fun aCollectionAlreadyThereOrAnUnchangedEditWritesNone() = runTest {
        loaded = loadedJobs(projects = listOf("job1"))
        val stored = labour().let { it.copy(stored = JsonObject(it.stored + ("jobCollection" to JsonPrimitive("projects")))) }
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, stored, times))
        assertFalse("jobCollection" in sink.written.single().second)
        assertEquals(BookingEditResult.NothingToSave, editor().saveEdit(session, mine, labour(), obj("workStartTime" to "07:30")))
        assertEquals(1, sink.written.size)
    }

    // MARK: - Leaving a group (RULEBOOK §21, P157; owner 23 Dec: only when the edit is saved)

    private fun grouped() = labour().let { it.copy(stored = JsonObject(it.stored + ("bookingGroupId" to JsonPrimitive("G-1")))) }

    @Test fun anEditOpenedFromAGroupLeavesItInTheSameWrite() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, grouped(), times, leaveGroup = true))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/bookings/b1", path)
        assertEquals(
            mapOf(
                "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:00", "workEndTime" to "17:00", "isBreakRemoved" to false,
                "bookingGroupId" to "DELETE", "updatedBy" to "m1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun onlyASavedEditFromAGroupLeavesIt() = runTest {
        // Nothing changed: nothing is written, the booking stays in its group.
        assertEquals(BookingEditResult.NothingToSave, editor().saveEdit(session, mine, grouped(), obj("workStartTime" to "07:30"), leaveGroup = true))
        assertTrue(sink.written.isEmpty())
        // Opened from somewhere else (a grid tile): the group is left alone.
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, grouped(), times))
        assertFalse("bookingGroupId" in sink.written.single().second)
        // No answer from the rulebook: nothing is written.
        val silent = editor(CannedEngine(cannedEditRules - "bookingLeaveGroupWriteFields"))
        assertEquals(BookingEditResult.RulesUnavailable, silent.saveEdit(session, mine, grouped(), times, leaveGroup = true))
        assertEquals(1, sink.written.size)
    }

    @Test fun anOfflineEditFromAGroupQueuesLeavingItToo() = runTest {
        online.value = false
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, grouped(), times, leaveGroup = true))
        assertTrue(sink.written.isEmpty())
        val payload = store.entries.value.single().savePayload()
        assertEquals(listOf("bookingGroupId"), payload.remove)
        assertEquals(setOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), payload.set.keys)
    }

    /** The change [times] makes to [labour], for the overtime reopen notice (RULEBOOK §25): the copy before and after. */
    private fun edited() = ChangedBooking(
        "o1", "m1", "bookings", "b1", labour().stored,
        JsonObject(labour().stored + mapOf("workStartTime" to JsonPrimitive("07:00"), "workEndTime" to JsonPrimitive("17:00"))),
        "Europe/London", changeId = "",
    )

    @Test fun aConfirmedEditIsToldOnceWithTheBookingBeforeAndAfter() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine, labour(), times))
        assertEquals(listOf(edited()), reopened)
        // A rate put back to the organisation's leaves the booking without one.
        editor().saveEdit(session, mine, labour(rate = 1.5), obj(), rate = OvertimeRateChoice(null))
        assertEquals(labour(rate = 1.5).stored, reopened.last().before)
        assertFalse("otMultiplierOverride" in reopened.last().after!!)
    }

    @Test fun anEditFirestoreHoldsIsToldWhenTheServerConfirmsItNotBefore() = runTest {
        sink.answerAtOnce = null
        assertEquals(BookingEditResult.PendingSync, editor().saveEdit(session, mine, labour(), times))
        assertTrue(reopened.isEmpty())
        sink.deliverHeld()
        testScheduler.runCurrent()
        assertEquals(listOf(edited()), reopened)
    }

    @Test fun anEditTheServerRefusesOrTheQueueHoldsTellsNobody() = runTest {
        // Refused late.
        sink.answerAtOnce = null
        assertEquals(BookingEditResult.PendingSync, editor().saveEdit(session, mine, labour(), times, about = "Sam Lee, Wed 9 Dec"))
        sink.deliverHeld(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals("the page said Pending sync: the app says it (iOS `SDKPendingWrites`)", listOf("m1" to "Sam Lee, Wed 9 Dec"), refusedLate)
        // Refused at once.
        sink.answerAtOnce = Result.failure(Refusal("not-found"))
        editor().saveEdit(session, mine, labour(), times)
        // Queued: its replay tells.
        online.value = false
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, labour(), times))
        assertTrue(reopened.isEmpty())
        assertEquals("the other two are the page's own", 1, refusedLate.size)
    }

    @Test fun theOvertimeRateRidesOnTheSameWrite() = runTest {
        val result = editor().saveEdit(session, mine, labour(rate = 1.5), obj(), rate = OvertimeRateChoice(2.0))
        assertEquals(BookingEditResult.Confirmed, result)
        assertEquals(2.0, sink.written.single().second["otMultiplierOverride"])
        // Back to the organisation's rate: the stored override is removed.
        editor().saveEdit(session, mine, labour(rate = 1.5), obj(), rate = OvertimeRateChoice(null))
        assertEquals("DELETE", sink.written.last().second["otMultiplierOverride"])
    }

    @Test fun anInvalidRateShowsTheRulebooksTextAndWritesNothing() = runTest {
        assertEquals(
            BookingEditResult.Invalid("Choose an overtime rate from 1 to 3 in steps of 0.25."),
            editor().saveEdit(session, mine, labour(rate = 1.5), obj(), rate = OvertimeRateChoice(7.0)),
        )
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRateForASubcontractorBookingIsACallerErrorNotARefusal() = runTest {
        val sub = EditableBooking("subcontractorBookings", "c1", obj(
            "projectId" to "job1", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0), "timeSlot" to "CUSTOM_HOURS",
        ))
        assertTrue(editor().saveEdit(session, mine, sub, times, rate = OvertimeRateChoice(1.5)) is BookingEditResult.CallerError)
        assertTrue(sink.written.isEmpty())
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

    // MARK: - Moved to another job

    private val nextJob = obj("managerIds" to listOf("m1"), "id" to "job2")

    @Test fun aLabourBookingMovesToAJobTheViewerMayBookOnly() = runTest {
        val move = obj("projectId" to "job2", "jobCollection" to "projects")
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, mine.copy(movedToJob = nextJob), labour(), move))
        val written = sink.written.single()
        assertEquals("organizations/o1/bookings/b1", written.first)
        assertEquals("job2" to "projects", written.second["projectId"] to written.second["jobCollection"])
        // Only the job changed: the stored times are left alone.
        assertFalse(written.second.containsKey("workStartTime"))
        assertTrue(editor().saveEdit(session, mine.copy(movedToJob = otherJob), labour(), move) == BookingEditResult.NotAllowed(NOT_MANAGED))
        assertEquals(1, sink.written.size)
    }

    /** A move that still waits to be sent: the booking is on the new job for this phone, and picking the old one again writes it. */
    @Test fun aMoveStillWaitingCanBeUndone() = runTest {
        online.value = false
        val first = obj("managerIds" to listOf("m1"), "id" to "job1", "jobNumber" to "J100", "siteName" to "High St")
        val second = obj("managerIds" to listOf("m1"), "id" to "job2", "jobNumber" to "J200", "siteName" to "Low Rd")
        fun to(id: String) = obj("projectId" to id, "jobCollection" to "projects")
        suspend fun now() = editor().jobOf(editor().withUnsentEdits(session, labour()), "Europe/London", listOf(first, second), emptyList())!!
        assertEquals(BookingJob("job1", first), now())
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine.copy(movedToJob = second), labour(), to("job2")))
        assertEquals(second to "J200 Low Rd", now().let { it.job to it.place })
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine.copy(job = second, movedToJob = first), labour(), to("job1")))
        assertEquals(JsonPrimitive("job1"), store.entries.value.single().savePayload().set["projectId"])
        assertEquals(first, now().job)
    }

    @Test fun aManagerBookingMovesWithItsPlaceAndCollection() = runTest {
        val own = EditableBooking("managerSiteBookings", "s1", obj(
            "userId" to "m1", "locationType" to "other", "customLocationName" to "Depot", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0),
            "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00", "isBreakRemoved" to false,
        ))
        val move = obj("jobCollection" to "projects", "locationType" to "project", "customLocationName" to null, "locationId" to "job2")
        val access = BookingAccess(manager, null, emptyList())
        assertEquals(BookingEditResult.Confirmed, editor().saveEdit(session, access.copy(movedToJob = nextJob), own, move))
        val written = sink.written.single().second
        assertEquals(listOf("project", "job2", "projects", "DELETE"), listOf("locationType", "locationId", "jobCollection", "customLocationName").map { written[it] })
        // The place is never written without the job it moves to, nor on a job that isn't the viewer's.
        assertTrue(editor().saveEdit(session, access, own, move) is BookingEditResult.WaitsForUpdate)
        assertTrue(editor().saveEdit(session, access.copy(movedToJob = otherJob), own, move) == BookingEditResult.NotAllowed(NOT_MANAGED))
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
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, labour(), times))
        assertTrue(sink.written.isEmpty())
        val entry = store.entries.value.single()
        assertEquals(OutboxOperation.BOOKING_SAVE, entry.operation)
        assertEquals("booking.edit", entry.actionId)
        assertEquals("m1", entry.userId)
        val payload = entry.savePayload()
        assertFalse(payload.isCreate)
        assertEquals("b1", payload.documentId)
        assertEquals(setOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), payload.set.keys)
        assertEquals(fingerprint(), payload.baselineFingerprint)
        assertEquals("Europe/London", payload.timeZone)
        assertEquals(labour().stored, payload.previous)
    }

    @Test fun anOnlineEditOfABookingWithAQueuedChangeGoesAfterIt() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "b1", set = mapOf("notes" to "x")), id = "older").copy(userId = "m1"))
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, labour(), times))
        assertTrue(sink.written.isEmpty())
        // The two edits joined into the older entry (RULEBOOK §2), so the order is kept.
        assertEquals(setOf("notes", "timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), store.entries.value.single().savePayload().set.keys)
    }

    @Test fun aSubcontractorEditOfflineIsQueuedAsTheRulebookAllows() = runTest {
        online.value = false
        val sub = EditableBooking("subcontractorBookings", "c1", obj(
            "projectId" to "job1", "date" to obj("seconds" to 1795478400L, "nanoseconds" to 0), "timeSlot" to "CUSTOM_HOURS",
        ))
        // `offlineAvailability('booking.edit')` allows it offline, with no subcontractor exception.
        assertEquals(BookingEditResult.Queued, editor().saveEdit(session, mine, sub, times))
        assertEquals("subcontractorBookings", store.entries.value.single().savePayload().collection)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditTheRulebookKeepsOnlineOnlyIsNotQueued() = runTest {
        online.value = false
        val onlineOnlyEdit = CannedEngine(cannedEditRules + ("offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") }))
        val queue = OutboxStore(onlineOnlyEdit, MemoryOutboxFile(), Dispatchers.Unconfined)
        assertEquals(
            BookingEditResult.OnlineOnly("Connect to the internet to change this"),
            editor(onlineOnlyEdit, queue).saveEdit(session, mine, labour(), times),
        )
        assertTrue(queue.entries.value.isEmpty())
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

    /** RULEBOOK §13 1.138.0: a confirmed delete of a booking the server still held tells, with the server's copy. */
    @Test fun aConfirmedDeleteAsksForBookingCancelledWithTheStoredCopy() = runTest {
        val stored = JsonObject(labour().stored + ("bookedByUserId" to JsonPrimitive("m2")))
        sink.docs["organizations/o1/bookings/b1"] = stored
        assertEquals(BookingEditResult.Confirmed, editor().delete(session, mine, labour()))
        assertEquals(listOf(CancelledBooking("o1", "m1", "bookings", "b1", stored, "Europe/London")), cancelled)
        // The overtime reopen notice (RULEBOOK §25) is judged from the same copy; there is no booking after.
        assertEquals(listOf(ChangedBooking("o1", "m1", "bookings", "b1", stored, null, "Europe/London", changeId = "")), reopened)
    }

    @Test fun aDeleteOfABookingAlreadyGoneTellsNobody() = runTest {
        assertEquals(BookingEditResult.Confirmed, editor().delete(session, mine, labour()))
        assertTrue(cancelled.isEmpty())
        assertTrue(reopened.isEmpty())
    }

    @Test fun aQueuedOrFailedDeleteTellsNobodyYet() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = labour().stored
        online.value = false
        assertEquals(BookingEditResult.Queued, editor().delete(session, mine, labour()))
        online.value = true
        sink.transactionErrors.addLast(Refusal("unavailable"))
        // A queue of its own: the delete queued above would take this one too (RULEBOOK §2).
        val fresh = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        assertEquals(BookingEditResult.Failed("Check your connection and try again.", "unavailable"), editor(queue = fresh).delete(session, mine, labour()))
        assertTrue(cancelled.isEmpty())
        assertTrue(reopened.isEmpty())
    }

    @Test fun anOnlineDeleteThatLosesTheConnectionIsQueued() = runTest {
        sink.transactionErrors.addLast(Refusal("unavailable"))
        // The connection drops while the delete is sent.
        sink.beforeTransaction = { online.value = false }
        assertEquals(BookingEditResult.Queued, editor().delete(session, mine, labour()))
        assertEquals(OutboxOperation.BOOKING_DELETE, store.entries.value.single().operation)
    }

    @Test fun anOnlineDeleteFailureWhileStillOnlineIsNotQueued() = runTest {
        sink.transactionErrors.addLast(Refusal("unavailable"))
        assertEquals(BookingEditResult.Failed("Check your connection and try again.", "unavailable"), editor().delete(session, mine, labour()))
        sink.transactionErrors.addLast(Refusal("failed-precondition"))
        assertEquals(BookingEditResult.Failed("Please try again.", "failed-precondition"), editor().delete(session, mine, labour()))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun anOnlineDeleteOfABookingWithAQueuedChangeGoesThroughTheQueue() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "b1", baseline = "fp-synced"), id = "older").copy(userId = "m1"))
        assertEquals(BookingEditResult.Queued, editor().delete(session, mine, labour()))
        assertTrue(sink.committed.isEmpty())
        // The delete replaced the queued edit (RULEBOOK §2), nothing overtook it.
        assertEquals(listOf(OutboxOperation.BOOKING_DELETE), store.entries.value.map { it.operation })
    }

    @Test fun anOnlineDeleteWaitsForAReplayInFlightThenDeletes() = runTest {
        // The replay's entry is sent and leaves the queue while the delete waits.
        store.enqueueBookingSave(saveEntry(movedTo("06:00"), id = "sending").copy(userId = "m1"))
        store.claim("sending")
        val e = editor()
        val delete = async { e.delete(session, mine, labour()) }
        testScheduler.runCurrent()
        assertFalse(delete.isCompleted)
        assertTrue(sink.committed.isEmpty())
        store.remove("sending")
        store.release("sending")
        testScheduler.runCurrent()
        assertEquals(BookingEditResult.Confirmed, delete.await())
        assertEquals("organizations/o1/bookings/b1" to null, sink.committed.single()[0])
    }

    @Test fun anOfflineDeleteIsQueuedWithItsFingerprint() = runTest {
        online.value = false
        assertEquals(BookingEditResult.Queued, editor().delete(session, mine, labour()))
        assertTrue(sink.committed.isEmpty())
        val entry = store.entries.value.single()
        assertEquals(OutboxOperation.BOOKING_DELETE, entry.operation)
        assertEquals("booking.delete", entry.actionId)
        assertEquals(fingerprint(), entry.deletePayload().fingerprint)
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

    /** A queued edit of b1 from the screen's copy to a start at [start]: what the replay sends. */
    private fun movedTo(start: String) = savePayload(documentId = "b1", set = mapOf("workStartTime" to start), baseline = fingerprint())
        .copy(previous = labour().stored)

    @Test fun anOfflineDeleteWaitsForAReplayOfTheSameBookingInFlight() = runTest {
        online.value = false
        store.enqueueBookingSave(saveEntry(movedTo("06:00"), id = "sending").copy(userId = "m1"))
        assertTrue(store.claim("sending") != null)
        assertTrue(store.bookingInFlight("bookings", "B1"))
        val e = editor()
        // The screen still shows the copy before the edit being sent.
        val delete = async { e.delete(session, mine, labour()) }
        testScheduler.runCurrent()
        assertFalse(delete.isCompleted)
        // The replay is sent and leaves the queue: then the delete is queued against the copy the server now holds,
        // so its replay is not refused as "changed on another device".
        store.remove("sending")
        store.release("sending")
        testScheduler.runCurrent()
        assertEquals(BookingEditResult.Queued, delete.await())
        assertEquals(fingerprint(start = "06:00"), store.entries.value.single().deletePayload().fingerprint)
    }

    @Test fun aDeleteAfterAReplayThatWasNotSentKeepsTheScreensCopy() = runTest {
        online.value = false
        store.enqueueBookingSave(saveEntry(movedTo("06:00"), id = "refused").copy(userId = "m1"))
        store.claim("refused")
        val e = editor()
        val delete = async { e.delete(session, mine, labour()) }
        testScheduler.runCurrent()
        // Refused: it leaves the queue unsent, so the server still holds the copy before it.
        store.removeAndRestore("refused")
        store.release("refused")
        testScheduler.runCurrent()
        assertEquals(BookingEditResult.Queued, delete.await())
        assertEquals(fingerprint(), store.entries.value.single().deletePayload().fingerprint)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun theWaitForAReplayInFlightIsBounded() = runTest {
        online.value = false
        store.enqueueBookingSave(saveEntry(movedTo("06:00"), id = "stuck").copy(userId = "m1"))
        store.claim("stuck")
        val e = editor()
        val delete = async { e.delete(session, mine, labour()) }
        testScheduler.advanceTimeBy(2_999)
        testScheduler.runCurrent()
        assertFalse(delete.isCompleted)
        testScheduler.advanceTimeBy(2)
        testScheduler.runCurrent()
        assertEquals(BookingEditResult.Queued, delete.await())
        // The entry being sent is never taken by the delete; it stays, the delete after it, against the copy that
        // entry is sending (it is with Firestore now).
        assertEquals(listOf(OutboxOperation.BOOKING_SAVE, OutboxOperation.BOOKING_DELETE), store.entries.value.map { it.operation })
        assertEquals(fingerprint(start = "06:00"), store.entries.value.last().deletePayload().fingerprint)
    }

    @Test fun theSignedTimesheetWarningIsTheRulebooks() = runTest {
        val sheets = listOf(obj("startDayKey" to "2026-11-23", "endDayKey" to "2026-11-29", "signed" to true))
        assertEquals("This day is on a signed timesheet.", editor().deleteWarning(labour(), "Europe/London", sheets)?.value)
        assertNull(editor().deleteWarning(labour(), "Europe/London", emptyList())!!.value)
    }

    // MARK: - An edit of a booking that already has one waiting (known issue #53)

    @Test fun changingAQueuedEditBackSendsTheOldTimesAgain() = runTest {
        online.value = false
        val e = editor()
        assertEquals(BookingEditResult.Queued, e.saveEdit(session, mine, labour(), times))
        // Back to 07:30 - 16:00, which is what the server still holds: not "nothing to save", or the queue would send 07:00.
        val back = obj("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00", "isBreakRemoved" to false)
        assertEquals(BookingEditResult.Queued, e.saveEdit(session, mine, labour(), back))
        val queued = store.entries.value.single().savePayload()
        assertEquals("07:30", queued.set["workStartTime"].txt())
        assertEquals("16:00", queued.set["workEndTime"].txt())
        // The copy last synced is still the first edit's (RULEBOOK §2).
        assertEquals(fingerprint(), queued.baselineFingerprint)
        assertEquals(labour().stored, queued.previous)
    }

    @Test fun savingTheQueuedTimesAgainIsNothingToSave() = runTest {
        online.value = false
        val e = editor()
        e.saveEdit(session, mine, labour(), times)
        assertEquals(BookingEditResult.NothingToSave, e.saveEdit(session, mine, labour(), times))
        assertEquals(1, store.entries.value.size)
    }

    @Test fun editBookingOpensOnTheBookingAsLastSavedOnThisPhone() = runTest {
        online.value = false
        val e = editor()
        assertEquals("nothing waiting: the synced copy", labour(), e.withUnsentEdits(session, labour()))
        e.saveEdit(session, mine, labour(), times)
        val opened = e.withUnsentEdits(session, labour()).stored
        assertEquals("07:00", opened["workStartTime"].txt())
        assertEquals("17:00", opened["workEndTime"].txt())
        assertEquals("Confirmed", opened["status"].txt())
        // Another account's or organisation's queue is not this person's.
        assertEquals(labour(), e.withUnsentEdits(session.copy(uid = "m9"), labour()))
        assertEquals(labour(), e.withUnsentEdits(session.copy(organizationId = "o9"), labour()))
    }

    // MARK: - A phone with no space left

    /** An edit, a delete, and the delete of a booking made offline: not kept, said so, and the queue is what the file holds. */
    @Test fun onAFullPhoneAnEditAndADeleteAreNotSaved() = runTest {
        online.value = false
        val file = MemoryOutboxFile()
        val queue = OutboxStore(engine, file, Dispatchers.Unconfined)
        val notSaved = BookingEditResult.Failed("This change couldn't be saved on this phone.")
        file.full = true
        assertEquals(notSaved, editor(queue = queue).saveEdit(session, mine, labour(), times))
        assertEquals(notSaved, editor(queue = queue).delete(session, mine, labour()))
        assertTrue(queue.entries.value.isEmpty())
        file.full = false
        val create = saveEntry(savePayload(documentId = "b1", isCreate = true), id = "made").copy(userId = "m1")
        queue.enqueueBookingSave(create)
        file.full = true
        assertEquals("still to be sent", notSaved, editor(queue = queue).delete(session, mine, labour()))
        assertEquals(listOf("made"), queue.entries.value.map { it.id })
    }
}
